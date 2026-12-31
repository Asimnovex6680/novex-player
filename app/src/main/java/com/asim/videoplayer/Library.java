package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import androidx.annotation.RequiresApi;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Reads every video on the phone from MediaStore. Call off the main thread. */
final class Library {
    static final String[] SORTS = {"Newest first", "Oldest first", "Name (A-Z)", "Largest first", "Longest first"};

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

    static List<Video> load(ContentResolver cr) { return read(cr, MediaStore.Video.Media.DATE_ADDED, null); }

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
    }
}
