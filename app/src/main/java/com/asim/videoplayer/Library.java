package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.annotation.RequiresApi;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reads every video on the phone from MediaStore. Call off the main thread. */
final class Library {
    static final String[] SORTS = {"Newest first, episodes by number", "Oldest first", "Name (A-Z)", "Largest first", "Longest first", "Newest first, always"};

    static final int BY_NAME = 2, BY_SIZE = 3;

    /** Folders that are not on the phone: the app fills them itself. Android's own numbers are only 32 bits long. */
    static final long FAVOURITES = Long.MIN_VALUE, UNFINISHED = Long.MIN_VALUE + 1;

    /** The private folder, see Vault. Never one of the lines of the library. */
    static final long PRIVATE = Long.MIN_VALUE + 2;

    /** Novex-only videos, see Novex. */
    static final long NOVEX = Long.MIN_VALUE + 3;

    /** The user's playlists come after these. Their numbers are made from the name, so they stay the same. */
    private static final long PLAYLISTS = Long.MIN_VALUE + 1000;

    static long playlist(String name) { return PLAYLISTS + (name.hashCode() & 0xffffffffL); }

    static boolean isPlaylist(long folder) { return folder >= PLAYLISTS && folder <= PLAYLISTS + 0xffffffffL; }

    static boolean madeUp(long folder) { return folder == FAVOURITES || folder == UNFINISHED || isPlaylist(folder); }

    /** The list the player steps through with next / previous. Too big to put in an Intent. */
    static List<Video> queue = Collections.emptyList();

    private Library() {}

    /** Number of a folder: where it is on the phone, like "Phone/Movies/Novex Player". For people, not for opening files. */
    static Map<Long, String> places = Collections.emptyMap();

    static List<Video> load(ContentResolver cr) {
        places = places(cr);
        return tellApart(read(cr, MediaStore.Video.Media.DATE_ADDED, null), places);
    }

    // ---------------------------------------------------------------- the last list: the app opens with it, and not with an empty screen

    private static final int FORMAT = 1;
    private static byte[] kept; // what the file holds

    private static File file(Context c) { return new File(c.getCacheDir(), "library"); } // not in a backup

    static synchronized void remember(Context c, List<Video> videos) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT);
            out.writeInt(videos.size());
            for (Video v : videos) {
                out.writeUTF(v.uri.toString());
                out.writeUTF(v.name);
                out.writeUTF(v.folder);
                for (long n : new long[] {v.folderId, v.duration, v.size, v.date}) out.writeLong(n);
                out.writeInt(v.width);
                out.writeInt(v.height);
            }
            if (Arrays.equals(kept, bytes.toByteArray()) && file(c).exists()) return;
            File part = new File(c.getCacheDir(), "library.part");
            try (FileOutputStream f = new FileOutputStream(part)) {
                bytes.writeTo(f);
            }
            if (part.renameTo(file(c))) kept = bytes.toByteArray();
        } catch (IOException e) {
            // then the next start is a little slower
        }
    }

    /** Quick enough for the main thread. Some may be gone by now: {@link #load} follows. */
    static synchronized List<Video> remembered(Context c) {
        List<Video> out = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file(c)), 1 << 16))) {
            if (in.readInt() != FORMAT) return out;
            for (int n = in.readInt(); n > 0; n--) {
                Uri uri = Uri.parse(in.readUTF());
                String name = in.readUTF(), folder = in.readUTF();
                long id = in.readLong(), duration = in.readLong(), size = in.readLong(), date = in.readLong();
                out.add(new Video(uri, name, id, folder, duration, size, date, in.readInt(), in.readInt()));
            }
        } catch (IOException | RuntimeException e) {
            return new ArrayList<>(); // the first start, or Android has emptied the cache
        }
        return out;
    }

    /** What goes into the private folder must not be seen again, not even for a moment. */
    static synchronized void forget(Context c) {
        file(c).delete();
        kept = null;
    }

    @SuppressWarnings("deprecation")
    private static Map<Long, String> places(ContentResolver cr) {
        boolean paths = Build.VERSION.SDK_INT >= 29;
        String[] cols = paths ? new String[] {MediaStore.Video.Media.BUCKET_ID, MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.VOLUME_NAME}
                : new String[] {MediaStore.Video.Media.BUCKET_ID, MediaStore.Video.Media.DATA};
        Map<Long, String> out = new HashMap<>();
        try (Cursor c = cr.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, null, null, null)) {
            while (c != null && c.moveToNext()) {
                if (out.containsKey(c.getLong(0)) || c.getString(1) == null) continue;
                out.put(c.getLong(0), paths ? place(c.getString(1), MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(c.getString(2))) : place(c.getString(1)));
            }
        } catch (RuntimeException e) {
            // then the folders have only their names
        }
        return out;
    }

    /** What Android calls the folder when an app may put videos there, or else null. */
    static String target(String place, boolean copy) {
        if (place == null || !place.startsWith("Phone/")) return null;
        String path = place.substring(6), top = path.split("/")[0];
        return top.equals("Movies") || top.equals("DCIM") || Build.VERSION.SDK_INT >= 30 && top.equals("Pictures") || copy && top.equals("Download") ? path : null;
    }

    static String place(String relative, boolean phone) { return ((phone ? "Phone/" : "SD card/") + relative).replaceAll("/+$", ""); }

    /** Before Android 10: from the path of a video. */
    static String place(String file) {
        String dir = file.substring(0, Math.max(0, file.lastIndexOf('/')));
        return dir.startsWith("/storage/emulated/") ? dir.replaceFirst("/storage/emulated/\\d+", "Phone") : dir.replaceFirst("/storage/[^/]+", "SD card");
    }

    /** Two folders may have the same name. Then it says where they are: "Novex Player (Movies)" and "Novex Player (Download)". */
    static List<Video> tellApart(List<Video> videos, Map<Long, String> places) {
        Map<String, Set<Long>> same = new HashMap<>();
        for (Video v : videos) same.computeIfAbsent(v.folder.toLowerCase(Locale.ROOT), k -> new HashSet<>()).add(v.folderId);
        Map<Long, String> marks = new HashMap<>();
        for (Set<Long> ids : same.values()) {
            if (ids.size() < 2 || !places.keySet().containsAll(ids)) continue;
            for (int how = 0; how < 3; how++) { // as short as possible
                Map<Long, String> now = new HashMap<>();
                for (long id : ids) now.put(id, mark(places.get(id), how));
                if (how < 2 && new HashSet<>(now.values()).size() < ids.size()) continue;
                marks.putAll(now);
                break;
            }
        }
        if (marks.isEmpty()) return videos;
        List<Video> out = new ArrayList<>();
        for (Video v : videos) {
            String mark = marks.get(v.folderId);
            out.add(mark == null ? v : new Video(v.uri, v.name, v.folderId, v.folder + " (" + mark + ")", v.duration, v.size, v.date, v.width, v.height));
        }
        return out;
    }

    /** The folder around it, only the phone or the card, or everything. */
    private static String mark(String place, int how) {
        int end = place.lastIndexOf('/');
        String around = end < 0 ? place : place.substring(0, end);
        return how == 0 ? around.substring(around.lastIndexOf('/') + 1) : how == 1 ? place.substring(0, Math.max(place.indexOf('/'), 0)) : around;
    }

    /** What is in Android's recycle bin, the next one to go first. Here date is the day it is deleted for good. */
    @RequiresApi(30)
    static List<Video> trashed(ContentResolver cr) {
        Bundle only = new Bundle();
        only.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY);
        List<Video> out = read(cr, MediaStore.Video.Media.DATE_EXPIRES, only);
        out.sort(Comparator.comparingLong(v -> v.date));
        return out;
    }

    private static List<Video> read(ContentResolver cr, String date, Bundle args) {
        String[] cols = {
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.BUCKET_ID,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
            date, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT};
        List<Video> out = new ArrayList<>();
        try (Cursor c = cr.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, args, null)) {
            while (c != null && c.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                String name = c.getString(1), folder = c.getString(3);
                out.add(new Video(uri, name == null ? "Video" : name, c.getLong(2), folder == null ? "Phone" : folder,
                        c.getLong(4), c.getLong(5), c.getLong(6), c.getInt(7), c.getInt(8)));
            }
        } catch (RuntimeException e) {
            // Permission taken away, or a broken MediaStore on the phone: show what was read so far.
        }
        return out;
    }

    /** A series comes as one block, where its newest episode would be: 1, 2, 3 and so on. */
    private static void episodes(List<Video> v) {
        Map<String, List<Video>> series = new HashMap<>();
        for (Video x : v) if (Episode.of(x.name).number >= 0) series.computeIfAbsent(x.folderId + Episode.of(x.name).series, k -> new ArrayList<>()).add(x);
        List<Video> out = new ArrayList<>();
        for (Video x : v) {
            Episode e = Episode.of(x.name);
            List<Video> all = e.number < 0 ? null : series.get(x.folderId + e.series);
            if (all == null) out.add(x);
            else if (!all.isEmpty()) {
                all.sort((a, b) -> {
                    int c = Integer.compare(Episode.of(a.name).number, Episode.of(b.name).number);
                    return c != 0 ? c : Util.compareNames(a.name, b.name);
                });
                out.addAll(all);
                all.clear(); // done
            }
        }
        for (int i = 0; i < out.size(); i++) v.set(i, out.get(i));
    }

    static void sort(List<Video> v, int how) {
        Comparator<Video> c;
        switch (how) {
            case 1: c = Comparator.comparingLong(x -> x.date); break;
            case BY_NAME: c = (a, b) -> Util.compareNames(a.name, b.name); break;
            case BY_SIZE: c = (a, b) -> Long.compare(b.size, a.size); break;
            case 4: c = (a, b) -> Long.compare(b.duration, a.duration); break;
            default: c = (a, b) -> Long.compare(b.date, a.date);
        }
        v.sort(c);
        if (how == 0) episodes(v);
    }
}
