package com.asim.videoplayer;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The folder "Novex videos" of the library: the {@link Sealed} files made here, and copies of the ones that were opened from other apps.
 * Copies, because a file from WhatsApp may only be read until the player is closed. They stay encrypted.
 */
final class Novex {
    static final String TITLE = "Novex videos";
    /** Where a file manager finds them. */
    static final String FOLDER = "Download/Novex Player";
    private static final String PART = ".part"; // a copy that is not finished
    private static final String OWN = "content://media/external/downloads/"; // where Sealer puts them
    private static final long SPARE = 1L << 30; // nobody asked for the copy, so it must not fill the phone up

    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Files opened from another app, and the address of the same video here. */
    private static final Map<Uri, Uri> twins = new ConcurrentHashMap<>();
    /** Called on the main thread when a video came in. */
    static Runnable changed;

    private final Context context;
    private final SharedPreferences prefs; // number of the file: what is known about it
    private final File dir;

    Novex(Context c) {
        context = c.getApplicationContext();
        prefs = context.getSharedPreferences("novex", Context.MODE_PRIVATE);
        dir = dir(context);
    }

    private static File dir(Context c) { return new File(c.getFilesDir(), "novex"); }

    /** Could be one of the folder, by its address. */
    static boolean here(Context c, Uri uri) {
        return uri.toString().startsWith(OWN) || "file".equals(uri.getScheme()) && dir(c).equals(new File(String.valueOf(uri.getPath())).getParentFile());
    }

    /** In the app's own storage, where no file manager can look. */
    static boolean inside(Uri uri) { return "file".equals(uri.getScheme()); }

    /** The same video in the folder, or null. */
    static Uri twin(Uri uri) { return twins.get(uri); }

    // ---------------------------------------------------------------- all of this off the main thread

    List<Video> list() {
        List<Video> out = new ArrayList<>();
        for (String id : prefs.getAll().keySet()) {
            JSONObject m = about(id);
            Uri uri = address(id, m);
            long size = SeekFixer.size(context, uri);
            if (size <= 0) continue; // deleted with a file manager
            out.add(new Video(uri, m.optString("name", "Video"), Library.NOVEX, TITLE, m.optLong("duration"), size, m.optLong("date"), m.optInt("width"), m.optInt("height")));
        }
        return out;
    }

    private JSONObject about(String id) {
        try {
            return new JSONObject(prefs.getString(id, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private Uri address(String id, JSONObject m) { return m.has("uri") ? Uri.parse(m.optString("uri")) : Uri.fromFile(new File(dir, id)); }

    private String idOf(Uri uri) {
        for (String id : prefs.getAll().keySet()) if (address(id, about(id)).equals(uri)) return id;
        return null;
    }

    /** A null uri: it lies in our own folder. */
    private boolean write(String id, Uri uri, String name, long duration, int width, int height) {
        try {
            JSONObject m = new JSONObject().put("name", name).put("duration", duration).put("width", width).put("height", height).put("date", System.currentTimeMillis() / 1000);
            if (uri != null) m.put("uri", uri.toString());
            return prefs.edit().putString(id, m.toString()).commit();
        } catch (JSONException e) {
            return false;
        }
    }

    /** One that was made on this phone, from the video "of". */
    void made(Sealed s, Uri uri, String name, Video of) { write(s.id(), uri, name, of.duration, of.width, of.height); }

    /** Copies a file of another app, which is open in the player. Then runs done on the main thread, if there is a new one now. */
    void keep(Uri from, Sealed s, String name, long duration, int width, int height, Runnable done) {
        io.execute(() -> {
            Uri there = address(s.id(), about(s.id()));
            if (SeekFixer.size(context, there) == s.size()) { // the same file was opened before, or made here
                twins.put(from, there);
                return;
            }
            if (!copy(from, s) || !write(s.id(), null, name, duration, width, height)) return;
            twins.put(from, Uri.fromFile(new File(dir, s.id())));
            new Handler(Looper.getMainLooper()).post(() -> {
                done.run();
                if (changed != null) changed.run();
            });
        });
    }

    /** One that another phone sends, as it is. "in" begins at the head of the file, which is size bytes long. */
    void receive(InputStream in, long size, String name, long duration, int width, int height) throws IOException {
        byte[] head = new byte[Sealed.HEAD];
        Sealed.fill(in, head);
        if (!Sealed.is(head)) throw new IOException("not one of ours");
        String id = Sealed.id(head);
        Uri there = address(id, about(id));
        boolean have = SeekFixer.size(context, there) == size;
        dir.mkdirs();
        File part = new File(dir, id + ".in" + PART);
        try {
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(head);
                byte[] some = new byte[1 << 16];
                for (int n; (n = in.read(some)) > 0; ) out.write(some, 0, n);
                out.getFD().sync();
            }
            if (part.length() != size) throw new IOException("incomplete");
            if (have) return; // it was here before
            if (!part.renameTo(new File(dir, id)) || !write(id, null, name, duration, width, height)) throw new IOException("not kept");
        } finally {
            part.delete();
        }
    }

    private boolean copy(Uri from, Sealed s) {
        dir.mkdirs();
        File[] old = dir.listFiles((d, n) -> n.endsWith(PART) && !n.endsWith(".in" + PART)); // the app was closed in the middle of it
        if (old != null) for (File f : old) f.delete();
        if (dir.getUsableSpace() < s.size() + SPARE) return false;
        File part = new File(dir, s.id() + PART);
        try (InputStream in = context.getContentResolver().openInputStream(from); FileOutputStream out = new FileOutputStream(part)) {
            if (in == null) throw new IOException("not opened");
            byte[] some = new byte[1 << 18];
            for (int n; (n = in.read(some)) > 0; ) out.write(some, 0, n);
            out.getFD().sync();
            if (part.length() == s.size() && part.renameTo(new File(dir, s.id()))) return true;
        } catch (IOException | RuntimeException e) {
            // it can still be watched where it is
        }
        part.delete();
        return false;
    }

    /** For people: the folder and the name of a file that is not inside the app. Asked every time, since a file manager may have moved it. */
    String[] where(Video v) {
        String[] usual = {"Phone/" + FOLDER, Util.fileName(v.name) + Sealed.ENDING};
        if (Build.VERSION.SDK_INT < 29) return usual;
        String[] cols = {MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.DISPLAY_NAME};
        try (Cursor c = context.getContentResolver().query(v.uri, cols, null, null, null)) {
            if (c == null || !c.moveToFirst() || c.getString(0) == null || c.getString(2) == null) return usual;
            return new String[] {Library.place(c.getString(0), MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(c.getString(1))), c.getString(2)};
        } catch (RuntimeException e) {
            return usual;
        }
    }

    /** One from inside the app was copied to this address, see Copier. Everything known about it goes along, and the old file is deleted. */
    void moved(Video v, Uri to) throws IOException {
        String id = idOf(v.uri), from = v.uri.toString(), now = to.toString();
        try {
            if (id == null || !prefs.edit().putString(id, about(id).put("uri", now).toString()).commit()) throw new IOException("not known");
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Store store = new Store(context);
        boolean liked = store.favourite(from), last = from.equals(store.prefs.getString("last", null));
        store.move(from, now);
        if (liked) store.setFavourite(now, true);
        if (last) store.prefs.edit().putString("last", now).apply();
        Map<String, List<String>> lists = store.playlists();
        for (List<String> l : lists.values()) l.replaceAll(u -> u.equals(from) ? now : u);
        store.setPlaylists(lists);
        twins.replaceAll((other, here) -> here.equals(v.uri) ? to : here);
        new File(v.uri.getPath()).delete();
    }

    boolean delete(Video v) {
        String id = idOf(v.uri);
        try {
            boolean gone = inside(v.uri) ? new File(v.uri.getPath()).delete() : context.getContentResolver().delete(v.uri, null, null) > 0;
            if (!gone) return false;
        } catch (RuntimeException e) {
            return false;
        }
        twins.values().remove(v.uri);
        if (id != null) prefs.edit().remove(id).commit();
        new Store(context).move(v.uri.toString(), null);
        return true;
    }

    void rename(Video v, String name) {
        String id = idOf(v.uri);
        if (id == null) return;
        try {
            prefs.edit().putString(id, about(id).put("name", name).toString()).commit();
            if (inside(v.uri)) return;
            ContentValues c = new ContentValues();
            c.put(MediaStore.MediaColumns.DISPLAY_NAME, Util.fileName(name) + Sealed.ENDING);
            context.getContentResolver().update(v.uri, c, null, null);
        } catch (JSONException | RuntimeException e) {
            // the file keeps its old name: only seen outside of the app
        }
    }

    /** An address other apps can read, with a proper file name. */
    Uri shared(Video v) {
        return inside(v.uri) ? FileProvider.getUriForFile(context, context.getPackageName() + ".files", new File(v.uri.getPath()), Util.fileName(v.name) + Sealed.ENDING) : v.uri;
    }
}
