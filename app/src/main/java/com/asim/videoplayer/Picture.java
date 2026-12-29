package com.asim.videoplayer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

/**
 * A turned, mirrored or recoloured video. The normal surface can do none of that, so another one takes its place, and
 * only then: it needs a little more battery, and the renderer must bring every picture at its time.
 */
@OptIn(markerClass = UnstableApi.class)
final class Picture {
    private final PlayerView player;
    private final ExoPlayer exo;
    private final SteadyVideo video;
    private TextureView texture;

    int turn; // quarters to the right
    boolean mirror;
    int light, contrast, colour; // -100..100, 0 is the video itself

    Picture(PlayerView player, ExoPlayer exo, SteadyVideo video) {
        this.player = player;
        this.exo = exo;
        this.video = video;
    }

    private boolean needed() { return turn != 0 || mirror || light != 0 || contrast != 0 || colour != 0; }

    boolean special() { return texture != null; }

    boolean onItsSide() { return turn % 2 != 0; }

    /** The surface may need a moment to be there. */
    boolean ready() { return texture == null || texture.isAvailable(); }

    /**
     * Shows the values. Back to the normal surface only when asked: not in the middle of moving a bar over the zero.
     * True when the surface is another one now.
     */
    boolean apply(boolean mayGoBack) {
        boolean before = special();
        if (needed() && texture == null) {
            texture = new TextureView(player.getContext());
            texture.addOnLayoutChangeListener((v, l, t, r, b, l0, t0, r0, b0) -> turnIt());
            ViewGroup frame = player.findViewById(androidx.media3.ui.R.id.exo_content_frame);
            frame.addView(texture, 1, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)); // right above the normal one
            exo.setVideoTextureView(texture);
            video.showsAtOnce = true;
            normal().setVisibility(View.GONE);
        } else if (!needed() && texture != null && mayGoBack) {
            normal().setVisibility(View.VISIBLE);
            exo.setVideoSurfaceView((SurfaceView) normal());
            ((ViewGroup) texture.getParent()).removeView(texture);
            texture = null;
            video.showsAtOnce = false;
        }
        if (texture != null) {
            texture.setLayerPaint(paint());
            turnIt();
        }
        return before != special();
    }

    private View normal() { return player.getVideoSurfaceView(); }

    private Paint paint() {
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        if (light != 0 || contrast != 0 || colour != 0) p.setColorFilter(new ColorMatrixColorFilter(matrix(light, contrast, colour)));
        return p;
    }

    /** The video is stretched to the view. Turned around the middle and stretched again, it fills the view the other way. */
    private void turnIt() {
        if (texture != null) texture.setTransform(matrix(texture.getWidth(), texture.getHeight(), texture.getWidth(), texture.getHeight()));
    }

    /** Moves a picture of w x h into an area of outW x outH, turned and mirrored. */
    private Matrix matrix(float w, float h, float outW, float outH) {
        Matrix m = new Matrix();
        if (w <= 0 || h <= 0) return m;
        m.postTranslate(-w / 2, -h / 2);
        m.postRotate(90 * turn);
        boolean side = onItsSide();
        m.postScale((mirror ? -1 : 1) * outW / (side ? h : w), outH / (side ? w : h));
        m.postTranslate(outW / 2, outH / 2);
        return m;
    }

    static ColorMatrix matrix(int light, int contrast, int colour) {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(1 + colour / 100f);
        float c = contrast < 0 ? 1 + contrast / 150f : 1 + contrast / 100f; // never all grey
        float add = 127.5f * (1 - c) + light * 1.1f;
        m.postConcat(new ColorMatrix(new float[] {c, 0, 0, 0, add, 0, c, 0, 0, add, 0, 0, c, 0, add, 0, 0, 0, 1, 0}));
        return m;
    }

    /** What the video itself looks like is read from here. The view would give its picture with the colours in it. */
    Surface plain() { return special() ? new Surface(texture.getSurfaceTexture()) : ((SurfaceView) normal()).getHolder().getSurface(); }

    /** The picture of the video as it is seen. */
    Bitmap finished(Bitmap plain) {
        if (!needed()) return plain;
        int w = plain.getWidth(), h = plain.getHeight();
        int outW = onItsSide() ? h : w, outH = onItsSide() ? w : h;
        Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(plain, matrix(w, h, outW, outH), paint());
        plain.recycle();
        return out;
    }
}
