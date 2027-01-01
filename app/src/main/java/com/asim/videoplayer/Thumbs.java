package com.asim.videoplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.io.File;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Video thumbnails: made on two background threads, kept in a memory cache, skipped if scrolled away. */
final class Thumbs {
    private final Context context;
    private final ContentResolver cr;
    private final Set<Uri> broken = ConcurrentHashMap.newKeySet(); // do not try these on every scroll
    private final ExecutorService pool = Executors.newFixedThreadPool(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<Uri, Bitmap> cache =
            new LruCache<Uri, Bitmap>((int) Math.min(32L << 20, Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(Uri k, Bitmap b) { return b.getByteCount(); }
            };

    private volatile boolean big;
    private boolean waiting; // guarded by this

    /** Sharper pictures for the grid. */
    void setBig(boolean on) {
        if (big == on) return;
        big = on;
        cache.evictAll();
    }

    Thumbs(Context c) {
        context = c.getApplicationContext();
        cr = context.getContentResolver();
    }

    void into(ImageView view, Uri uri) {
        view.setTag(uri);
        Bitmap hit = cache.get(uri);
        view.setImageBitmap(hit);
        if (hit != null || broken.contains(uri)) return;
        pool.execute(() -> {
            if (!mayWork() || view.getTag() != uri) return; // this row already shows another video
            boolean size = big;
            Bitmap b = make(uri);
            if (size != big) return; // the other view was chosen meanwhile, and asks again
            if (b == null) {
                broken.add(uri);
                return;
            }
            cache.put(uri, b);
            main.post(() -> { if (view.getTag() == uri) view.setImageBitmap(b); });
        });
    }

    @SuppressWarnings("deprecation")
    private Bitmap make(Uri uri) {
        try {
            if (Novex.here(context, uri)) return SealedPicture.of(context, uri, big ? 512 : 320, big ? 300 : 188);
            if ("file".equals(uri.getScheme())) { // in the private folder, which MediaStore does not know
                return Build.VERSION.SDK_INT < 29 ? null : ThumbnailUtils.createVideoThumbnail(new File(uri.getPath()), big ? new Size(512, 300) : new Size(320, 188), null);
            }
            if (Build.VERSION.SDK_INT >= 29) return cr.loadThumbnail(uri, big ? new Size(512, 300) : new Size(320, 188), null);
            return MediaStore.Video.Thumbnails.getThumbnail(cr, ContentUris.parseId(uri), MediaStore.Video.Thumbnails.MINI_KIND, null);
        } catch (Exception | OutOfMemoryError e) {
            return null; // broken file: keep the grey box
        }
    }

    /** While a video plays its decoder must not share the phone with the ones that make thumbnails. */
    synchronized void pause(boolean on) {
        waiting = on;
        notifyAll();
    }

    /** Waits as long as it takes. False when the screen is gone. */
    private synchronized boolean mayWork() {
        try {
            while (waiting) wait();
            return true;
        } catch (InterruptedException e) {
            return false;
        }
    }

    /** The files changed: a finished download may have a picture now. */
    void retryBroken() { broken.clear(); }

    void close() { pool.shutdownNow(); }
}
