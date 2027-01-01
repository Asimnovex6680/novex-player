package com.asim.videoplayer;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.Clock;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSourceBitmapLoader;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.muxer.Muxer;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultAssetLoaderFactory;
import androidx.media3.transformer.DefaultDecoderFactory;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.GeneralSecurityException;

/**
 * Some files have no index, so the player cannot jump inside them. Mostly {@link SeekIndex} can make one in moments. If not, this rewrites such a file once into
 * the cache (no re-encoding) as an mp4 that can. Only the newest copy is kept. That of a Novex-only video is encrypted, too.
 */
@OptIn(markerClass = UnstableApi.class)
final class SeekFixer {
    interface Listener {
        void progress(int percent);
        /** The same file can do it now, when it is opened anew. */
        void indexed(String key);
        void noRoom(String key);
        void done(String key, File copy);
        void failed(String key);
    }

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private final ProgressHolder holder = new ProgressHolder();
    private Transformer transformer;
    private String key;
    private Sealed sealed; // of a Novex-only video
    private volatile Object job; // the index is being made, or the copy encrypted
    private static int running; // in all players together
    static Muxer.Factory muxer; // for tests: the phone's own one is only pretended there

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (transformer == null) return;
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) listener.progress(holder.progress);
            handler.postDelayed(this, 300);
        }
    };

    SeekFixer(Context context, Handler handler, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
        if (running > 0) return;
        File[] left = context.getCacheDir().listFiles((dir, name) -> name.startsWith(TEMP)); // the app was closed in the middle of it
        if (left != null) for (File f : left) f.delete();
    }

    boolean busy() { return transformer != null || job != null; }

    File copyFor(String k) { return copyFor(context, k); }

    static File copyFor(Context c, String k) { return new File(c.getCacheDir(), "seek_" + Integer.toHexString(k.hashCode()) + ".mp4"); }

    private static final String TEMP = "seek_tmp";

    private File temp() { return new File(context.getCacheDir(), TEMP + ".mp4"); }

    boolean ready(String k) { return copyFor(k).length() > 0; }

    /** In bytes, 0 when Android does not say. */
    static long size(Context c, Uri uri) {
        try (AssetFileDescriptor f = c.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            return f == null ? 0 : Math.max(0, f.getLength());
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /** The copy is as big as the file, and there are two of them while one is encrypted. Never fill the phone up with it. */
    private boolean hasRoom(Uri uri, boolean sealed) {
        long size = size(context, uri) * (sealed ? 2 : 1), old = 0;
        File[] files = context.getCacheDir().listFiles((dir, name) -> name.startsWith("seek_"));
        if (files != null) for (File f : files) old += f.length(); // deleted before the new one is made
        return context.getCacheDir().getUsableSpace() + old > size + size / 10 + (200L << 20);
    }

    /** "sealed" is null for an ordinary video. */
    void start(String k, Uri uri, Sealed sealed) {
        cancel();
        Object mine = job = new Object();
        running++;
        int[] shown = {0};
        long began = SystemClock.elapsedRealtime();
        new Thread(() -> {
            boolean good = SeekIndex.make(context, uri, sealed, percent -> {
                if (percent > shown[0] && SystemClock.elapsedRealtime() - began > 400) { // mostly it is over before anybody could read it
                    shown[0] = percent;
                    handler.post(() -> { if (job == mine) listener.progress(percent); });
                }
                return job == mine;
            });
            handler.post(() -> {
                if (job != mine) return; // cancelled
                job = null;
                running--;
                if (good) listener.indexed(k);
                else if (hasRoom(uri, sealed != null)) copy(k, uri, sealed);
                else listener.noRoom(k);
            });
        }).start();
    }

    private void copy(String k, Uri uri, Sealed sealed) {
        File[] old = context.getCacheDir().listFiles((dir, name) -> name.startsWith("seek_"));
        if (old != null) for (File f : old) f.delete();
        key = k;
        this.sealed = sealed;
        running++;
        Transformer.Builder b = new Transformer.Builder(context);
        if (sealed != null) b.setAssetLoaderFactory(new DefaultAssetLoaderFactory(context, new DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT,
                new DefaultMediaSourceFactory(SealedSource.factory(new DefaultDataSource.Factory(context)), new DefaultExtractorsFactory()), new DataSourceBitmapLoader(context)));
        if (muxer != null) b.setMuxerFactory(muxer);
        transformer = b.addListener(new Transformer.Listener() {
            @Override public void onCompleted(Composition c, ExportResult r) { end(true); }
            @Override public void onError(Composition c, ExportResult r, ExportException e) { end(false); }
        }).build();
        transformer.start(MediaItem.fromUri(uri), temp().getAbsolutePath());
        listener.progress(0);
        handler.post(tick);
    }

    private void end(boolean ok) {
        transformer = null;
        handler.removeCallbacks(tick);
        if (ok && sealed != null) close();
        else over(ok && temp().renameTo(copyFor(key)));
    }

    private void over(boolean ok) {
        running--;
        if (ok) {
            listener.done(key, copyFor(key));
        } else {
            temp().delete();
            listener.failed(key);
        }
    }

    /** The open copy was only in the app's own storage, where no other app can look, and goes away again. */
    private void close() {
        Object mine = job = new Object();
        Sealed s = sealed;
        String own = TEMP + System.nanoTime(); // the next video may begin meanwhile
        File plain = new File(context.getCacheDir(), own + ".mp4"), shut = new File(context.getCacheDir(), own + ".novex"), copy = copyFor(key);
        boolean there = temp().renameTo(plain);
        new Thread(() -> {
            boolean good = there;
            try (FileInputStream in = new FileInputStream(plain); OutputStream out = new BufferedOutputStream(new FileOutputStream(shut), 1 << 18)) {
                s.again(plain.length()).write(in, out, n -> job == mine);
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                good = false;
            }
            plain.delete();
            if (!good) shut.delete();
            boolean ok = good;
            handler.post(() -> {
                if (job != mine) { // cancelled
                    shut.delete();
                    return;
                }
                job = null;
                over(ok && shut.renameTo(copy) && s.unlock(copy));
            });
        }).start();
    }

    void cancel() {
        handler.removeCallbacks(tick);
        if (busy()) running--;
        job = null;
        if (transformer == null) return;
        transformer.cancel();
        transformer = null;
        temp().delete();
    }
}
