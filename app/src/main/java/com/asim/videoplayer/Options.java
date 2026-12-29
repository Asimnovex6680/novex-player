package com.asim.videoplayer;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;
import java.util.function.Consumer;

/** Lines of options with icons, values and switches, in sections. The menus ({@link Panel}) and the settings are made of them. */
final class Options {
    private final LinearLayout into;
    private final boolean cards; // every section on a card of its own
    private final Runnable leave; // before a line does something that needs the menu out of the way
    private LinearLayout lines;

    Options(LinearLayout into, boolean cards, Runnable leave) {
        this.into = into;
        this.cards = cards;
        this.leave = leave;
        lines = into;
    }

    private int dp(float v) { return Math.round(v * into.getResources().getDisplayMetrics().density); }

    /** Everything after it belongs to it. Null: a card without a heading. */
    void section(String heading) {
        if (heading != null) {
            TextView t = new TextView(into.getContext());
            t.setText(heading);
            t.setTextColor(into.getContext().getColor(R.color.accent_text));
            t.setTextSize(13);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            t.setPadding(dp(cards ? 28 : 20), dp(16), dp(20), dp(6));
            t.setAccessibilityHeading(true);
            into.addView(t);
        }
        if (!cards) return;
        lines = new LinearLayout(into.getContext());
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setBackgroundResource(R.drawable.card_bg);
        lines.setClipToOutline(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(12), heading == null ? dp(12) : 0, dp(12), 0);
        into.addView(lines, p);
    }

    /** Anything else, like a preview. */
    void add(View v, int heightDp) { lines.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))); }

    private View line(int icon, String title, String summary, String value) {
        Context c = into.getContext();
        View v = LayoutInflater.from(c).inflate(R.layout.item_option, lines, false);
        ImageView i = v.findViewById(R.id.optIcon);
        if (icon == 0) i.setVisibility(View.GONE);
        else i.setImageResource(icon);
        ((TextView) v.findViewById(R.id.optTitle)).setText(title);
        text(v.findViewById(R.id.optSummary), summary);
        text(v.findViewById(R.id.optValue), value);
        lines.addView(v);
        return v;
    }

    private static void text(TextView t, String s) {
        t.setText(s);
        t.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    void row(int icon, String title, String summary, String value, Runnable act) {
        line(icon, title, summary, value).setOnClickListener(v -> {
            leave.run();
            act.run();
        });
    }

    void row(int icon, String title, String value, Runnable act) { row(icon, title, null, value, act); }

    /** Stays open: the switch shows what happened. */
    void toggle(int icon, String title, String summary, boolean on, Consumer<Boolean> set) {
        View v = line(icon, title, summary, null);
        SwitchCompat s = new SwitchCompat(into.getContext());
        s.setChecked(on);
        s.setClickable(false); // the whole line is the button
        s.setFocusable(false);
        ((FrameLayout) v.findViewById(R.id.optWidget)).addView(s);
        v.setOnClickListener(x -> {
            s.toggle();
            set.accept(s.isChecked());
        });
    }

    void radio(String title, boolean on, Runnable act) {
        View v = line(0, title, null, null);
        RadioButton b = new RadioButton(into.getContext());
        b.setChecked(on);
        b.setClickable(false);
        b.setFocusable(false);
        ((FrameLayout) v.findViewById(R.id.optWidget)).addView(b);
        v.setOnClickListener(x -> {
            leave.run();
            act.run();
        });
    }
}
