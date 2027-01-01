package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import androidx.annotation.RequiresApi;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The folder "Novex videos" of the library: the {@link Sealed} files made here, the ones that were received or opened from other apps, and what {@link #library} finds on the phone.
 * Of the opened ones a copy is kept, because a file from WhatsApp may only be read until the player is closed. They stay encrypted.
 */
final class Novex {
    static final String TITLE = "Novex videos";
    /** Where a file manager finds them. */
    static final String FOLDER = "Download/Novex Player";
    private static final String PART = ".part"; // a copy that is not finished
    private static final String OWN = "content://media/external/downloads/"; // where Sealer puts them
    private static final String FILES = "content://media/external/file/"; // the same ones after a file manager moved them out of Download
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
        String s = uri.toString();
        if ("content".equals(uri.getScheme()) && !s.startsWith(OWN) && new Novex(c).idOf(uri) != null) return true;
        return s.startsWith(OWN) || "file".equals(uri.getScheme()) && dir(c).equals(new File(String.valueOf(uri.getPath())).getParentFile());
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
            library(true); // perhaps it lies on the phone, and a file manager has opened it
            Uri there = address(s.id(), about(s.id()));
            if (SeekFixer.size(context, there) == s.size()) { // the same file was opened before, or made here
                twins.put(from, there);
                return;
            }
            Uri to = copy(from, s, name);
            if (to == null || !write(s.id(), inside(to) ? null : to, name, duration, width, height)) return;
            twins.put(from, to);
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
        Uri to = have || Build.VERSION.SDK_INT < 29 ? null : fresh(name);
        if (to != null) {
            fill(to, head, in, size);
            if (!write(id, to, name, duration, width, height)) throw new IOException("not kept");
            return;
        }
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

    /** A new file in Download, still empty. Null when this phone does not want it. */
    @RequiresApi(29)
    private Uri fresh(String name) {
        ContentValues v = named(name);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        try {
            return context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Nothing half done stays. */
    @RequiresApi(29)
    private void fill(Uri to, byte[] head, InputStream in, long size) throws IOException {
        ContentResolver cr = context.getContentResolver();
        try {
            try (ParcelFileDescriptor d = cr.openFileDescriptor(to, "w")) {
                if (d == null) throw new IOException("not opened");
                try (FileOutputStream out = new FileOutputStream(d.getFileDescriptor())) {
                    out.write(head);
                    byte[] some = new byte[1 << 18];
                    long done = head.length;
                    for (int n; (n = in.read(some)) > 0; done += n) out.write(some, 0, n);
                    if (done != size) throw new IOException("incomplete");
                    out.getFD().sync();
                }
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (cr.update(to, v, null, null) < 1) throw new IOException("not shown");
        } catch (IOException | RuntimeException e) {
            try {
                cr.delete(to, null, null);
            } catch (RuntimeException ignored) {
                // Android removes what stays pending by itself
            }
            throw e;
        }
    }

    /** Into Download, where a file manager sees it too. One that lies in Download already is kept inside the app: there would be two of them. */
    private Uri copy(Uri from, Sealed s, String name) {
        String at = Uri.decode(from.toString());
        if (Build.VERSION.SDK_INT >= 29 && !at.contains("/Download/") && !at.contains(".downloads.")) {
            if (dir.getParentFile().getUsableSpace() < s.size() + SPARE) return null;
            Uri to = fresh(name);
            try (InputStream in = to == null ? null : context.getContentResolver().openInputStream(from)) {
                if (in != null) {
                    fill(to, new byte[0], in, s.size());
                    return to;
                }
                if (to != null) context.getContentResolver().delete(to, null, null);
            } catch (IOException | RuntimeException e) {
                // then inside
            }
        }
        return copyInside(from, s) ? Uri.fromFile(new File(dir, s.id())) : null;
    }

    private boolean copyInside(Uri from, Sealed s) {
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
        if (document(v.uri) && !DISK.equals(v.uri.getAuthority())) return usual;
        if (document(v.uri)) { // "primary:Movies/Drama/Episode 1.novex"
            String[] at = DocumentsContract.getDocumentId(v.uri).split(":", 2);
            String path = at[at.length - 1];
            int end = path.lastIndexOf('/');
            return new String[] {Library.place((at[0].equals("home") ? "Documents/" : "") + path.substring(0, Math.max(0, end)), at[0].equals("primary") || at[0].equals("home")), path.substring(end + 1)};
        }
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
        String id = idOf(v.uri);
        if (id == null || !follow(id, to)) throw new IOException("not known");
        new File(v.uri.getPath()).delete();
    }

    /** A video we know has a new address. Everything known about it goes along. */
    private boolean follow(String id, Uri to) {
        Uri old = address(id, about(id));
        String from = old.toString(), now = to.toString();
        if (from.equals(now)) return true;
        try {
            if (!prefs.edit().putString(id, about(id).put("uri", now).toString()).commit()) return false;
        } catch (JSONException e) {
            return false;
        }
        Store store = new Store(context);
        boolean liked = store.favourite(from), last = from.equals(store.prefs.getString("last", null));
        store.move(from, now);
        if (liked) store.setFavourite(now, true);
        if (last) store.prefs.edit().putString("last", now).apply();
        Map<String, List<String>> lists = store.playlists();
        for (List<String> l : lists.values()) l.replaceAll(u -> u.equals(from) ? now : u);
        store.setPlaylists(lists);
        twins.replaceAll((other, here) -> here.equals(old) ? to : here);
        return true;
    }

    // ---------------------------------------------------------------- files that lie somewhere on the phone

    private static final String DISK = "com.android.externalstorage.documents";
    /** Address and size of a file: its number, or "" when it is not one of ours. Files are only looked into once. */
    private static final Map<String, String> looked = new ConcurrentHashMap<>();

    /** Chosen by the user in 3.9.2 or 3.9.3. Now they are found without that. */
    private static boolean document(Uri uri) { return String.valueOf(uri.getAuthority()).endsWith(".documents"); }

    /** Every video for the library. To Android ours are broken videos, wherever they lie: here they leave their folders for "Novex videos". */
    List<Video> library(boolean allowed) {
        Map<Uri, String> files = new LinkedHashMap<>();
        Store store = new Store(context);
        if (Build.VERSION.SDK_INT >= 29 && !store.is("newNames", false) && ours(files)) store.set("newNames", true); // once: it takes a while on a full phone
        List<Video> all = allowed ? Library.load(context.getContentResolver()) : new ArrayList<>();
        all.removeIf(v -> {
            if (v.duration > 0 && !v.name.toLowerCase(Locale.ROOT).contains(Sealed.OLD) || number(v.uri, v.size).isEmpty()) return false;
            files.put(v.uri, v.name);
            return true;
        });
        add(files);
        all.addAll(list());
        return all;
    }

    /** From the head of a file, so it is known again after it was moved or renamed. */
    private String number(Uri uri, long size) {
        String key = uri + " " + size, known = looked.get(key);
        if (known != null) return known;
        byte[] head = new byte[Sealed.HEAD];
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return "";
            Sealed.fill(in, head);
        } catch (IOException | RuntimeException e) {
            return ""; // shorter than a head, or not readable: asked again next time
        }
        String id = Sealed.is(head) ? Sealed.id(head) : "";
        looked.put(key, id);
        return id;
    }

    /** The same one in two places is listed once. */
    private void add(Map<Uri, String> files) {
        for (Map.Entry<Uri, String> f : files.entrySet()) {
            Uri uri = f.getKey();
            if (idOf(uri) != null) continue;
            String id = number(uri, SeekFixer.size(context, uri));
            if (id.isEmpty()) continue;
            if (prefs.contains(id)) {
                if (SeekFixer.size(context, address(id, about(id))) <= 0) follow(id, uri);
                continue;
            }
            long[] m = SealedPicture.about(context, uri);
            write(id, uri, Sealed.plain(f.getValue()), m[0], (int) m[1], (int) m[2]);
        }
    }

    /** The files of this app. Those from before 3.9.4 get the new ending, or they would be lost as soon as a file manager moves them. False when that did not work for all. */
    @RequiresApi(29)
    private boolean ours(Map<Uri, String> files) {
        boolean good = true;
        ContentResolver cr = context.getContentResolver();
        String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE};
        try (Cursor c = cr.query(MediaStore.Files.getContentUri("external"), cols, MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?", new String[] {"%" + Sealed.OLD}, null)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(1);
                if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(Sealed.OLD)) continue;
                Uri uri = ContentUris.withAppendedId(Uri.parse(String.valueOf(c.getString(2)).startsWith("Download/") ? OWN : FILES), c.getLong(0));
                files.put(uri, name);
                if (number(uri, c.getLong(3)).isEmpty()) continue;
                try {
                    good &= cr.update(uri, named(Sealed.plain(name)), null, null) > 0;
                } catch (RuntimeException e) {
                    good = false;
                }
            }
        } catch (RuntimeException e) {
            return false; // then only the ones we know
        }
        return good;
    }

    private static ContentValues named(String name) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, Util.fileName(name) + Sealed.ENDING);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4"); // whatever is inside: has to fit the ending
        return v;
    }

    /** The address Android wants when it asks the user for us, because another app has put the file there. Null when it cannot ask. */
    static Uri askable(Uri uri) {
        return MediaStore.AUTHORITY.equals(uri.getAuthority()) ? ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentUris.parseId(uri)) : null;
    }

    /** Of one with a password nothing is known before it is played. */
    void learn(Uri uri, long duration, int width, int height) {
        io.execute(() -> {
            String id = idOf(uri);
            JSONObject m = id == null ? null : about(id);
            if (m == null || m.optLong("duration") > 0 || duration <= 0) return;
            try {
                prefs.edit().putString(id, m.put("duration", duration).put("width", width).put("height", height).toString()).commit();
            } catch (JSONException e) {
                return;
            }
            new Handler(Looper.getMainLooper()).post(() -> { if (changed != null) changed.run(); });
        });
    }

    boolean delete(Video v) {
        String id = idOf(v.uri);
        try {
            boolean gone = SeekFixer.size(context, v.uri) <= 0 || (inside(v.uri) ? new File(v.uri.getPath()).delete() : document(v.uri) ? DocumentsContract.deleteDocument(context.getContentResolver(), v.uri) : context.getContentResolver().delete(v.uri, null, null) > 0);
            if (!gone) return false;
        } catch (IOException | RuntimeException e) {
            return false;
        }
        twins.values().remove(v.uri);
        if (id != null) prefs.edit().remove(id).commit();
        new Store(context).move(v.uri.toString(), null);
        return true;
    }

    /** False: in the app it has the new name, but the file belongs to another app. */
    boolean rename(Video v, String name) {
        String id = idOf(v.uri);
        if (id == null) return true;
        try {
            prefs.edit().putString(id, about(id).put("name", name).toString()).commit();
            return inside(v.uri) || document(v.uri) || context.getContentResolver().update(v.uri, named(name), null, null) > 0;
        } catch (JSONException | RuntimeException e) {
            return false;
        }
    }

    /** An address other apps can read, with a proper file name. */
    Uri shared(Video v) {
        return inside(v.uri) ? FileProvider.getUriForFile(context, context.getPackageName() + ".files", new File(v.uri.getPath()), Util.fileName(v.name) + Sealed.ENDING) : v.uri;
    }
}
