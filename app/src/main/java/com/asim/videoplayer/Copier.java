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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Copies videos into another folder, one after the other. The videos themselves are not touched,
 * except Novex-only ones: those come from inside the app, and do not stay there too.
 * Like {@link Saver} it does not belong to a screen, and {@link SaveService} keeps it going.
 */
@RequiresApi(29) // before that, saving a file needs one more permission
final class Copier {
    interface Listener {
        void progress(int percent);
        void over(String message);
    }

    /** The screen that shows it, if there is one. */
    static Listener listener;
    private static Copier running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final List<Video> from;
    private final String folder; // like "Movies/Drama"
    private long all, done;
    private volatile boolean cancelled;
    private int percent, shown = -1;

    private Copier(Context c, List<Video> from, String folder) {
        context = c.getApplicationContext();
        this.from = from;
        this.folder = folder;
        for (Video v : from) all += v.size;
    }

    static boolean busy() { return running != null; }

    static int percent() { return running == null ? 0 : running.percent; }

    static void start(Context c, List<Video> from, String folder) {
        if (running != null || Saver.busy() || Sealer.busy()) return;
        Copier s = running = new Copier(c, from, folder);
        SaveService.start(c);
        new Thread(() -> {
            String message = s.work();
            s.main.post(() -> s.over(message));
        }).start();
    }

    static void cancel() { if (running != null) running.cancelled = true; }

    private String work() {
        if (context.getCacheDir().getUsableSpace() < all + (100L << 20)) return "Not enough storage on the phone";
        int good = 0;
        long before = 0;
        for (Video v : from) {
            if (cancelled) break;
            try {
                copy(v);
                good++;
            } catch (IOException | RuntimeException e) {
                // the others may still work
            }
            done = before += v.size;
        }
        if (good == from.size() && from.get(0).folderId == Library.NOVEX) return "Now in " + folder + ". File managers can see it there";
        String to = " copied to " + folder;
        return good == from.size() ? (good == 1 ? "1 video" : good + " videos") + to
                : cancelled ? "Stopped. " + good + " of " + from.size() + to : good + " of " + from.size() + to + ". The others could not be copied";
    }

    private void copy(Video v) throws IOException {
        ContentResolver cr = context.getContentResolver();
        ContentValues c = new ContentValues();
        boolean novex = v.folderId == Library.NOVEX;
        c.put(MediaStore.MediaColumns.DISPLAY_NAME, novex ? Util.fileName(v.name) + Sealed.ENDING : v.name); // Android adds a number when it is taken
        String type = novex ? "application/octet-stream" : cr.getType(v.uri); // see Sealer
        if (type != null) c.put(MediaStore.MediaColumns.MIME_TYPE, type);
        c.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
        c.put(MediaStore.MediaColumns.IS_PENDING, 1);
        boolean download = folder.equals("Download") || folder.startsWith("Download/"); // Android wants these in a table of their own
        Uri to = cr.insert(download ? MediaStore.Downloads.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c);
        if (to == null) throw new IOException("not made");
        try {
            try (ParcelFileDescriptor a = cr.openFileDescriptor(v.uri, "r"); ParcelFileDescriptor b = cr.openFileDescriptor(to, "w")) {
                if (a == null || b == null) throw new IOException("not opened");
                try (FileInputStream in = new FileInputStream(a.getFileDescriptor()); FileOutputStream out = new FileOutputStream(b.getFileDescriptor())) {
                    byte[] part = new byte[1 << 18];
                    for (int n; (n = in.read(part)) >= 0; ) {
                        if (cancelled) throw new IOException("stopped");
                        out.write(part, 0, n);
                        done += n;
                        show();
                    }
                    out.getFD().sync(); // really on the disk
                }
            }
            c.clear();
            c.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (cr.update(to, c, null, null) < 1) throw new IOException("not shown");
            if (novex) new Novex(context).moved(v, to);
        } catch (IOException | RuntimeException e) {
            try {
                cr.delete(to, null, null);
            } catch (RuntimeException ignored) {
                // Android removes what stays pending by itself
            }
            throw e;
        }
    }

    private void show() {
        int now = (int) Math.min(99, done * 100 / Math.max(1, all));
        if (now == shown) return;
        shown = now;
        main.post(() -> {
            percent = now;
            if (listener != null) listener.progress(now);
            SaveService.show("Copying... " + now + "%");
        });
    }

    private void over(String message) {
        running = null;
        SaveService.stop();
        if (listener != null) listener.over(message);
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }
}
