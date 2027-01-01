package com.asim.videoplayer;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.media3.common.Player;
import androidx.media3.common.text.Cue;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.SubtitleView;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntConsumer;

/** All settings, a page for each kind. An open player hears about every change by itself, see PlayerActivity.changed(). */
@OptIn(markerClass = UnstableApi.class)
public class SettingsActivity extends AppCompatActivity {
    /** The source of this app: the GPL wants everyone who gets the app to be able to get it. */
    static final String SOURCE = "https://github.com/Asimnovex6680/novex-player";
    /** The same address as in the Play Console. Google Play wants it in the app too. */
    static final String POLICY = SOURCE + "/blob/main/PRIVACY.md";
    static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f, 4f};
    static final int[] SKIPS = {5, 10, 15, 20, 30, 60};
    static final String[] REPEATS = {"Off", "This video", "Whole list"}; // same order as Player.REPEAT_MODE_*
    private static final String[] LANGUAGES = {null, "en", "ur", "hi", "ar", "pa", "bn", "tr", "fa", "es", "fr", "de", "it", "pt", "ru", "zh", "ja", "ko"};

    private enum Page {
        MAIN("Settings"), PLAYBACK("Playback"), TOUCH("Controls and gestures"), SCREEN("Display"), SOUND("Audio"),
        SUBTITLES("Subtitles"), LIBRARY("Library"), PRIVACY("Privacy and storage"), ABOUT("About");

        final String title;
        Page(String title) { this.title = title; }
    }

    private Store store;
    private Page page = Page.MAIN;
    private int mainPlace; // how far the first page was scrolled
    private LinearLayout rows;
    private ScrollView scroll;
    private Options o;
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() { open(Page.MAIN); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_settings);
        store = new Store(this);
        rows = findViewById(R.id.rows);
        scroll = findViewById(R.id.scroll);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, in) -> {
            Insets i = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, 0);
            scroll.setPadding(0, 0, 0, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        findViewById(R.id.upBtn).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        getOnBackPressedDispatcher().addCallback(this, back);
        if (state != null) page = Page.valueOf(state.getString("page", "MAIN"));
        build();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page.name());
    }

    private void open(Page p) {
        if (page == Page.MAIN) mainPlace = scroll.getScrollY();
        page = p;
        build();
        int to = p == Page.MAIN ? mainPlace : 0;
        scroll.post(() -> scroll.scrollTo(0, to));
    }

    /** Draws the page with the values of now. */
    private void build() {
        back.setEnabled(page != Page.MAIN);
        ((TextView) findViewById(R.id.title)).setText(page.title);
        rows.removeAllViews();
        o = new Options(rows, true, () -> {});
        switch (page) {
            case PLAYBACK: playback(); break;
            case TOUCH: touch(); break;
            case SCREEN: screen(); break;
            case SOUND: sound(); break;
            case SUBTITLES: subtitles(); break;
            case LIBRARY: library(); break;
            case PRIVACY: privacy(); break;
            case ABOUT: about(); break;
            default: main();
        }
    }

    private void main() {
        o.section(null);
        o.row(R.drawable.op_theme, "Theme", "The player is always dark", App.THEMES[store.theme()], () -> pick("Theme", App.THEMES, store.theme(), i -> {
            store.set("theme", i);
            App.applyTheme(this);
        }));
        o.section(null);
        link(R.drawable.op_play, Page.PLAYBACK, "Resume, speed, decoder, background play");
        link(R.drawable.op_touch, Page.TOUCH, "Swipes, double tap, hold, seek length");
        link(R.drawable.op_aspect, Page.SCREEN, "Orientation, aspect ratio, times on screen");
        o.section(null);
        link(R.drawable.op_sound, Page.SOUND, "Night mode, channels, volume limit, language");
        link(R.drawable.op_subtitles, Page.SUBTITLES, "Size, color, position, language");
        o.section(null);
        link(R.drawable.op_library, Page.LIBRARY, "View, sorting, hidden folders");
        link(R.drawable.op_privacy, Page.PRIVACY, "Private folder, watch history, temporary files");
        o.section(null);
        link(R.drawable.op_info, Page.ABOUT, "Version and licenses");
        o.row(R.drawable.op_reset, "Reset all settings", "History, playlists and favorites are kept", null, () ->
                sure("Reset all settings?", "Every setting goes back to its default, the equalizer too. Your history, playlists, favorites and hidden folders are kept.", "Reset", () -> {
                    store.resetSettings();
                    App.applyTheme(this);
                    toast("Settings have been reset");
                }));
    }

    private void link(int icon, Page to, String what) { o.row(icon, to.title, what, null, () -> open(to)); }

    private void playback() {
        o.section("Opening a video");
        toggle(R.drawable.op_replay, "Resume playback", "Continue where you stopped watching", "resume", true);
        o.row(R.drawable.op_speed, "Default speed", Util.speed(store.speed()), () -> {
            String[] names = new String[SPEEDS.length];
            int now = -1;
            for (int i = 0; i < names.length; i++) {
                names[i] = Util.speed(SPEEDS[i]);
                if (SPEEDS[i] == store.speed()) now = i;
            }
            pick("Default speed", names, now, i -> store.prefs.edit().putFloat("speed", SPEEDS[i]).apply());
        });
        String[] decoders = {"Hardware (recommended)", "Software"};
        o.row(R.drawable.op_chip, "Video decoder", "Software is slower and uses more battery. The HW / SW button in the player changes it for one video",
                store.softwareDefault() ? "Software" : "Hardware",
                () -> pick("Video decoder", decoders, store.softwareDefault() ? 1 : 0, i -> store.set("softwareDefault", i == 1)));
        o.section("At the end of a video");
        toggle(R.drawable.op_next, "Autoplay next video", "Off: the player waits at the end of each video", "autoNext", true);
        int repeat = store.prefs.getInt("repeat", Player.REPEAT_MODE_OFF);
        o.row(R.drawable.op_repeat, "Repeat", REPEATS[repeat], () -> pick("Repeat", REPEATS, repeat, i -> store.set("repeat", i)));
        o.section("Leaving the player");
        toggle(R.drawable.op_headphones, "Background audio", "The sound goes on when the screen is off or another app is open", "background", false);
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            toggle(R.drawable.op_pip, "Picture-in-picture on Home", "The Home button shrinks the video to a small window. Not used while background audio is on", "homePip", false);
        }
    }

    private void touch() {
        o.section("Gestures");
        toggle(R.drawable.op_light, "Brightness swipe", "Up or down on the left half", "touch brightness", true);
        toggle(R.drawable.op_volume, "Volume swipe", "Up or down on the right half", "touch volume", true);
        toggle(R.drawable.op_swipe, "Seek swipe", "Left or right anywhere", "touch seek", true);
        toggle(R.drawable.op_touch, "Double tap to seek", "On the left or right side. In the middle it is always play / pause", "touch doubleTap", true);
        toggle(R.drawable.op_fast, "Hold for fast playback", "As long as the finger stays on the video", "touch hold", true);
        toggle(R.drawable.op_zoom, "Pinch to zoom", "Two fingers", "touch zoom", true);
        o.section("Fine tuning");
        numbers(R.drawable.op_timer, "Double-tap seek", "skip", store.skipSeconds(), SKIPS, SettingsActivity::seconds);
        numbers(R.drawable.op_swipe, "Seek swipe across the screen", "swipe", store.swipeSeconds(), new int[] {30, 60, 120, 300, 600}, SettingsActivity::seconds);
        float[] speeds = {1.5f, 2f, 2.5f, 3f, 4f};
        o.row(R.drawable.op_fast, "Speed while holding", Util.speed(store.holdSpeed()), () -> {
            String[] names = new String[speeds.length];
            int now = -1;
            for (int i = 0; i < names.length; i++) {
                names[i] = Util.speed(speeds[i]);
                if (speeds[i] == store.holdSpeed()) now = i;
            }
            pick("Speed while holding", names, now, i -> store.prefs.edit().putFloat("holdSpeed", speeds[i]).apply());
        });
        numbers(R.drawable.op_clock, "Hide the buttons after", "hideAfter", store.hideAfter(), new int[] {2000, 3500, 5000, 10_000},
                ms -> Util.speed(ms / 1000f).replace("x", " seconds"));
    }

    private void screen() {
        o.section("Picture");
        String[] ways = {"Match the video", "Landscape", "Portrait", "Follow the phone"}; // same order as in Store
        o.row(R.drawable.op_rotate, "Screen orientation", ways[store.orientation()], () -> pick("Screen orientation", ways, store.orientation(), i -> store.set("orientation", i)));
        int aspect = store.prefs.getInt("aspect", 0);
        o.row(R.drawable.op_aspect, "Default aspect ratio", PlayerActivity.ASPECTS[aspect], () -> pick("Default aspect ratio", PlayerActivity.ASPECTS, aspect, i -> store.set("aspect", i)));
        o.toggle(R.drawable.op_light, "Remember brightness", "Off: every video starts with the brightness of the phone", store.is("keepBrightness", true), on -> {
            store.set("keepBrightness", on);
            if (!on) store.prefs.edit().remove("brightness").apply();
        });
        if (store.prefs.getInt("light", 0) != 0 || store.prefs.getInt("contrast", 0) != 0 || store.prefs.getInt("colour", 0) != 0) {
            o.row(R.drawable.op_palette, "Reset picture colors", "Brightness, contrast and saturation were changed in the player", null, () -> {
                store.prefs.edit().remove("light").remove("contrast").remove("colour").apply();
                build();
            });
        }
        o.section("On the player");
        duration();
        toggle(R.drawable.op_hourglass, "Remaining time", "Show what is left instead of the length. Tapping the time changes it too", "remaining", false);
        toggle(R.drawable.op_clock, "Clock", "Show the time of day at the top", "clock", false);
    }

    /** The same switch on two pages: it counts for the player and the library. */
    private void duration() {
        o.toggle(R.drawable.op_timer, "Duration", "Off: no lengths in the library, no times and no seek bar in the player", !store.hideTimes(), on -> store.setHideTimes(!on));
    }

    private void sound() {
        o.section("Sound");
        toggle(R.drawable.op_night, "Night mode", "Quiet voices louder, loud bangs softer", "night", false);
        int ears = store.prefs.getInt("ears", SoundShaper.STEREO);
        o.row(R.drawable.op_ears, "Channels", null, PlayerActivity.EARS[ears], () -> pick("Channels", PlayerActivity.EARS, ears, i -> store.set("ears", i)));
        toggle(R.drawable.op_silence, "Skip silence", "Silent parts of a video are left out", "skipSilence", false);
        numbers(R.drawable.op_volume, "Volume limit", "maxVolume", store.maxVolume(), new int[] {100, 125, 150, 175, 200}, v -> v == 100 ? "100% (no boost)" : v + "%");
        o.section("Behavior");
        toggle(R.drawable.op_unplug, "Pause when headphones disconnect", "Wired and Bluetooth", "noisy", true);
        language("Preferred audio language", "audioLang", "Default of the video");
        o.section("Equalizer");
        toggle(R.drawable.op_equalizer, "Equalizer", "Its bands and presets are in the menu of the player, while a video plays", "eq", false);
    }

    private void subtitles() {
        o.section("Preview");
        SubtitleView preview = new SubtitleView(this);
        preview.setBackgroundResource(R.drawable.preview_bg);
        SubtitleLook.apply(preview, store.prefs, true);
        preview.setCues(Collections.singletonList(new Cue.Builder().setText("This is how subtitles look").build()));
        o.add(preview, 150);
        o.section("Appearance");
        choice(R.drawable.op_size, "Text size", SubtitleLook.SIZES, "subSize", 1);
        choice(R.drawable.op_palette, "Color", SubtitleLook.COLORS, "subColor", 0);
        o.toggle(R.drawable.op_bold, "Bold text", null, store.is("subBold", false), on -> {
            store.set("subBold", on);
            SubtitleLook.apply(preview, store.prefs, true);
        });
        numbers(R.drawable.op_place, "Position", "subPlace", SubtitleLook.place(store.prefs), new int[] {0, SubtitleLook.NORMAL_PLACE, 16, 24, 40, 60, 80}, SubtitleLook::placeName);
        o.section("Selection");
        language("Preferred subtitle language", "textLang", "None");
    }

    private void library() {
        o.section("View");
        toggle(R.drawable.op_folder, "Group by folder", "Off: all videos in one list", "folders", true);
        toggle(R.drawable.op_grid, "Grid view", "Large pictures side by side", "grid", false);
        choice(R.drawable.op_sort, "Sort by", Library.SORTS, "sort", 0);
        duration();
        toggle(R.drawable.op_history, "Continue watching", "All half-watched videos in a folder at the top", "unfinished", true);
        toggle(R.drawable.op_lock, "Keep Novex videos", "A copy of Novex-only videos opened from other apps, in Download/Novex Player", "keepNovex", true);
        o.section("Folders");
        Map<Long, String> hidden = store.hiddenFolders();
        o.row(R.drawable.op_hidden, "Hidden folders", hidden.isEmpty() ? "To hide a folder, touch and hold it in the library" : "Tap to show a folder again",
                hidden.isEmpty() ? "None" : String.valueOf(hidden.size()), () -> {
            if (hidden.isEmpty()) return;
            List<Long> ids = new ArrayList<>(hidden.keySet());
            new AlertDialog.Builder(this).setTitle("Show which folder again?").setItems(hidden.values().toArray(new String[0]), (d, i) -> {
                store.hideFolder(ids.get(i), null);
                build();
            }).setNegativeButton("Cancel", null).show();
        });
    }

    private void privacy() {
        if (Build.VERSION.SDK_INT >= 30) {
            o.section("Private folder");
            o.row(R.drawable.op_lock, "Private folder", "Videos behind a PIN, not seen by the gallery and other apps", null, () -> startActivity(new Intent(this, PrivateActivity.class)));
        }
        o.section("Watch history");
        toggle(R.drawable.op_history, "Save watch history", "Off: videos are not remembered and always start from the beginning", "history", true);
        o.row(R.drawable.op_clear, "Clear watch history", "Also what was set for single videos: delays, rotation, decoder", null, () ->
                sure("Clear watch history?", "The remembered position of every video is deleted, and its own delays, rotation and decoder. Favorites, bookmarks and playlists are kept.", "Clear", () -> {
                    store.clearHistory();
                    toast("Watch history cleared");
                }));
        o.section("Storage");
        String links = store.prefs.getString("stream", "");
        int count = links.isEmpty() ? 0 : links.split("\n").length;
        o.row(R.drawable.op_link, "Clear network links", "Links that were opened before", String.valueOf(count), () -> {
            store.prefs.edit().remove("stream").apply();
            build();
        });
        File[] copies = getCacheDir().listFiles((dir, name) -> name.startsWith("seek_") && !name.startsWith("seek_tmp"));
        long bytes = 0;
        if (copies != null) for (File f : copies) bytes += f.length();
        o.row(R.drawable.op_delete, "Clear temporary files", "Copies made for videos that cannot seek by themselves", Util.size(bytes), () -> {
            if (copies != null) for (File f : copies) f.delete();
            build();
        });
    }

    private void about() {
        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            // we are installed, or nobody could read this
        }
        o.section(null);
        o.row(R.drawable.op_play, "Novex Player", "Offline video player without ads or tracking", version, () -> {});
        o.row(R.drawable.op_privacy, "Privacy policy", "Your videos stay on your phone", null, () -> browse(POLICY));
        o.row(R.drawable.op_link, "Source code", "Free software, GNU General Public License 3.0", null, () -> browse(SOURCE));
        o.row(R.drawable.op_gavel, "Open source licenses", null, null, () -> new AlertDialog.Builder(this).setTitle("Open source licenses")
                .setMessage("AndroidX and Media3 (ExoPlayer)\nThe Android Open Source Project\nApache License 2.0\n\n"
                        + "Material icons\nGoogle\nApache License 2.0\n\n"
                        + "FFmpeg audio decoders (Jellyfin build for Media3)\nGNU General Public License 3.0").setPositiveButton("OK", null).show());
    }

    private void browse(String address) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, address, Toast.LENGTH_LONG).show(); // no browser on this phone
        }
    }

    // ---------------------------------------------------------------- kinds of lines

    private void toggle(int icon, String title, String summary, String key, boolean normal) {
        o.toggle(icon, title, summary, store.is(key, normal), on -> store.set(key, on));
    }

    private void choice(int icon, String title, String[] names, String key, int normal) {
        int now = store.prefs.getInt(key, normal);
        o.row(icon, title, names[now], () -> pick(title, names, now, i -> store.set(key, i)));
    }

    private void numbers(int icon, String title, String key, int now, int[] values, Function<Integer, String> name) {
        o.row(icon, title, name.apply(now), () -> {
            String[] names = new String[values.length];
            int at = -1;
            for (int i = 0; i < values.length; i++) {
                names[i] = name.apply(values[i]);
                if (values[i] == now) at = i;
            }
            pick(title, names, at, i -> store.set(key, values[i]));
        });
    }

    private static String seconds(int s) { return s < 60 ? s + " seconds" : s == 60 ? "1 minute" : s / 60 + " minutes"; }

    /** Also set by choosing a track in the player, so it can be one that is not in our list. */
    private void language(String title, String key, String none) {
        String now = store.prefs.getString(key, null);
        List<String> codes = new ArrayList<>(java.util.Arrays.asList(LANGUAGES));
        if (!codes.contains(now)) codes.add(now);
        String[] names = new String[codes.size()];
        for (int i = 0; i < names.length; i++) names[i] = codes.get(i) == null ? none : Locale.forLanguageTag(codes.get(i)).getDisplayName(Locale.ENGLISH);
        int at = codes.indexOf(now);
        o.row(R.drawable.op_language, title, names[at], () -> pick(title, names, at, i -> store.prefs.edit().putString(key, codes.get(i)).apply()));
    }

    private void pick(String title, String[] names, int now, IntConsumer chosen) {
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(names, now, (d, i) -> {
            d.dismiss();
            chosen.accept(i);
            build();
        }).setNegativeButton("Cancel", null).show();
    }

    private void sure(String title, String what, String yes, Runnable act) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(what).setPositiveButton(yes, (d, w) -> {
            act.run();
            build();
        }).setNegativeButton("Cancel", null).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
