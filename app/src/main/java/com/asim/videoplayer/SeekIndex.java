package com.asim.videoplayer;

import android.content.Context;
import android.media.MediaDataSource;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SeekPoint;
import androidx.media3.extractor.TrackOutput;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * The index that a file lacks: which second of the video is where in the file. Made from the heads of its parts, without reading the parts themselves,
 * so even an hour of video takes only moments. For mp4 in fragments (moof) and Matroska / WebM (clusters). The others need a copy, see SeekFixer.
 */
@OptIn(markerClass = UnstableApi.class)
final class SeekIndex implements SeekMap {
    private static final Map<Uri, SeekIndex> known = new ConcurrentHashMap<>();
    private static final Set<Uri> bad = ConcurrentHashMap.newKeySet();

    private final List<SeekPoint> points = new ArrayList<>();
    private long duration;

    private SeekIndex() {}

    static boolean has(Uri uri) { return known.containsKey(uri); }

    /** The player had trouble with it: from now on without. */
    static void drop(Uri uri) {
        bad.add(uri);
        known.remove(uri);
    }

    /** False when this file needs a copy. Slow: not on the main thread. "go" gets the percentage and says no to stop. */
    static boolean make(Context c, Uri uri, Sealed sealed, IntPredicate go) {
        if (bad.contains(uri)) return false;
        try (ParcelFileDescriptor d = c.getContentResolver().openFileDescriptor(uri, "r")) {
            if (d == null) return false;
            try (FileInputStream f = new FileInputStream(d.getFileDescriptor())) {
                FileChannel file = f.getChannel();
                In in = new In(sealed != null ? new SealedPicture(sealed, file) : new Plain(file), go);
                SeekIndex x = new SeekIndex();
                if (in.length < 12) return false;
                try {
                    if (in.number(0, 4) == 0x1A45DFA3) x.matroska(in);
                    else if (in.number(4, 4) == 0x66747970) x.mp4(in); // "ftyp"
                } catch (EOFException e) {
                    // the file was cut off: the rest can be used
                }
                if (x.points.size() < 2 || !go.test(100)) return false;
                known.put(uri, x);
                return true;
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private void add(long time, long position) {
        if (points.isEmpty() || time > points.get(points.size() - 1).timeUs) points.add(new SeekPoint(time, position));
    }

    // ---------------------------------------------------------------- what the player asks

    @Override public boolean isSeekable() { return true; }

    @Override public long getDurationUs() { return duration; }

    @NonNull @Override public SeekPoints getSeekPoints(long timeUs) {
        int from = 0, to = points.size() - 1; // the last one that is not later
        while (from < to) {
            int middle = (from + to + 1) >>> 1;
            if (points.get(middle).timeUs <= timeUs) from = middle;
            else to = middle - 1;
        }
        SeekPoint p = points.get(from);
        return p.timeUs >= timeUs || from == points.size() - 1 ? new SeekPoints(p) : new SeekPoints(p, points.get(from + 1));
    }

    /** The player's own readers, but where they find no index they get ours. */
    static ExtractorsFactory extractors(ExtractorsFactory usual) {
        return new ExtractorsFactory() {
            @NonNull @Override public Extractor[] createExtractors() { return usual.createExtractors(); }

            @NonNull @Override public Extractor[] createExtractors(@NonNull Uri uri, @NonNull Map<String, List<String>> headers) {
                Extractor[] all = usual.createExtractors(uri, headers);
                SeekIndex x = known.get(uri);
                if (x != null) for (int i = 0; i < all.length; i++) all[i] = new With(all[i], x);
                return all;
            }
        };
    }

    private static final class With implements Extractor {
        private final Extractor e;
        private final SeekIndex index;

        With(Extractor e, SeekIndex index) {
            this.e = e;
            this.index = index;
        }

        @Override public void init(@NonNull ExtractorOutput out) {
            e.init(new ExtractorOutput() {
                @NonNull @Override public TrackOutput track(int id, int type) { return out.track(id, type); }
                @Override public void endTracks() { out.endTracks(); }
                @Override public void seekMap(@NonNull SeekMap m) { out.seekMap(m.isSeekable() ? m : index); }
            });
        }

        @Override public boolean sniff(@NonNull ExtractorInput in) throws IOException { return e.sniff(in); }
        @Override public int read(@NonNull ExtractorInput in, @NonNull PositionHolder p) throws IOException { return e.read(in, p); }
        @Override public void seek(long position, long timeUs) { e.seek(position, timeUs); }
        @Override public void release() { e.release(); }
        @NonNull @Override public Extractor getUnderlyingImplementation() { return e.getUnderlyingImplementation(); }
    }

    // ---------------------------------------------------------------- reading here and there in the file

    private static final class Plain extends MediaDataSource {
        private final FileChannel file;

        Plain(FileChannel file) { this.file = file; }

        @Override public int readAt(long position, byte[] to, int offset, int size) throws IOException { return file.read(ByteBuffer.wrap(to, offset, size), position); }
        @Override public long getSize() throws IOException { return file.size(); }
        @Override public void close() {}
    }

    private static final class In {
        final long length;
        private final MediaDataSource file;
        private final IntPredicate go;
        private final byte[] some = new byte[1 << 13];
        private long from; // where "some" begins
        private int have;

        In(MediaDataSource file, IntPredicate go) throws IOException {
            this.file = file;
            this.go = go;
            length = file.getSize();
        }

        void check(long at) throws IOException { if (!go.test((int) (at * 100 / length))) throw new IOException("stopped"); }

        int at(long position) throws IOException {
            if (position < from || position >= from + have) {
                from = position;
                have = Math.max(0, file.readAt(position, some, 0, some.length));
                if (have == 0) throw new EOFException();
            }
            return some[(int) (position - from)] & 255;
        }

        long number(long position, int bytes) throws IOException {
            long n = 0;
            for (int i = 0; i < bytes; i++) n = n << 8 | at(position + i);
            return n;
        }
    }

    // ---------------------------------------------------------------- mp4

    private static final class Track {
        long scale = 1;
        boolean video;
        long usualDuration, usualFlags; // of a sample, when nothing else is said
        long last = -1, end; // its last fragment: where it is, and the time it goes to
    }

    private static final int MOOV = 0x6d6f6f76, TRAK = 0x7472616b, MDIA = 0x6d646961, TKHD = 0x746b6864, MDHD = 0x6d646864, HDLR = 0x68646c72, MVEX = 0x6d766578, TREX = 0x74726578,
            MOOF = 0x6d6f6f66, TRAF = 0x74726166, TFHD = 0x74666864, TFDT = 0x74666474, TRUN = 0x7472756e, VIDE = 0x76696465;

    private interface Box { void read(int type, long at, long end, long start) throws IOException; }

    /** Every box between two places. "at" is behind its head. */
    private static void boxes(In in, long from, long to, Box b) throws IOException {
        while (from + 8 <= to) {
            long size = in.number(from, 4), head = 8;
            int type = (int) in.number(from + 4, 4);
            if (size == 1) {
                size = in.number(from + 8, 8);
                head = 16;
            } else if (size == 0) {
                size = to - from;
            }
            if (size < head) throw new IOException("damaged");
            b.read(type, from + head, Math.min(to, from + size), from);
            from += size;
        }
    }

    private void mp4(In in) throws IOException {
        Map<Long, Track> tracks = new HashMap<>();
        Track[] now = {null};
        long[] id = {0};
        Box inMoov = new Box() {
            @Override public void read(int type, long at, long end, long start) throws IOException {
                if (type == TRAK) now[0] = new Track();
                if (type == TRAK || type == MDIA || type == MVEX) boxes(in, at, end, this);
                int wide = in.at(at) == 1 ? 8 : 4; // version 1 has longer times
                if (type == TKHD) tracks.put(in.number(at + 4 + 2 * wide, 4), now[0]);
                if (type == MDHD) now[0].scale = Math.max(1, in.number(at + 4 + 2 * wide, 4));
                if (type == HDLR && now[0] != null) now[0].video = in.number(at + 8, 4) == VIDE;
                Track t = type == TREX ? tracks.get(in.number(at + 4, 4)) : null;
                if (t == null) return;
                t.usualDuration = in.number(at + 12, 4);
                t.usualFlags = in.number(at + 20, 4);
            }
        };
        boxes(in, 0, in.length, (type, at, end, start) -> {
            in.check(start);
            if (type == MOOV) boxes(in, at, end, inMoov);
            if (type != MOOF) return;
            boolean video = tracks.values().stream().anyMatch(t -> t.video);
            long[] key = {-1}; // the time of a picture that needs no other one
            boxes(in, at, end, (t2, at2, end2, start2) -> {
                if (t2 != TRAF) return;
                long[] v = {-1, 0, 0, -1, 0}; // time, usual duration, usual flags, flags of the first sample, duration
                boxes(in, at2, end2, (type3, at3, end3, start3) -> {
                    long flags = in.number(at3 + 1, 3);
                    if (type3 == TFHD) {
                        id[0] = in.number(at3 + 4, 4);
                        Track t = tracks.get(id[0]);
                        if (t == null) throw new IOException("unknown track");
                        long p = at3 + 8 + ((flags & 1) != 0 ? 8 : 0) + ((flags & 2) != 0 ? 4 : 0);
                        v[1] = (flags & 8) != 0 ? in.number(p, 4) : t.usualDuration;
                        p += ((flags & 8) != 0 ? 4 : 0) + ((flags & 16) != 0 ? 4 : 0);
                        v[2] = (flags & 32) != 0 ? in.number(p, 4) : t.usualFlags;
                    } else if (type3 == TFDT) {
                        v[0] = in.number(at3 + 4, in.at(at3) == 1 ? 8 : 4);
                    } else if (type3 == TRUN) {
                        long count = in.number(at3 + 4, 4), p = at3 + 8 + ((flags & 1) != 0 ? 4 : 0);
                        int each = 4 * Long.bitCount(flags & 0xf00);
                        if (v[3] < 0) v[3] = (flags & 4) != 0 ? in.number(p, 4) : (flags & 0x400) != 0 ? in.number(p + 4 * Long.bitCount(flags & 0x300), 4) : v[2];
                        p += (flags & 4) != 0 ? 4 : 0;
                        if ((flags & 0x100) == 0) v[4] += count * v[1];
                        else for (long i = 0; i < count; i++) v[4] += in.number(p + i * each, 4);
                    }
                });
                Track t = tracks.get(id[0]);
                if (t == null || v[0] < 0) throw new IOException("no time"); // then the player could not tell where it is either
                long time = us(v[0], t.scale);
                t.last = start;
                t.end = us(v[0] + v[4], t.scale);
                duration = Math.max(duration, t.end);
                if ((t.video || !video) && key[0] < 0 && v[3] >= 0 && (v[3] & 0x10000) == 0) key[0] = time;
            });
            if (key[0] < 0) return;
            long from = start; // the sound for this picture may come before it
            for (Track t : tracks.values()) if (t.last >= 0 && t.end > key[0] + 50_000) from = Math.min(from, t.last);
            add(key[0], from);
        });
    }

    private static long us(long n, long scale) { return n / scale * 1_000_000 + n % scale * 1_000_000 / scale; }

    // ---------------------------------------------------------------- Matroska

    private static final int SEGMENT = 0x18538067, INFO = 0x1549A966, SCALE = 0x2AD7B1, DURATION = 0x4489, TRACKS = 0x1654AE6B, ENTRY = 0xAE, NUMBER = 0xD7, KIND = 0x83,
            CLUSTER = 0x1F43B675, TIME = 0xE7, BLOCK = 0xA3, GROUP = 0xA0, GROUP_BLOCK = 0xA1, REFERENCE = 0xFB;

    private static int width(int first) { return Integer.numberOfLeadingZeros(first) - 23; }

    /** Streams do not say how long a cluster is. So the elements are read one after another, and the ones around them are only entered. */
    private void matroska(In in) throws IOException {
        long scale = 1_000_000, cluster = -1, clusterEnd = -1, time = 0, last = 0, track = -1, video = -1, block = -1, groupEnd = -1;
        double said = 0;
        boolean done = false, reference = false;
        for (long at = 0; at < in.length; ) {
            int idWidth = width(in.at(at));
            if (idWidth > 4) throw new IOException("damaged");
            int id = (int) in.number(at, idWidth);
            if (at + idWidth >= in.length) break; // cut off
            int first = in.at(at + idWidth), sizeWidth = width(first);
            if (sizeWidth > 8) throw new IOException("damaged");
            if (at + idWidth + sizeWidth > in.length) break;
            long all = (1L << 7 * sizeWidth) - 1, size = in.number(at + idWidth, sizeWidth) & all, data = at + idWidth + sizeWidth, next = data + size;
            if (groupEnd >= 0 && at >= groupEnd) { // a picture without a reference to another one
                if (!done && block >= 0 && !reference) {
                    add(block, cluster);
                    done = true;
                }
                groupEnd = -1;
            }
            if (id == CLUSTER) {
                in.check(at);
                cluster = at;
                clusterEnd = size == all ? -1 : next;
                done = false;
            }
            boolean enter = id == SEGMENT || id == INFO || id == TRACKS || id == ENTRY || id == CLUSTER || id == GROUP;
            if (size == all && !enter || !enter && next > in.length) break;
            if (id == SCALE) scale = in.number(data, (int) size);
            if (id == DURATION) said = size == 4 ? Float.intBitsToFloat((int) in.number(data, 4)) : Double.longBitsToDouble(in.number(data, 8));
            if (id == NUMBER) track = in.number(data, (int) size);
            if (id == KIND && in.at(data) == 1 && video < 0) video = track;
            if (id == TIME) time = in.number(data, (int) size);
            if (id == GROUP) {
                groupEnd = next;
                block = -1;
                reference = false;
            }
            if (id == REFERENCE) reference = true;
            if (id == BLOCK || id == GROUP_BLOCK) {
                int w = width(in.at(data));
                long which = in.number(data, w) & (1L << 7 * w) - 1, us = (time + (short) in.number(data + w, 2)) * scale / 1000;
                last = Math.max(last, us);
                duration = Math.max(duration, last);
                boolean wanted = video < 0 || which == video;
                if (wanted && id == GROUP_BLOCK) block = us;
                if (wanted && id == BLOCK && !done && (in.at(data + w + 2) & 0x80) != 0) {
                    add(us, cluster);
                    done = true;
                }
            }
            at = enter ? data : next;
            if (done && clusterEnd > 0 && clusterEnd < in.length) at = Math.max(at, clusterEnd); // nothing more to learn here, but from the last one how long the video is
        }
        duration = Math.max(last, (long) (said * scale / 1000));
    }
}
