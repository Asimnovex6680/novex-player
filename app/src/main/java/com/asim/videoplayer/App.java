package com.asim.videoplayer;

import android.app.Application;
import android.app.UiModeManager;
import android.content.Context;
import android.os.Build;
import androidx.appcompat.app.AppCompatDelegate;

public class App extends Application {
    static final int LIKE_SYSTEM = 0, LIGHT = 1, DARK = 2;
    static final String[] THEMES = {"System default", "Light", "Dark"}; // same order

    @Override public void onCreate() {
        super.onCreate();
        applyTheme(this);
    }

    /** Open screens change at once. Not the player: that one is always dark. */
    static void applyTheme(Context c) {
        int theme = new Store(c).theme();
        if (Build.VERSION.SDK_INT >= 31) { // Android remembers it itself, so even the very first picture of the app has the right colour
            c.getSystemService(UiModeManager.class).setApplicationNightMode(theme == LIGHT ? UiModeManager.MODE_NIGHT_NO
                    : theme == DARK ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_AUTO); // AUTO: like the phone
        } else {
            AppCompatDelegate.setDefaultNightMode(theme == LIGHT ? AppCompatDelegate.MODE_NIGHT_NO
                    : theme == DARK ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }
}
