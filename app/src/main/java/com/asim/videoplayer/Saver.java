package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Metadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.util.Clock;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.MediaExtractorCompat;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.muxer.BufferInfo;
import androidx.media3.muxer.Muxer;
import androidx.media3.muxer.MuxerException;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultDecoderFactory;
import androidx.media3.transformer.DefaultMuxer;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.ExoPlayerAssetLoader;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import com.google.common.collect.ImmutableList;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * Saves a part of a video, or only its sound, as a new file, without making the picture anew. One at a time.
 * It does not belong to a screen, so it goes on when the player is closed ({@link SaveService}).
 */
@RequiresApi(29) // before that, saving a file needs one more permission
@OptIn(markerClass = UnstableApi.class)
final class Saver {
    private static Saver running;
    /** Hears "... 40%" twice a second while something is saved. */
    static Consumer<String> listener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ProgressHolder holder = new ProgressHolder();
    private final Context context;
    private final Uri from;
    private final String name;
    private final long start, end;
    private final boolean sound;
    private final TrackSelectionOverride track;
    private final String language;
    private Transformer transformer;
    private int percent;
    private String shown;
    private volatile boolean cancelled;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (running != Saver.this) return;
            if (transformer != null && transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) percent = holder.progress;
            String text = (sound ? "Saving audio... " : "Saving clip... ") + (percent == 0 ? "" : percent + "%"); // not known for the sound alone
            if (listener != null) listener.accept(text);
            if (!text.equals(shown)) SaveService.show(shown = text);
            main.postDelayed(this, 500);
        }
    };

    private Saver(Context c, Uri from, String name, long start, long end, boolean sound, TrackSelectionOverride track, String language) {
        context = c.getApplicationContext();
        this.from = from;
        this.name = name;
        this.start = start;
        this.end = end;
        this.sound = sound;
        this.track = track;
        this.language = language;
    }

    static boolean busy() { return running != null; }

    /** From start to end, in ms; duration is the whole video. The sound is the track that is playing. */
    static void save(Context c, Uri from, String name, long start, long end, long duration, boolean sound, TrackSelectionOverride track, String language) {
        if (running != null) return;
        Saver s = running = new Saver(c, from, name, start, end, sound, track, language);
        s.main.post(s.tick);
        SaveService.start(c);
        new Thread(() -> {
            boolean room = s.hasRoom(duration);
            long key = sound || !room ? 0 : keyFrameBefore(s.context, from, start * 1000);
            s.main.post(() -> {
                if (s.cancelled) return;
                if (!room) s.over("Not enough storage on the phone");
                else if (key < 0) s.over("The clip could not be saved");
                else s.begin(key);
            });
        }).start();
    }

    static void cancel() {
        Saver s = running;
        if (s == null) return;
        s.cancelled = true;
        if (s.transformer != null) s.transformer.cancel();
        s.over(null);
    }

    private File temp() { return new File(context.getCacheDir(), "save_tmp.mp4"); }

    /** It is written twice: once by the muxer, which needs a plain file, and once into the gallery. */
    private boolean hasRoom(long duration) {
        long most = (long) (SeekFixer.size(context, from) * (duration <= 0 ? 1 : (end - start) / (double) duration));
        if (sound) most = Math.min(most, (end - start) * 50); // 400 kbit/s
        return context.getCacheDir().getUsableSpace() > most * 2 + most / 5 + (100L << 20);
    }

    /**
     * In microseconds, or -1 when there is none. A video can only begin on a key frame without encoding it anew. Media3 would find it by itself,
     * but then gives the pictures before the chosen place negative times, and Android refuses such a file.
     */
    static long keyFrameBefore(Context context, Uri from, long us) {
        // Opened like the player does it: with a context it closes content:// files before it reads them (Media3 1.8).
        MediaExtractorCompat x = new MediaExtractorCompat(new DefaultExtractorsFactory(), new DefaultDataSource.Factory(context));
        try {
            x.setDataSource(from, 0);
            for (int i = 0; i < x.getTrackCount(); i++) {
                if (!MimeTypes.isVideo(x.getTrackFormat(i).getString(MediaFormat.KEY_MIME))) continue;
                x.selectTrack(i);
                break;
            }
            x.seekTo(us, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC);
            long best = -1;
            for (long t; (t = x.getSampleTime()) >= 0 && (best < 0 || t <= us + 1_000_000); x.advance()) { // pictures are not stored in order
                if ((x.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 && (best < 0 || t <= us)) best = t;
            }
            return best;
        } catch (IOException | RuntimeException e) {
            Log.w("Saver", "no key frame", e);
            return -1;
        } finally {
            x.release();
        }
    }

    /**
     * Some films store pictures after the key frame that belong before it and need the ones from before the cut.
     * They and the sound from before the beginning have negative times.
     */
    private static final class FromZero implements Muxer {
        private final Muxer muxer;

        FromZero(Muxer muxer) { this.muxer = muxer; }

        @Override public int addTrack(Format f) throws MuxerException { return muxer.addTrack(f); }

        @Override public void writeSampleData(int track, ByteBuffer data, BufferInfo info) throws MuxerException {
            if (info.presentationTimeUs >= 0) muxer.writeSampleData(track, data, info);
        }

        @Override public void addMetadataEntry(Metadata.Entry e) { muxer.addMetadataEntry(e); }

        @Override public void close() throws MuxerException { muxer.close(); }
    }

    private static Muxer.Factory fromZero() {
        DefaultMuxer.Factory f = new DefaultMuxer.Factory();
        return new Muxer.Factory() {
            @Override public Muxer create(String path) throws MuxerException { return new FromZero(f.create(path)); }
            @Override public ImmutableList<String> getSupportedSampleMimeTypes(int type) { return f.getSupportedSampleMimeTypes(type); }
        };
    }

    private void begin(long key) {
        MediaItem.Builder item = new MediaItem.Builder().setUri(from);
        if (!sound) item.setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                .setStartPositionUs(key).setEndPositionMs(end).setStartsAtKeyFrame(true).build());
        DefaultTrackSelector.Parameters.Builder p = new DefaultTrackSelector.Parameters.Builder(context)
                .setForceHighestSupportedBitrate(true).setConstrainAudioChannelCountToDeviceCapabilities(false)
                .setPreferredAudioLanguage(language);
        if (track != null) p.addOverride(track);
        DefaultTrackSelector.Parameters wanted = p.build();
        Transformer.Builder b = new Transformer.Builder(context)
                .setAssetLoaderFactory(new ExoPlayerAssetLoader.Factory(context, new DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, null,
                        c -> {
                            DefaultTrackSelector t = new DefaultTrackSelector(c);
                            t.setParameters(wanted);
                            return t;
                        }, null))
                .setMuxerFactory(fromZero())
                .addListener(new Transformer.Listener() {
                    @Override public void onCompleted(Composition c, ExportResult r) { keep(); }
                    @Override public void onError(Composition c, ExportResult r, ExportException e) {
                        // Sound like AC3 has to be changed to AAC, and only the phone's own decoders can do that here.
                        boolean decoder = e.errorCode >= ExportException.ERROR_CODE_DECODER_INIT_FAILED && e.errorCode <= ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED;
                        over(decoder ? "This phone cannot save this audio format (such as AC3 or DTS)" : sound ? "The audio could not be saved" : "The clip could not be saved");
                    }
                });
        if (sound) b.setAudioMimeType(MimeTypes.AUDIO_AAC);
        transformer = b.build();
        try {
            transformer.start(new EditedMediaItem.Builder(item.build()).setRemoveVideo(sound).build(), temp().getAbsolutePath());
        } catch (RuntimeException e) {
            over(sound ? "The audio could not be saved" : "The clip could not be saved");
        }
    }

    /** Ready: now into the gallery. */
    private void keep() {
        transformer = null;
        percent = 99;
        new Thread(() -> {
            boolean ok = copy();
            main.post(() -> {
                if (cancelled) return;
                over(!ok ? "Could not be saved" : sound ? "Audio saved in Music/Novex Player" : "Clip saved in Movies/Novex Player");
            });
        }).start();
    }

    private boolean copy() {
        ContentResolver cr = context.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + (sound ? ".m4a" : ".mp4"));
        v.put(MediaStore.MediaColumns.MIME_TYPE, sound ? "audio/mp4" : "video/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (sound ? "Music" : "Movies") + "/Novex Player");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(sound ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return false;
            try (InputStream in = new FileInputStream(temp()); OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new IOException("not opened");
                byte[] part = new byte[1 << 16];
                for (int n; (n = in.read(part)) > 0; ) {
                    if (cancelled) throw new IOException("cancelled");
                    out.write(part, 0, n);
                }
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return true;
        } catch (IOException | RuntimeException e) {
            if (uri != null) cr.delete(uri, null, null);
            return false;
        }
    }

    private void over(String message) {
        if (running == this) running = null;
        main.removeCallbacks(tick);
        temp().delete();
        SaveService.stop();
        if (message != null) Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }
}
