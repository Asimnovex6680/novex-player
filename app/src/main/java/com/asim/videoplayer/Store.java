package com.asim.videoplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Settings, and how far each video was watched. */
final class Store {
    private static final int MAX_RESUME = 400, MAX_SUBTITLES = 200;
    static final int MATCH_VIDEO = 0, LANDSCAPE = 1, PORTRAIT = 2, LIKE_PHONE = 3;
    final SharedPreferences prefs;
    private final SharedPreferences resume, delays, subtitles, bookmarks, favourites, playlists;

    Store(Context c) {
        prefs = c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
        resume = c.getApplicationContext().getSharedPreferences("resume", Context.MODE_PRIVATE);
        delays = c.getApplicationContext().getSharedPreferences("subtitle_delay", Context.MODE_PRIVATE);
        subtitles = c.getApplicationContext().getSharedPreferences("subtitle_files", Context.MODE_PRIVATE);
        bookmarks = c.getApplicationContext().getSharedPreferences("bookmarks", Context.MODE_PRIVATE);
        favourites = c.getApplicationContext().getSharedPreferences("favourites", Context.MODE_PRIVATE);
        playlists = c.getApplicationContext().getSharedPreferences("playlists", Context.MODE_PRIVATE);
    }

    /** Saved as "position|duration|time of saving". */
    void savePosition(String key, long pos, long dur) {
        if (dur <= 0 || !history()) return;
        resume.edit().putString(key, pos + "|" + dur + "|" + System.currentTimeMillis()).apply();
        if (resume.getAll().size() > MAX_RESUME) prune();
    }

    private long[] read(String key) { return parse(resume.getString(key, null)); }

    private static long[] parse(Object v) {
        if (!(v instanceof String)) return null;
        String[] p = ((String) v).split("\\|");
        try {
            return new long[] {Long.parseLong(p[0]), Long.parseLong(p[1]), Long.parseLong(p[2])};
        } catch (RuntimeException e) {
            return null;
        }
    }

    long resumeFrom(String key) {
        long[] r = read(key);
        return r == null ? 0 : Util.resumeFrom(r[0], r[1]);
    }

    /** When it was last played, 0 for never. */
    long playedAt(Uri uri) { return stamp(resume.getString(uri.toString(), null)); }

    /** 0..1000 of the video watched, or -1 when it was never opened. */
    int watched(Uri uri) {
        long[] r = read(uri.toString());
        return r == null || r[1] <= 0 ? -1 : (int) (Util.clamp(r[0], 0, r[1]) * 1000 / r[1]);
    }

    long subtitleDelay(String key) { return delays.getLong(key, 0); }

    void setSubtitleDelay(String key, long ms) {
        if (ms == 0) delays.edit().remove(key).apply();
        else delays.edit().putLong(key, ms).apply();
    }

    long soundDelay(String key) { return delays.getLong("sound " + key, 0); }

    void setSoundDelay(String key, long ms) { setSubtitleDelay("sound " + key, ms); }

    /** See PlayerActivity.turn(). */
    int turn(String key) { return (int) delays.getLong("turn " + key, 0) & 7; }

    void setTurn(String key, int turn) { setSubtitleDelay("turn " + key, turn); }

    /** The decoder chosen for this video (1 = SW, 2 = HW), or else the one of the settings. */
    boolean software(String key) {
        long chosen = delays.getLong("sw " + key, 0);
        return chosen == 0 ? softwareDefault() : chosen == 1;
    }

    void setSoftware(String key, boolean on) { setSubtitleDelay("sw " + key, on == softwareDefault() ? 0 : on ? 1 : 2); }

    /** No lengths in the list, no times and no seek bar on the player. */
    boolean hideTimes() { return prefs.getBoolean("hideTimes", false); }

    void setHideTimes(boolean on) { prefs.edit().putBoolean("hideTimes", on).apply(); }

    // ---- what the settings page offers. PlayerActivity.changed() takes a change over at once.

    boolean is(String key, boolean normal) { return prefs.getBoolean(key, normal); }

    void set(String key, boolean on) { prefs.edit().putBoolean(key, on).apply(); }

    void set(String key, int v) { prefs.edit().putInt(key, v).apply(); }

    /** Not "software": that one is from before 2.9 and was often switched on by mistake. */
    boolean softwareDefault() { return is("softwareDefault", false); }

    /** Off: nothing that is watched is written down. */
    boolean history() { return is("history", true); }

    boolean resumes() { return is("resume", true) && history(); }

    float speed() { return prefs.getFloat("speed", 1f); }

    float holdSpeed() { return prefs.getFloat("holdSpeed", 2f); }

    int hideAfter() { return prefs.getInt("hideAfter", 3500); }

    int skipSeconds() { return prefs.getInt("skip", 10); }

    /** What a swipe across the whole screen is worth. */
    int swipeSeconds() { return prefs.getInt("swipe", 120); }

    /** In percent; above 100 is boost. */
    int maxVolume() { return prefs.getInt("maxVolume", 200); }

    /** One of MATCH_VIDEO, LANDSCAPE, PORTRAIT, LIKE_PHONE. */
    int orientation() { return prefs.getInt("orientation", LIKE_PHONE); }

    /** One of the touches on the video: brightness, volume, seek, doubleTap, hold, zoom. */
    boolean touch(String name) { return is("touch " + name, true); }

    boolean pipOnHome() { return is("homePip", false); }

    /** Everything of the settings page back to how it came. What belongs to videos and folders, and the used links, stay. */
    /** One of App.THEMES. */
    int theme() { return prefs.getInt("theme", App.LIKE_SYSTEM); }

    void resetSettings() {
        SharedPreferences.Editor e = prefs.edit();
        for (String k : prefs.getAll().keySet()) {
            if (k.equals("last") || k.equals("hidden") || k.equals("stream") || k.startsWith("intro") || k.startsWith("credits")) continue;
            e.remove(k); // not clear(): listeners hear about every single one
        }
        e.apply();
    }

    /** How long the beginning is that nobody wants to see in every video of a folder, and the end. */
    long intro(long folder) { return prefs.getLong("intro" + folder, 0); }

    long credits(long folder) { return prefs.getLong("credits" + folder, 0); }

    void setIntro(long folder, long ms) { put("intro" + folder, ms); }

    void setCredits(long folder, long ms) { put("credits" + folder, ms); }

    private void put(String key, long ms) {
        if (ms == 0) prefs.edit().remove(key).apply();
        else prefs.edit().putLong(key, ms).apply();
    }

    /** The user's own playlists: name and videos, both in the order they were made. */
    Map<String, List<String>> playlists() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        try {
            JSONArray all = new JSONArray(playlists.getString("all", "[]"));
            for (int i = 0; i < all.length(); i++) {
                JSONArray videos = all.getJSONObject(i).getJSONArray("videos");
                List<String> uris = new ArrayList<>();
                for (int j = 0; j < videos.length(); j++) uris.add(videos.getString(j));
                out.put(all.getJSONObject(i).getString("name"), uris);
            }
        } catch (JSONException e) {
            // never written like that by us: what could be read counts
        }
        return out;
    }

    void setPlaylists(Map<String, List<String>> lists) {
        JSONArray all = new JSONArray();
        try {
            for (Map.Entry<String, List<String>> e : lists.entrySet()) {
                all.put(new JSONObject().put("name", e.getKey()).put("videos", new JSONArray(e.getValue())));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e); // only for numbers that are none
        }
        playlists.edit().putString("all", all.toString()).apply();
    }

    /** The marked places of a video, in ms, from first to last. */
    TreeSet<Long> bookmarks(String key) {
        TreeSet<Long> out = new TreeSet<>();
        for (String s : bookmarks.getString(key, "").split(",")) if (!s.isEmpty()) out.add(Long.parseLong(s));
        return out;
    }

    void setBookmarks(String key, TreeSet<Long> places) {
        if (places.isEmpty()) {
            bookmarks.edit().remove(key).apply();
            return;
        }
        StringBuilder b = new StringBuilder();
        for (long p : places) b.append(b.length() == 0 ? "" : ",").append(p);
        bookmarks.edit().putString(key, b.toString()).apply();
    }

    boolean favourite(String uri) { return favourites.contains(uri); }

    void setFavourite(String uri, boolean on) {
        if (on) favourites.edit().putBoolean(uri, true).apply();
        else favourites.edit().remove(uri).apply();
    }

    /** Folders the user does not want to see: number and name. */
    Map<Long, String> hiddenFolders() {
        Map<Long, String> out = new LinkedHashMap<>();
        for (String line : prefs.getString("hidden", "").split("\n")) {
            int at = line.indexOf('|');
            if (at > 0) out.put(Long.parseLong(line.substring(0, at)), line.substring(at + 1));
        }
        return out;
    }

    /** A null name shows the folder again. */
    void hideFolder(long id, String name) {
        Map<Long, String> all = hiddenFolders();
        if (name == null) all.remove(id);
        else all.put(id, name.replace('\n', ' '));
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Long, String> e : all.entrySet()) b.append(e.getKey()).append('|').append(e.getValue()).append('\n');
        prefs.edit().putString("hidden", b.toString()).apply();
    }

    /** The subtitle file the user added to a video: path, mime type, name. Null when there is none. */
    String[] subtitle(String key) {
        String v = subtitles.getString(key, null);
        String[] p = v == null ? null : v.split("\\|", 3);
        if (p == null || p.length < 3) return null;
        if (new File(p[0]).exists()) return p;
        subtitles.edit().remove(key).apply();
        return null;
    }

    void setSubtitle(String key, String path, String mime, String name) {
        String old = subtitles.getString(key, null);
        if (old != null) new File(old.split("\\|", 3)[0]).delete();
        if (path == null) {
            subtitles.edit().remove(key).apply();
            return;
        }
        subtitles.edit().putString(key, path + "|" + mime + "|" + name).apply();
        Map<String, ?> all = subtitles.getAll();
        if (all.size() <= MAX_SUBTITLES) return;
        // The names carry the time, so the smallest is the oldest.
        String oldest = null;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (oldest == null || String.valueOf(e.getValue()).compareTo(String.valueOf(all.get(oldest))) < 0) oldest = e.getKey();
        }
        setSubtitle(oldest, null, null, null);
    }

    /** Drops the oldest half, so the file never grows without end. */
    private void prune() {
        List<Map.Entry<String, ?>> all = new ArrayList<>(resume.getAll().entrySet());
        all.sort((a, b) -> Long.compare(stamp(a.getValue()), stamp(b.getValue())));
        SharedPreferences.Editor e = resume.edit();
        for (int i = 0; i < all.size() - MAX_RESUME / 2; i++) e.remove(all.get(i).getKey());
        e.apply();
    }

    /** Everything that belongs to one video goes to another key: it has a new address now. A null key: it is forgotten. */
    void move(String from, String to) {
        String at = resume.getString(from, null), sub = subtitles.getString(from, null), marks = bookmarks.getString(from, null);
        resume.edit().remove(from).apply();
        subtitles.edit().remove(from).apply();
        bookmarks.edit().remove(from).apply();
        if (to == null) {
            if (sub != null) new File(sub.split("\\|", 3)[0]).delete();
        } else {
            if (at != null) resume.edit().putString(to, at).apply();
            if (sub != null) subtitles.edit().putString(to, sub).apply();
            if (marks != null) bookmarks.edit().putString(to, marks).apply();
        }
        for (String kind : new String[] {"", "sound ", "turn ", "sw "}) {
            long v = delays.getLong(kind + from, 0);
            setSubtitleDelay(kind + from, 0);
            if (to != null) setSubtitleDelay(kind + to, v);
        }
        setFavourite(from, false);
        if (from.equals(prefs.getString("last", null))) prefs.edit().remove("last").apply();
    }

    private static long stamp(Object v) {
        long[] r = parse(v);
        return r == null ? 0 : r[2];
    }

    void clearHistory() {
        resume.edit().clear().apply();
        delays.edit().clear().apply();
        prefs.edit().remove("last").apply();
    }
}
