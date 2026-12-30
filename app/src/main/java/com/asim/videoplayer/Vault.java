package com.asim.videoplayer;

import android.app.Activity;
import android.app.Application;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.MimeTypeMap;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The private folder: videos in the app's own storage, where no gallery and no other app can see them, behind a PIN.
 * The files themselves are not changed or encrypted. A video is never without a whole copy: the original is deleted
 * (by Android, which asks the user) only after the copy is finished, and the other way round when it goes back.
 */
final class Vault {
    static final int SHORTEST = 4, LONGEST = 8;
    private static final int FREE_TRIES = 5, ROUNDS = 100_000;
    private static final long FIRST_WAIT_MS = 30_000, LONGEST_WAIT_MS = 3_600_000, AWAY_MS = 120_000, SPARE = 200L << 20;
    private static final String PART = ".part"; // a copy that is not finished

    /** Copying, listing, deleting: one after the other, whatever screen asked for it. */
    static final ExecutorService io = Executors.newSingleThreadExecutor();

    /** Hears how many bytes of all are done. False stops it. */
    interface Progress { boolean go(long bytes); }

    private final Context context;
    private final SharedPreferences prefs; // not the settings: those go into Android's backup
    private final File dir;

    Vault(Context c) {
        context = c.getApplicationContext();
        prefs = context.getSharedPreferences("private", Context.MODE_PRIVATE);
        dir = dir(context);
        dir.mkdirs();
    }

    private static File dir(Context c) { return new File(c.getFilesDir(), "private"); }

    /** A file of the private folder, however its address is written. */
    static boolean inside(Context c, Uri uri) {
        if (uri.getPath() == null || "content".equals(uri.getScheme()) || uri.getScheme() != null && uri.getScheme().startsWith("http")) return false;
        try {
            return new File(uri.getPath()).getCanonicalPath().startsWith(dir(c).getCanonicalPath() + File.separator);
        } catch (IOException e) {
            return true; // not known: rather not
        }
    }

    // ---------------------------------------------------------------- open or locked

    private static boolean open, away;
    private static Application watched;
    private static long awaySince;
    private static final Set<Activity> started = new HashSet<>();

    static boolean isOpen() { return open; }

    static void lock() { open = false; }

    /** From now on until the app leaves the screen. */
    static void unlock(Activity a) {
        if (watched != a.getApplication()) {
            watched = a.getApplication();
            started.clear();
            watched.registerActivityLifecycleCallbacks(new Screens());
        }
        open = true;
        away = false;
        started.add(a);
    }

    /** Another app is asked for a file on our behalf: that alone does not lock, unless it takes long. */
    static void away(boolean on) { away = on; }

    /** The user presses Home or goes to another app. True: it is locked now, before Android has really stopped the app, which may take a moment. */
    static boolean leaving() {
        if (away) return false;
        open = false;
        return true;
    }

    private static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityStarted(@NonNull Activity a) {
            if (started.isEmpty() && away && SystemClock.elapsedRealtime() - awaySince > AWAY_MS) open = false;
            started.add(a);
        }

        @Override public void onActivityStopped(@NonNull Activity a) {
            started.remove(a);
            if (!started.isEmpty() || a.isChangingConfigurations()) return; // made again in other colours: nobody has left
            if (away) awaySince = SystemClock.elapsedRealtime();
            else open = false;
        }

        @Override public void onActivityCreated(@NonNull Activity a, @Nullable Bundle b) {}
        @Override public void onActivityResumed(@NonNull Activity a) {}
        @Override public void onActivityPaused(@NonNull Activity a) {}
        @Override public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle b) {}
        @Override public void onActivityDestroyed(@NonNull Activity a) {}
    }

    // ---------------------------------------------------------------- the PIN

    boolean hasPin() { return prefs.contains("pin"); }

    /** Slow on purpose: not on the main thread. */
    void setPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs.edit().putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP)).putString("pin", hash(pin, salt)).remove("wrong").remove("wait").commit();
    }

    /** Slow on purpose: not on the main thread. */
    boolean check(String pin) {
        if (waitMs() > 0 || !hasPin()) return false;
        // Written down before the answer is known, so closing the app in time does not help.
        int tries = prefs.getInt("wrong", 0) + 1;
        SharedPreferences.Editor e = prefs.edit().putInt("wrong", tries);
        if (tries >= FREE_TRIES) e.putLong("wait", waitAfter(tries)).putLong("waitFrom", SystemClock.elapsedRealtime());
        e.commit();
        byte[] salt = Base64.decode(prefs.getString("salt", ""), Base64.NO_WRAP);
        if (!MessageDigest.isEqual(hash(pin, salt).getBytes(), prefs.getString("pin", "").getBytes())) return false;
        prefs.edit().remove("wrong").remove("wait").remove("waitFrom").commit();
        return true;
    }

    static long waitAfter(int tries) { return Math.min(LONGEST_WAIT_MS, FIRST_WAIT_MS << Math.min(tries - FREE_TRIES, 10)); }

    /** How long no PIN is taken after too many wrong ones. Not by the clock of the phone, which anybody can change. */
    long waitMs() {
        long wait = prefs.getLong("wait", 0), from = prefs.getLong("waitFrom", 0), now = SystemClock.elapsedRealtime();
        if (wait == 0) return 0;
        if (now < from) prefs.edit().putLong("waitFrom", from = now).apply(); // the phone was restarted
        return Math.max(0, wait - (now - from));
    }

    private static String hash(String pin, byte[] salt) {
        try {
            byte[] h = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256)).getEncoded();
            return Base64.encodeToString(h, Base64.NO_WRAP);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // every Android since 8 has it
        }
    }

    boolean fingerprint() { return prefs.getBoolean("finger", false); }

    /** What happens to the videos in here was read once. */
    boolean told() { return prefs.getBoolean("told", false); }

    void setTold() { prefs.edit().putBoolean("told", true).apply(); }

    void setFingerprint(boolean on) { prefs.edit().putBoolean("finger", on).apply(); }

    // ---------------------------------------------------------------- the videos. All of it off the main thread.

    List<Video> list() {
        List<Video> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (f.getName().endsWith(PART)) { // the app was closed in the middle of a copy: the original is still there
                f.delete();
                continue;
            }
            JSONObject m = about(f.getName());
            out.add(new Video(Uri.fromFile(f), m.optString("name", "Video"), Library.PRIVATE, "Private folder", m.optLong("duration"), f.length(),
                    m.optLong("date", f.lastModified() / 1000), m.optInt("width"), m.optInt("height")));
        }
        return out;
    }

    private JSONObject about(String id) {
        try {
            return new JSONObject(prefs.getString("v " + id, "{}"));
        } catch (JSONException e) {
            return new JSONObject(); // the video counts, not its name
        }
    }

    private static String id(Video v) { return v.uri.getLastPathSegment(); }

    /** Room for the copies, 0 or less when there is not enough. The originals go only afterwards. */
    long room(List<Video> videos) {
        long need = SPARE;
        for (Video v : videos) need += v.size;
        return dir.getUsableSpace() - need;
    }

    /** Copies a video in. {@link #settle} ends the move, when the original is gone. */
    void add(Video v, Progress p) throws IOException {
        String id = UUID.randomUUID().toString(), key = "v " + id;
        File part = new File(dir, id + PART);
        try {
            long size, done;
            try (ParcelFileDescriptor from = context.getContentResolver().openFileDescriptor(v.uri, "r")) {
                if (from == null) throw new IOException("not opened");
                size = from.getStatSize();
                try (InputStream in = new FileInputStream(from.getFileDescriptor()); FileOutputStream out = new FileOutputStream(part)) {
                    done = pump(in, out, p);
                    out.getFD().sync(); // really on the disk
                }
            }
            if (done == 0 || size > 0 && done != size) throw new IOException("only " + done + " of " + size);
            JSONObject m = new JSONObject().put("name", v.name).put("duration", v.duration).put("width", v.width).put("height", v.height)
                    .put("date", System.currentTimeMillis() / 1000).put("from", v.uri.toString());
            if (!prefs.edit().putString(key, m.toString()).commit() || !part.renameTo(new File(dir, id))) throw new IOException("not kept");
        } catch (IOException | RuntimeException | JSONException e) {
            part.delete();
            prefs.edit().remove(key).commit();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static long pump(InputStream in, OutputStream out, Progress p) throws IOException {
        byte[] some = new byte[1 << 18];
        long done = 0;
        for (int n; (n = in.read(some)) > 0; ) {
            out.write(some, 0, n);
            done += n;
            if (!p.go(n)) throw new IOException("stopped");
        }
        return done;
    }

    /**
     * Ends every move that is not ended: where the original is gone, the private video takes over what is known about it.
     * Where it is still there (the user said no, or the app was closed) the copy goes again. Returns how many were moved.
     */
    int settle() {
        int moved = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        Store store = new Store(context);
        for (File f : files) {
            JSONObject m = about(f.getName());
            String from = m.optString("from");
            if (from.isEmpty()) continue;
            if (SeekFixer.size(context, Uri.parse(from)) == f.length()) {
                if (f.delete()) prefs.edit().remove("v " + f.getName()).commit();
                continue;
            }
            m.remove("from");
            prefs.edit().putString("v " + f.getName(), m.toString()).commit();
            store.move(from, Uri.fromFile(f).toString());
            moved++;
        }
        return moved;
    }

    /** Back into the library, in Movies/Novex Player. */
    @RequiresApi(29)
    void giveBack(Video v, Progress p) throws IOException {
        ContentResolver cr = context.getContentResolver();
        File f = new File(v.uri.getPath());
        ContentValues c = new ContentValues();
        c.put(MediaStore.MediaColumns.DISPLAY_NAME, v.name);
        c.put(MediaStore.MediaColumns.MIME_TYPE, mime(v.name));
        c.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Novex Player");
        c.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri to = null;
        try {
            to = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c);
            if (to == null) throw new IOException("not made");
            try (ParcelFileDescriptor d = cr.openFileDescriptor(to, "w")) {
                if (d == null) throw new IOException("not opened");
                try (InputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(d.getFileDescriptor())) {
                    if (pump(in, out, p) != f.length()) throw new IOException("incomplete");
                    out.getFD().sync();
                }
            }
            c.clear();
            c.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (cr.update(to, c, null, null) < 1) throw new IOException("not shown");
        } catch (IOException | RuntimeException e) {
            try {
                if (to != null) cr.delete(to, null, null);
            } catch (RuntimeException ignored) {
                // Android removes what stays pending by itself
            }
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
        new Store(context).move(v.uri.toString(), to.toString());
        drop(v, f);
    }

    /** With another type than the ending says, Android would put a second ending behind the name. */
    static String mime(String name) {
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return type != null && type.startsWith("video/") ? type : "video/mp4";
    }

    void delete(Video v) {
        new Store(context).move(v.uri.toString(), null);
        drop(v, new File(v.uri.getPath()));
    }

    private void drop(Video v, File f) {
        if (f.delete()) prefs.edit().remove("v " + id(v)).commit();
        SeekFixer.copyFor(context, v.uri.toString()).delete();
    }
}
