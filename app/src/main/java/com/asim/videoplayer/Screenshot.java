package com.asim.videoplayer;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.PixelCopy;
import android.view.Surface;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import java.io.IOException;
import java.io.OutputStream;
import java.util.function.Consumer;

/** Saves the picture of the video, without buttons and subtitles, in Pictures/Novex Player. */
@RequiresApi(29) // before that, saving a picture needs one more permission
@OptIn(markerClass = UnstableApi.class)
final class Screenshot {
    private static final String FAILED = "The screenshot could not be taken";

    private Screenshot() {}

    static void take(Activity a, Picture picture, VideoSize size, String title, Consumer<String> say) {
        Handler main = new Handler(Looper.getMainLooper());
        ContentResolver cr = a.getApplicationContext().getContentResolver();
        try {
            int w = Math.max(1, Math.round(size.width * size.pixelWidthHeightRatio));
            Bitmap b = Bitmap.createBitmap(w, size.height, Bitmap.Config.ARGB_8888);
            Surface from = picture.plain();
            boolean borrowed = picture.special();
            PixelCopy.request(from, b, result -> {
                if (borrowed) from.release();
                if (result != PixelCopy.SUCCESS) {
                    b.recycle();
                    say.accept(FAILED);
                    return;
                }
                try {
                    write(a, cr, picture.finished(b), title, say);
                } catch (OutOfMemoryError e) {
                    say.accept(FAILED);
                }
            }, main);
        } catch (RuntimeException | OutOfMemoryError e) { // no picture on the screen yet
            say.accept(FAILED);
        }
    }

    private static void write(Activity a, ContentResolver cr, Bitmap b, String title, Consumer<String> say) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            boolean ok = save(cr, b, title);
            b.recycle();
            main.post(() -> { if (!a.isDestroyed()) say.accept(ok ? "Screenshot saved to the gallery" : FAILED); });
        }).start();
    }

    private static boolean save(ContentResolver cr, Bitmap b, String title) {
        ContentValues c = new ContentValues();
        c.put(MediaStore.Images.Media.DISPLAY_NAME, Util.fileName(title) + " " + System.currentTimeMillis() + ".jpg");
        c.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        c.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Novex Player");
        c.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c);
            if (uri == null) return false;
            try (OutputStream out = cr.openOutputStream(uri)) {
                if (out == null || !b.compress(Bitmap.CompressFormat.JPEG, 95, out)) throw new IOException("not written");
            }
            c.clear();
            c.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, c, null, null);
            return true;
        } catch (IOException | RuntimeException e) {
            if (uri != null) cr.delete(uri, null, null);
            return false;
        }
    }
}
