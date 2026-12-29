package com.asim.videoplayer;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.util.TypedValue;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.SubtitleView;

/** How subtitles look: chosen in the player or in the settings, drawn the same in both. */
@OptIn(markerClass = UnstableApi.class)
final class SubtitleLook {
    static final String[] SIZES = {"Small", "Normal", "Large", "Extra large"};
    static final String[] COLORS = {"White", "Yellow", "White on black", "Green", "Cyan", "Yellow on black"};
    static final int NORMAL_PLACE = 8; // percent from below
    private static final float[] TIMES = {0.75f, 1f, 1.35f, 1.8f};
    private static final int[] RGB = {0xffffffff, 0xffffeb3b, 0xffffffff, 0xff8df58d, 0xff7de8ff, 0xffffeb3b};

    private SubtitleLook() {}

    static int place(SharedPreferences p) { return p.getInt("subPlace", NORMAL_PLACE); }

    static String placeName(int at) { return at == NORMAL_PLACE ? "Normal" : at + "% up"; }

    static void apply(SubtitleView v, SharedPreferences p, boolean preview) {
        v.setApplyEmbeddedFontSizes(false); // or the chosen size does nothing in ass files
        float size = TIMES[p.getInt("subSize", 1)];
        if (preview) v.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 17 * size); // a part of so small a view could not be read
        else v.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size);
        v.setBottomPaddingFraction(place(p) / 100f);
        int color = p.getInt("subColor", 0);
        boolean box = color == 2 || color == 5;
        v.setStyle(new CaptionStyleCompat(RGB[color], box ? 0xb3000000 : 0x00000000, 0x00000000,
                box ? CaptionStyleCompat.EDGE_TYPE_NONE : CaptionStyleCompat.EDGE_TYPE_OUTLINE, 0xff000000,
                p.getBoolean("subBold", false) ? Typeface.DEFAULT_BOLD : null));
    }
}
