package com.asim.videoplayer;

import android.app.Activity;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/** A menu that slides in: on the right when the screen lies on its side, else from below. */
final class Panel extends AppCompatDialog {
    private final Activity activity;
    private final boolean fullScreen; // over the player, which hides the system bars
    private final View root;
    final Options rows;

    Panel(Activity a, String title, boolean fullScreen) {
        super(a, R.style.PanelTheme);
        activity = a;
        this.fullScreen = fullScreen;
        setContentView(R.layout.panel);
        root = findViewById(R.id.panel);
        ((TextView) findViewById(R.id.panelTitle)).setText(title);
        findViewById(R.id.panelClose).setOnClickListener(v -> dismiss());
        rows = new Options(findViewById(R.id.panelRows), false, this::dismiss);
        setCanceledOnTouchOutside(true);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        WindowCompat.setDecorFitsSystemWindows(w, false);
        if (fullScreen) {
            WindowInsetsControllerCompat c = WindowCompat.getInsetsController(w, w.getDecorView());
            c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsetsCompat.Type.systemBars());
        }
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            int top = lying() ? i.top : 0, right = i.right, bottom = i.bottom;
            if (v.getPaddingTop() != top || v.getPaddingRight() != right || v.getPaddingBottom() != bottom) {
                v.setPadding(0, top, right, bottom);
                place();
            }
            return WindowInsetsCompat.CONSUMED;
        });
        place();
    }

    private boolean lying() {
        DisplayMetrics m = activity.getResources().getDisplayMetrics();
        return m.widthPixels > m.heightPixels;
    }

    /** Call again when the screen was turned. */
    void place() {
        DisplayMetrics m = activity.getResources().getDisplayMetrics();
        boolean side = lying();
        int width = side ? (int) Math.min(400 * m.density + root.getPaddingRight(), m.widthPixels * 0.85f) : m.widthPixels;
        int height = ViewGroup.LayoutParams.MATCH_PARENT;
        if (!side) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            height = Math.min(root.getMeasuredHeight(), (int) (m.heightPixels * 0.72f));
        }
        root.setBackgroundResource(side ? R.drawable.panel_side : R.drawable.panel_bottom);
        ViewGroup.LayoutParams p = root.getLayoutParams();
        p.height = ViewGroup.LayoutParams.MATCH_PARENT;
        root.setLayoutParams(p);
        Window w = getWindow();
        w.setGravity(side ? Gravity.RIGHT : Gravity.BOTTOM);
        w.setWindowAnimations(side ? R.style.SlideSide : R.style.SlideBottom);
        w.setLayout(width, height);
    }
}
