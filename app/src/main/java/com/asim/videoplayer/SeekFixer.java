package com.asim.videoplayer;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.Handler;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import java.io.File;
import java.io.IOException;

/**
 * Some files have no index, so the player cannot jump inside them. This rewrites such a file once into
 * the cache (no re-encoding) as an mp4 that can. Only the newest copy is kept.
 */
@OptIn(markerClass = UnstableApi.class)
final class SeekFixer {
    interface Listener {
        void progress(int percent);
        void done(String key, File copy);
        void failed(String key);
    }

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private final ProgressHolder holder = new ProgressHolder();
    private Transformer transformer;
    private String key;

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
    }

    boolean busy() { return transformer != null; }

    File copyFor(String k) { return copyFor(context, k); }

    static File copyFor(Context c, String k) { return new File(c.getCacheDir(), "seek_" + Integer.toHexString(k.hashCode()) + ".mp4"); }

    private File temp() { return new File(context.getCacheDir(), "seek_tmp.mp4"); }

    boolean ready(String k) { return copyFor(k).length() > 0; }

    /** In bytes, 0 when Android does not say. */
    static long size(Context c, Uri uri) {
        try (AssetFileDescriptor f = c.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            return f == null ? 0 : Math.max(0, f.getLength());
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    /** The copy is as big as the file. Never fill the phone up with it. */
    boolean hasRoom(Uri uri) {
        long size = size(context, uri), old = 0;
        File[] files = context.getCacheDir().listFiles((dir, name) -> name.startsWith("seek_"));
        if (files != null) for (File f : files) old += f.length(); // deleted before the new one is made
        return context.getCacheDir().getUsableSpace() + old > size + size / 10 + (200L << 20);
    }

    void start(String k, Uri uri) {
        cancel();
        File[] old = context.getCacheDir().listFiles((dir, name) -> name.startsWith("seek_"));
        if (old != null) for (File f : old) f.delete();
        key = k;
        transformer = new Transformer.Builder(context).addListener(new Transformer.Listener() {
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
        File copy = copyFor(key);
        if (ok && temp().renameTo(copy)) {
            listener.done(key, copy);
        } else {
            temp().delete();
            listener.failed(key);
        }
    }

    void cancel() {
        handler.removeCallbacks(tick);
        if (transformer == null) return;
        transformer.cancel();
        transformer = null;
        temp().delete();
    }
}
