package com.asim.videoplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ApplicationProvider;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

/** Light, dark, and like the phone. */
@RunWith(RobolectricTestRunner.class)
@Config(qualifiers = "w400dp-h800dp-port-notnight")
public class ThemeTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @After public void asBefore() { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM); }

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    private static View line(View in, String title) {
        if (in instanceof TextView && title.contentEquals(((TextView) in).getText())) return (View) in.getParent().getParent();
        if (in instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) in).getChildCount(); i++) {
            View v = line(((ViewGroup) in).getChildAt(i), title);
            if (v != null) return v;
        }
        return null;
    }

    private static String value(Activity a) { return ((TextView) line(a.findViewById(R.id.rows), "Theme").findViewById(R.id.optValue)).getText().toString(); }

    private static void choose(Activity a, int which) {
        line(a.findViewById(R.id.rows), "Theme").performClick();
        android.widget.ListView l = ((AlertDialog) ShadowDialog.getLatestDialog()).getListView();
        assertEquals(3, l.getCount());
        shadowOf(l).performItemClick(which);
        idle();
    }

    private static boolean light(Context c) { return ColorUtils.calculateLuminance(c.getColor(R.color.bg)) > 0.5; }

    private static int textColour(Activity a) { return ((TextView) a.findViewById(R.id.title)).getCurrentTextColor(); }

    @Test public void followsThePhoneByItself() {
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, shadowOf(context.getSystemService(UiModeManager.class)).getApplicationNightMode());
        for (Class<? extends Activity> k : java.util.Arrays.asList(MainActivity.class, SettingsActivity.class, PrivateActivity.class)) {
            RuntimeEnvironment.setQualifiers("notnight");
            try (ActivityController<? extends Activity> c = Robolectric.buildActivity(k)) {
                c.setup();
                assertTrue(k + "", light(c.get()));
                assertTrue(ColorUtils.calculateLuminance(textColour(c.get())) < 0.1);
            }
            RuntimeEnvironment.setQualifiers("night");
            try (ActivityController<? extends Activity> c = Robolectric.buildActivity(k)) {
                c.setup();
                assertTrue(k + "", !light(c.get()));
                assertEquals(Color.WHITE, textColour(c.get()));
            }
        }
    }

    @Test public void theChoiceIsHandedToAndroid() {
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity a = c.setup().get();
            org.robolectric.shadows.ShadowUIModeManager m = shadowOf(context.getSystemService(UiModeManager.class));
            assertEquals("System default", value(a));
            choose(a, 2);
            assertEquals("Dark", value(a));
            assertEquals(UiModeManager.MODE_NIGHT_YES, m.getApplicationNightMode());
            choose(a, 1);
            assertEquals("Light", value(a));
            assertEquals(UiModeManager.MODE_NIGHT_NO, m.getApplicationNightMode());
            line(a.findViewById(R.id.rows), "Reset all settings").performClick();
            ((AlertDialog) ShadowDialog.getLatestDialog()).getButton(-1).performClick();
            idle();
            assertEquals("System default", value(a));
            assertEquals(UiModeManager.MODE_NIGHT_AUTO, m.getApplicationNightMode());
        }
    }

    /** Before Android 12 AppCompat does it. */
    @Config(sdk = 30) @Test public void theChoiceOnOlderPhones() {
        new Store(context).set("theme", App.DARK);
        App.applyTheme(context);
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            assertTrue(!light(c.setup().get()));
        }
        new Store(context).set("theme", App.LIGHT);
        App.applyTheme(context);
        RuntimeEnvironment.setQualifiers("night");
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            assertTrue(light(c.setup().get()));
        }
    }

    @Test public void thePlayerIsAlwaysDark() {
        try (ActivityController<PlayerActivity> c = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.parse("file:///nothing.mp4")))) {
            PlayerActivity a = c.setup().get();
            assertTrue(!light(a));
            assertEquals(Color.WHITE, new Panel(a, "x", true).getContext().getColor(R.color.text));
            Configuration turned = new Configuration(context.getResources().getConfiguration());
            turned.orientation = Configuration.ORIENTATION_LANDSCAPE;
            turned.screenWidthDp = 800;
            turned.screenHeightDp = 400;
            c.configurationChange(turned);
            assertEquals("not made again", a, c.get());
            assertTrue("still after turning", !light(a));
            assertEquals(800, a.getResources().getConfiguration().screenWidthDp);
        }
    }

    @Test public void everythingCanBeRead() {
        for (String q : new String[] {"notnight", "night"}) {
            RuntimeEnvironment.setQualifiers(q);
            for (int back : new int[] {R.color.bg, R.color.card, R.color.key, R.color.panel, R.color.field})
                for (int text : new int[] {R.color.text, R.color.dim, R.color.icon, R.color.accent_text}) {
                    double c = ColorUtils.calculateContrast(context.getColor(text), context.getColor(back));
                    assertTrue(q + " " + context.getResources().getResourceEntryName(text) + " on " + context.getResources().getResourceEntryName(back) + " " + c, c >= 4.5);
                }
        }
    }
}
