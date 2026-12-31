package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.widget.Toast;
import androidx.annotation.RequiresApi;
import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;

/**
 * Makes a {@link Sealed} copy of a video in Download/Novex Player. The video itself is not touched. One at a time.
 * Like {@link Saver} it does not belong to a screen, and {@link SaveService} keeps it going.
 */
@RequiresApi(29) // before that, saving a file needs one more permission
final class Sealer {
    interface Listener {
        void progress(int percent);
        /** A null file: it did not work, or was stopped. */
        void over(Uri file, String name);
    }

    /** The screen that shows it, if there is one. */
    static Listener listener;
    private static Sealer running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Video from;
    private final String name; // of the file
    private volatile boolean cancelled;
    private int percent;

    private Sealer(Context c, Video from, String name) {
        context = c.getApplicationContext();
        this.from = from;
        this.name = name;
    }

    static boolean busy() { return running != null; }

    static int percent() { return running == null ? 0 : running.percent; }

    /** A null password: every Novex Player can play it. */
    static void start(Context c, Video from, String password) {
        if (running != null || Saver.busy()) return;
        Sealer s = running = new Sealer(c, from, Util.fileName(from.name) + Sealed.ENDING);
        SaveService.start(c);
        new Thread(() -> {
            Uri made = null;
            String why = null;
            try {
                made = s.make(password);
            } catch (Sealed.Refused e) {
                why = e.getMessage();
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                why = "The Novex-only video could not be made";
            }
            Uri file = made;
            String message = why;
            s.main.post(() -> s.over(file, message));
        }).start();
    }

    static void cancel() { if (running != null) running.cancelled = true; }

    private Uri make(String password) throws IOException, GeneralSecurityException {
        ContentResolver cr = context.getContentResolver();
        Uri to = null;
        try (ParcelFileDescriptor in = cr.openFileDescriptor(from.uri, "r")) {
            if (in == null) throw new IOException("not opened");
            long length = in.getStatSize();
            if (length <= 0) throw new IOException("length not known");
            Sealed sealed = Sealed.create(password, length);
            if (context.getCacheDir().getUsableSpace() < sealed.size() + (100L << 20)) throw new Sealed.Refused("Not enough storage on the phone");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream"); // with any other, Android would put its own ending behind ours
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Novex Player");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            to = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (to == null) throw new IOException("not made");
            try (ParcelFileDescriptor d = cr.openFileDescriptor(to, "w")) {
                if (d == null) throw new IOException("not opened");
                try (InputStream video = new FileInputStream(in.getFileDescriptor()); FileOutputStream file = new FileOutputStream(d.getFileDescriptor())) {
                    OutputStream out = new BufferedOutputStream(file, 1 << 18);
                    write(sealed, video, out);
                    out.flush();
                    file.getFD().sync(); // really on the disk
                }
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (cr.update(to, v, null, null) < 1) throw new IOException("not shown");
            new Novex(context).made(sealed, to, Util.fileName(from.name), from);
            return to;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            try {
                if (to != null) cr.delete(to, null, null);
            } catch (RuntimeException ignored) {
                // Android removes what stays pending by itself
            }
            if (cancelled) return null;
            throw e;
        }
    }

    private void write(Sealed sealed, InputStream video, OutputStream out) throws IOException, GeneralSecurityException {
        sealed.writeHead(out);
        byte[] plain = new byte[Sealed.BLOCK], closed = new byte[Sealed.BLOCK + Sealed.TAG];
        int shown = -1;
        for (long block = 0; block * Sealed.BLOCK < sealed.length; block++) {
            int want = sealed.bytesIn(block);
            for (int have = 0, n; have < want; have += n) if ((n = video.read(plain, have, want - have)) < 0) throw new IOException("shorter than it said");
            out.write(closed, 0, sealed.seal(block, plain, want, closed));
            if (cancelled) throw new IOException("stopped");
            int part = (int) ((block + 1) * Sealed.BLOCK * 100 / Math.max(sealed.length, Sealed.BLOCK));
            if (part == shown) continue;
            int now = shown = Math.min(99, part);
            main.post(() -> {
                percent = now;
                if (listener != null) listener.progress(now);
                SaveService.show("Making Novex-only video... " + now + "%");
            });
        }
        if (video.read() >= 0) throw new IOException("longer than it said"); // still being recorded
    }

    private void over(Uri file, String why) {
        running = null;
        SaveService.stop();
        if (listener != null) listener.over(file, name);
        String text = file != null ? listener == null ? "Novex-only video saved in Download/Novex Player" : null : why;
        if (text != null) Toast.makeText(context, text, Toast.LENGTH_LONG).show();
    }
}
