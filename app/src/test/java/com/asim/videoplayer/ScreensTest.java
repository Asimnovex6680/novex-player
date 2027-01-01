package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Collections;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/** Opens the real screens and drives the real player (20 minutes; there is no decoder on a computer, so only the clock runs). */
@RunWith(RobolectricTestRunner.class)
@Config(qualifiers = "w800dp-h400dp-land")
public class ScreensTest {
    private static final int LENGTH_S = 1200;

    private final Context context = ApplicationProvider.getApplicationContext();
    private ActivityController<PlayerActivity> ctl;
    private PlayerActivity a;
    private Player player;
    private File file;

    @Before public void open() throws Exception {
        file = new File(context.getFilesDir(), "long.mp4");
        try (InputStream in = getClass().getResourceAsStream("/long.mp4")) {
            Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        start();
    }

    private void start() throws Exception {
        ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)));
        a = ctl.setup().get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        assertTrue("starts by itself", player.getPlayWhenReady());
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        player.pause(); // tests that need it running start it again
    }

    @After public void close() { if (!a.isDestroyed()) ctl.pause().stop().destroy(); }

    private void until(BooleanSupplier ok) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!ok.getAsBoolean()) {
            assertTrue("timed out, state " + player.getPlaybackState() + ", error " + player.getPlayerError(), System.nanoTime() < end);
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(2);
        }
    }

    private void idle(long ms) { shadowOf(getMainLooper()).idleFor(Duration.ofMillis(ms)); }

    private boolean shown(int id) { return a.findViewById(id).getVisibility() == View.VISIBLE; }

    private void touch(int action, float x, float y) {
        View v = a.findViewById(R.id.touchLayer);
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, action, x * v.getWidth(), y * v.getHeight(), 0);
        v.dispatchTouchEvent(e);
        e.recycle();
    }

    private void tap(float x) {
        touch(MotionEvent.ACTION_DOWN, x, 0.5f);
        idle(20);
        touch(MotionEvent.ACTION_UP, x, 0.5f);
    }

    @Test public void playsAndKnowsLength() {
        assertEquals(LENGTH_S * 1000, player.getDuration(), 100);
        assertTrue(player.isCurrentMediaItemSeekable());
        assertEquals("20:00", ((android.widget.TextView) a.findViewById(R.id.durationText)).getText().toString());
    }

    @Test public void controlsHideCountedFromTheLastTouch() {
        player.play();
        a.findViewById(R.id.aspectBtn).performClick();
        idle(2500);
        a.findViewById(R.id.aspectBtn).performClick();
        idle(2500);
        assertTrue("hidden too early", shown(R.id.controls));
        idle(1500);
        assertFalse(shown(R.id.controls));
    }

    @Test public void doubleTapSkipsWithoutShowingControls() throws Exception {
        player.play();
        idle(4000);
        until(() -> player.getCurrentPosition() > 3500); // the player has its own thread, which may be behind
        assertFalse(shown(R.id.controls));
        long before = player.getCurrentPosition();
        tap(0.9f);
        idle(60);
        tap(0.9f);
        assertEquals(before + 10_000, player.getCurrentPosition(), 2000);
        assertTrue(shown(R.id.skipRight));
        idle(1000);
        assertFalse(shown(R.id.skipRight));
        assertFalse(shown(R.id.controls));
    }

    @Test public void swipeSeeks() {
        touch(MotionEvent.ACTION_DOWN, 0.3f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.4f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.9f, 0.5f);
        assertTrue(shown(R.id.osd));
        touch(MotionEvent.ACTION_UP, 0.9f, 0.5f);
        assertEquals(60_000, player.getCurrentPosition(), 2000);
        assertFalse(shown(R.id.osd));
    }

    @Test public void swipesOnTheSidesChangeBrightnessAndVolume() {
        touch(MotionEvent.ACTION_DOWN, 0.2f, 0.8f);
        for (float y = 0.7f; y > 0.1f; y -= 0.1f) touch(MotionEvent.ACTION_MOVE, 0.2f, y);
        touch(MotionEvent.ACTION_UP, 0.2f, 0.1f);
        assertTrue(a.getWindow().getAttributes().screenBrightness > 0.9f);
        android.media.AudioManager am = a.getSystemService(android.media.AudioManager.class);
        am.setStreamVolume(3, 5, 0);
        touch(MotionEvent.ACTION_DOWN, 0.8f, 0.2f);
        for (float y = 0.3f; y < 0.9f; y += 0.1f) touch(MotionEvent.ACTION_MOVE, 0.8f, y);
        touch(MotionEvent.ACTION_UP, 0.8f, 0.9f);
        assertEquals(0, am.getStreamVolume(3));
    }

    @Test public void lockIgnoresTouchesAndBack() {
        a.findViewById(R.id.lockBtn).performClick();
        long before = player.getCurrentPosition();
        tap(0.9f);
        idle(60);
        tap(0.9f);
        idle(500);
        assertTrue(player.getCurrentPosition() < before + 5000);
        assertFalse(shown(R.id.controls));
        a.getOnBackPressedDispatcher().onBackPressed();
        assertFalse(a.isFinishing());
        a.findViewById(R.id.unlockBtn).performClick();
        assertTrue(shown(R.id.controls));
    }

    @Test public void opensLikeThePhoneIsHeld() throws Exception {
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER, a.getRequestedOrientation());
        a.findViewById(R.id.lockBtn).performClick();
        a.findViewById(R.id.unlockBtn).performClick();
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER, a.getRequestedOrientation());
        boolean tall = a.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        a.findViewById(R.id.rotateBtn).performClick();
        int other = tall ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
        assertEquals(other, a.getRequestedOrientation());
        android.provider.Settings.System.putInt(context.getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION, 0);
        a.held(0);
        a.held(90);
        assertEquals("no auto-rotate: only the button counts", other, a.getRequestedOrientation());
        android.provider.Settings.System.putInt(context.getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION, 1);
        a.held(0);
        a.held(90);
        assertEquals("turning the phone counts again", android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER, a.getRequestedOrientation());
        assertTrue(PlayerActivity.heldLike(true, 350, true) && PlayerActivity.heldLike(false, 270, true) && PlayerActivity.heldLike(false, 5, false));
        assertFalse(PlayerActivity.heldLike(false, 10, true) || PlayerActivity.heldLike(true, 90, true) || PlayerActivity.heldLike(true, 45, true));
        close();
        new Store(context).set("orientation", Store.MATCH_VIDEO);
        start();
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, a.getRequestedOrientation());
    }

    @Test public void backGoesToWhereTheVideoWasOpened() throws Exception {
        shadowOf(a).setIsTaskRoot(false); // the library lies below
        a.getOnBackPressedDispatcher().onBackPressed();
        assertTrue("to the other app", a.isFinishing() && shadowOf(a).isTaskMovedToBack());
        close();
        start();
        shadowOf(a).setIsTaskRoot(false);
        ctl.pause().stop().restart().start().resume(); // was somewhere else meanwhile
        a.findViewById(R.id.closeBtn).performClick();
        assertTrue(a.isFinishing() && !shadowOf(a).isTaskMovedToBack());
        close();
        ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        a = ctl.setup().get();
        shadowOf(a).setIsTaskRoot(false);
        a.getOnBackPressedDispatcher().onBackPressed();
        assertTrue("to the library", a.isFinishing() && !shadowOf(a).isTaskMovedToBack());
    }

    @Test public void leavingPausesAndComingBackResumes() {
        player.play();
        ctl.pause().stop();
        assertFalse(player.getPlayWhenReady());
        ctl.start().resume();
        assertTrue(player.getPlayWhenReady());
        player.pause();
        ctl.pause().stop();
        ctl.start().resume();
        assertFalse("the user had paused it", player.getPlayWhenReady());
    }

    @Test public void continuesWhereItStopped() throws Exception {
        player.seekTo(25_000);
        ctl.pause().stop().destroy();
        start();
        assertEquals(25_000, player.getCurrentPosition(), 1500);
    }

    @Test public void brokenQueueDoesNotReplaceTheVideo() {
        Library.queue = Collections.singletonList(new Video(Uri.parse("content://x/1"), "x", 1, "f", 1, 1, 1, 1, 1));
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        assertEquals(1, player.getMediaItemCount());
        assertEquals(Uri.fromFile(file).toString(), player.getCurrentMediaItem().mediaId);
        Library.queue = Collections.emptyList();
    }

    private String cue() { return player.getCurrentCues().cues.isEmpty() ? "" : String.valueOf(player.getCurrentCues().cues.get(0).text); }

    private void at(long seconds, String expected) throws Exception {
        player.seekTo(seconds * 1000);
        idle(50);
        until(() -> player.getPlaybackState() == Player.STATE_READY && cue().equals(expected));
        for (int i = 0; i < 20; i++) { idle(10); Thread.sleep(2); }
        assertEquals("at " + seconds, expected, cue());
    }

    private void menu(int button, String item) {
        a.findViewById(button).performClick();
        idle(50);
        choose(item);
    }

    /** A line of the open menu or list. */
    private void choose(String item) {
        android.app.Dialog open = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        if (open instanceof Panel) {
            line(open.getWindow().getDecorView(), item).performClick();
            idle(50);
            return;
        }
        android.widget.ListView l = ((androidx.appcompat.app.AlertDialog) open).getListView();
        for (int i = 0; i < l.getCount(); i++) {
            if (!String.valueOf(l.getItemAtPosition(i)).startsWith(item)) continue;
            l.performItemClick(l.getAdapter().getView(i, null, l), i, i);
            idle(50);
            return;
        }
        throw new AssertionError("no " + item);
    }

    private static View line(View in, String title) {
        java.util.ArrayList<View> texts = new java.util.ArrayList<>();
        in.findViewsWithText(texts, title, View.FIND_VIEWS_WITH_TEXT);
        for (View t : texts) {
            if (t.getId() == R.id.optTitle && ((android.widget.TextView) t).getText().toString().startsWith(title)) return (View) t.getParent().getParent();
        }
        throw new AssertionError("no " + title);
    }

    private static String value(View line) { return ((android.widget.TextView) line.findViewById(R.id.optValue)).getText().toString(); }

    private static boolean on(View line) { return inside(line, android.widget.CompoundButton.class).isChecked(); }

    /** Opens the menu of the player and gives one line of it. */
    private View look(int button, String title) {
        a.findViewById(button).performClick();
        idle(50);
        return line(org.robolectric.shadows.ShadowDialog.getLatestDialog().getWindow().getDecorView(), title);
    }

    @Test public void repeatsFromAToB() throws Exception {
        player.seekTo(100_000);
        idle(20);
        menu(R.id.moreBtn, "A-B repeat");
        player.seekTo(103_000);
        idle(20);
        menu(R.id.moreBtn, "A-B repeat");
        player.play();
        until(() -> player.getPlaybackState() == Player.STATE_READY && player.getCurrentPosition() < 101_500);
        assertTrue(player.getCurrentPosition() >= 99_900);
        menu(R.id.moreBtn, "A-B repeat");
        player.seekTo(102_500);
        until(() -> player.getCurrentPosition() > 104_000);
    }

    @Test public void bAtTheEndRepeatsToo() throws Exception {
        player.seekTo(LENGTH_S * 1000 - 4000);
        idle(20);
        menu(R.id.moreBtn, "A-B repeat");
        player.seekTo(LENGTH_S * 1000);
        idle(20);
        menu(R.id.moreBtn, "A-B repeat");
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        until(() -> player.getPlaybackState() == Player.STATE_READY && player.getCurrentPosition() < LENGTH_S * 1000 - 3000);
    }

    @Test public void sleepTimerPauses() {
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.play();
        menu(R.id.moreBtn, "Sleep timer");
        choose("10 minutes");
        idle(9 * 60_000);
        assertTrue(player.getPlayWhenReady());
        idle(61_000);
        assertFalse(player.getPlayWhenReady());
    }

    @Test public void sleepTimerRunsOutWhileAway() {
        player.play();
        menu(R.id.moreBtn, "Sleep timer");
        choose("10 minutes");
        ctl.pause().stop();
        idle(11 * 60_000);
        ctl.start().resume();
        assertFalse(player.getPlayWhenReady());
    }

    @Test public void sleepAtTheEndOfTheVideo() throws Exception {
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        menu(R.id.moreBtn, "Sleep timer");
        choose("At the end of this video");
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        until(() -> !player.getPlayWhenReady());
        player.play(); // only once
        idle(3000);
        assertTrue(player.getPlayWhenReady());
    }

    private void two(int action, float x1, float x2) {
        View v = a.findViewById(R.id.touchLayer);
        MotionEvent.PointerProperties[] p = {new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()};
        MotionEvent.PointerCoords[] c = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        for (int i = 0; i < 2; i++) {
            p[i].id = i;
            c[i].x = (i == 0 ? x1 : x2) * v.getWidth();
            c[i].y = 0.5f * v.getHeight();
            c[i].pressure = 1;
        }
        long now = SystemClock.uptimeMillis();
        v.dispatchTouchEvent(MotionEvent.obtain(now, now, action, 2, p, c, 0, 0, 1, 1, 0, 0, 0, 0));
        idle(16);
    }

    @Test public void pinchZooms() { pinchZooms(true); }

    private void pinchZooms(boolean reset) {
        View frame = a.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        long before = player.getCurrentPosition();
        int down = MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        int up = MotionEvent.ACTION_POINTER_UP | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        touch(MotionEvent.ACTION_DOWN, 0.45f, 0.5f);
        two(down, 0.45f, 0.55f);
        for (float d = 0.06f; d < 0.4f; d += 0.02f) two(MotionEvent.ACTION_MOVE, 0.5f - d, 0.5f + d);
        two(up, 0.1f, 0.9f);
        touch(MotionEvent.ACTION_MOVE, 0.2f, 0.5f);
        touch(MotionEvent.ACTION_UP, 0.2f, 0.5f);
        assertTrue("zoom " + frame.getScaleX(), frame.getScaleX() > 2 && frame.getScaleX() <= 6);
        assertEquals("no seek after zooming", before, player.getCurrentPosition(), 500);
        if (!reset) return;
        a.findViewById(R.id.aspectBtn).performClick();
        assertEquals(1f, frame.getScaleX(), 0);
    }

    @Test public void subtitleDelay() throws Exception {
        File srt = new File(context.getFilesDir(), "a.srt");
        Files.write(srt.toPath(), "1\n00:01:40,000 --> 00:01:45,000\nSalam\n\n2\n00:05:00,000 --> 00:05:05,000\nDo\n".getBytes());
        a.useSubtitle(Uri.fromFile(srt), "a.srt", "application/x-subrip");
        at(102, "Salam");
        at(110, "");
        a.setSubtitleDelay(10_000);
        at(102, "");
        at(112, "Salam"); // jumping past the line's own time must not lose it
        at(105, ""); // before it, then play into it
        player.play();
        until(() -> cue().equals("Salam"));
        assertTrue("too early " + player.getCurrentPosition(), player.getCurrentPosition() >= 109_900);
        player.pause();
        a.setSubtitleDelay(-10_000);
        at(92, "Salam");
        at(102, "");
        // changing it while standing still
        a.setSubtitleDelay(0);
        idle(500);
        until(() -> cue().equals("Salam"));
        assertEquals(0, new Store(context).subtitleDelay(Uri.fromFile(file).toString()));
    }

    @Test public void videoEndsAlthoughSubtitlesGoOn() throws Exception {
        File srt = new File(context.getFilesDir(), "b.srt");
        Files.write(srt.toPath(), "1\n00:30:00,000 --> 00:31:00,000\nLate\n".getBytes());
        a.useSubtitle(Uri.fromFile(srt), "b.srt", "application/x-subrip");
        a.setSubtitleDelay(5000);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        until(() -> player.getPlaybackState() == Player.STATE_ENDED);
    }

    @Test public void badOrMissingSubtitleDoesNotStopTheVideo() throws Exception {
        a.useSubtitle(Uri.fromFile(new File(context.getFilesDir(), "missing.srt")), "missing.srt", "application/x-subrip");
        until(() -> player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.isEmpty());
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        File bad = new File(context.getFilesDir(), "bad.ttml");
        Files.write(bad.toPath(), "<tt this is not xml".getBytes());
        a.useSubtitle(Uri.fromFile(bad), "bad.ttml", "application/ttml+xml");
        until(() -> player.getPlaybackState() == Player.STATE_READY && player.getPlayerError() == null);
        for (int i = 0; i < 100; i++) { idle(10); Thread.sleep(2); }
        assertNull(player.getPlayerError());
    }

    @Test public void delayIsKeptForTheVideo() throws Exception {
        a.setSubtitleDelay(1500);
        assertEquals(1500, new Store(context).subtitleDelay(Uri.fromFile(file).toString()));
    }

    @Test public void lockStaysClosedAtTheEnd() throws Exception {
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        a.findViewById(R.id.lockBtn).performClick();
        until(() -> player.getPlaybackState() == Player.STATE_ENDED);
        assertFalse(shown(R.id.controls));
    }

    @Test public void draggingToTheEndStaysInTheVideo() throws Exception {
        Uri u = Uri.fromFile(file);
        Library.queue = java.util.Arrays.asList(new Video(u, "a", 1, "f", 1, 1, 1, 1, 1), new Video(Uri.parse(u + "?2"), "b", 1, "f", 1, 1, 1, 1, 1));
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, u).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(2, player.getMediaItemCount());
        player.pause();
        player.seekTo(LENGTH_S * 1000 - 30_000);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        touch(MotionEvent.ACTION_DOWN, 0.1f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.2f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.95f, 0.5f);
        idle(300);
        touch(MotionEvent.ACTION_UP, 0.95f, 0.5f);
        idle(300);
        assertEquals(0, player.getCurrentMediaItemIndex());
        Library.queue = Collections.emptyList();
    }

    @Test public void screenMayGoDarkWhenPaused() {
        View v = a.findViewById(R.id.playerView);
        player.play();
        idle(20);
        assertTrue(v.getKeepScreenOn());
        player.pause();
        idle(20);
        assertFalse(v.getKeepScreenOn());
    }

    private void queue(Uri... uris) throws Exception {
        java.util.List<Video> q = new java.util.ArrayList<>();
        for (Uri u : uris) q.add(new Video(u, "v" + q.size(), 1, "f", 1, 1, 1, 1, 1));
        Library.queue = q;
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, uris[0]).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(uris.length, player.getMediaItemCount());
        player.pause();
    }

    @Test public void aMissingNextVideoDoesNotCutThisOne() throws Exception {
        Uri u = Uri.fromFile(file);
        queue(u, Uri.fromFile(new File(context.getFilesDir(), "gone.mp4")));
        player.seekTo(LENGTH_S * 1000 - 3000);
        player.play();
        until(() -> player.getPlayerError() != null && player.getCurrentMediaItemIndex() == 1);
        assertTrue(new Store(context).watched(u) > 990);
        Library.queue = Collections.emptyList();
    }

    @Test public void restartedScreenGoesOnWithTheSameVideo() throws Exception {
        Uri u = Uri.fromFile(file), second = Uri.parse(u + "?2");
        queue(u, second);
        player.seekToNextMediaItem();
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        player.seekTo(60_000);
        ctl.recreate(); // Android does this for a new font size, language ...
        a = ctl.get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        assertEquals(second.toString(), player.getCurrentMediaItem().mediaId);
        assertEquals(60_000, player.getCurrentPosition(), 1500);
        assertFalse("it was paused", player.getPlayWhenReady());
        Library.queue = Collections.emptyList();
    }

    @Test public void playlistIsFoundAgainAfterAndroidClosedTheApp() throws Exception {
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {
            {1L, "a.mp4", 10L, "Zoo", 1000L, 100L, 1L, 640, 360}, {2L, "z.mp4", 20L, "Ammi", 1000L, 100L, 2L, 640, 360},
            {3L, "b.mp4", 10L, "Zoo", 1000L, 100L, 3L, 640, 360}, {4L, "c.mp4", 10L, "Zoo", 1000L, 100L, 4L, 640, 360}};
        new Store(context).prefs.edit().putInt("sort", Library.BY_NAME).apply();
        String videos = "content://media/external/video/media/";
        queue(Uri.parse(videos + 3), Uri.parse(videos + 1));
        Library.queue = Collections.emptyList(); // the memory is gone
        ctl.recreate();
        a = ctl.get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        until(() -> player.getMediaItemCount() == 3);
        assertEquals(1, player.getCurrentMediaItemIndex());
        assertEquals(videos + 3, player.getCurrentMediaItem().mediaId);
        assertEquals(videos + 4, player.getMediaItemAt(2).mediaId);
        assertEquals(1f, a.findViewById(R.id.nextBtn).getAlpha(), 0);
        Library.queue = Collections.emptyList();
    }

    @Test public void repeatKeepsTheZoom() throws Exception {
        View frame = a.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        pinchZooms(false);
        float zoom = frame.getScaleX();
        assertTrue(zoom > 2);
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        until(() -> player.getPlaybackState() == Player.STATE_READY && player.getCurrentPosition() < 5000);
        assertEquals(zoom, frame.getScaleX(), 0);
    }

    @Test public void skippingAtTheEndStaysInTheVideo() throws Exception {
        Uri u = Uri.fromFile(file);
        queue(u, Uri.parse(u + "?2"));
        player.seekTo(LENGTH_S * 1000 - 5000);
        player.play();
        tap(0.9f);
        idle(60);
        tap(0.9f);
        idle(300);
        assertEquals(0, player.getCurrentMediaItemIndex());
        Library.queue = Collections.emptyList();
    }

    @Test public void playlistOpensTheChosenVideo() throws Exception {
        Uri u = Uri.fromFile(file), third = Uri.parse(u + "?3");
        new Store(context).savePosition(third.toString(), 90_000, LENGTH_S * 1000);
        queue(u, Uri.parse(u + "?2"), third);
        menu(R.id.moreBtn, "Playlist");
        choose("3. v2");
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(third.toString(), player.getCurrentMediaItem().mediaId);
        assertEquals("goes on where it was", 90_000, player.getCurrentPosition(), 1500);
        Library.queue = Collections.emptyList();
    }

    @Test public void skipLengthCanBeChosen() {
        menu(R.id.moreBtn, "Double-tap seek");
        choose("30 seconds");
        long before = player.getCurrentPosition();
        tap(0.9f);
        idle(60);
        tap(0.9f);
        assertEquals(before + 30_000, player.getCurrentPosition(), 1000);
    }

    @Test public void addedSubtitleIsThereNextTimeAndCanBeRemoved() throws Exception {
        String key = Uri.fromFile(file).toString();
        File srt = new File(context.getFilesDir(), "mine.srt");
        Files.write(srt.toPath(), "1\n00:01:40,000 --> 00:01:45,000\nSalam\n".getBytes());
        Uri copy = Subtitles.toUtf8(context, Uri.fromFile(srt), "mine.srt");
        new Store(context).setSubtitle(key, copy.getPath(), "application/x-subrip", "a|b.srt");
        ctl.pause().stop().destroy();
        start();
        at(102, "Salam");
        menu(R.id.subsBtn, "Remove added subtitle file");
        until(() -> player.getPlaybackState() == Player.STATE_READY && cue().isEmpty());
        assertNull(new Store(context).subtitle(key));
        assertFalse(new File(copy.getPath()).exists());
    }

    @Test public void addedSubtitleOfAStreamIsThereNextTime() throws Exception {
        String link = "http://127.0.0.1:9/film";
        File srt = new File(context.getFilesDir(), "net.srt");
        Files.write(srt.toPath(), "1\n00:00:01,000 --> 00:00:05,000\nSalam\n".getBytes());
        new Store(context).setSubtitle(link, srt.getPath(), "application/x-subrip", "net.srt");
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
        assertEquals("net.srt", player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.get(0).label);
    }

    /** A tiny web server that gives the same text for every address. */
    private static java.net.ServerSocket serve(String text) throws Exception {
        java.net.ServerSocket server = new java.net.ServerSocket(0);
        new Thread(() -> {
            while (!server.isClosed()) {
                try (java.net.Socket c = server.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()));
                    for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) { }
                    c.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: " + text.length() + "\r\n\r\n" + text).getBytes());
                } catch (java.io.IOException ignored) {
                    // the player hung up, or the test is over
                }
            }
        }).start();
        return server;
    }

    private String srt(String key) throws Exception {
        File srt = new File(context.getFilesDir(), "s" + System.nanoTime() + ".srt");
        Files.write(srt.toPath(), "1\n00:01:40,000 --> 00:01:45,000\nSalam\n".getBytes());
        if (key != null) new Store(context).setSubtitle(key, srt.getPath(), "application/x-subrip", "x.srt");
        return srt.getPath();
    }

    private int subtitleFiles() { return player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.size(); }

    @Test public void playlistWithoutAnEndingKeepsItsSubtitle() throws Exception {
        try (java.net.ServerSocket server = serve("#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\na.ts\n#EXT-X-ENDLIST\n")) {
            String link = "http://127.0.0.1:" + server.getLocalPort() + "/watch";
            srt(link);
            ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
            until(() -> "application/x-mpegURL".equals(player.getCurrentMediaItem().localConfiguration.mimeType));
            assertEquals(1, subtitleFiles());
            assertNotNull(new Store(context).subtitle(link));
        }
    }

    @Test public void streamInPartsPlaysWithoutTheSubtitleFile() throws Exception {
        String part = "<Period duration='PT10S'><AdaptationSet mimeType='video/mp4'><SegmentTemplate media='$Number$.mp4' initialization='i.mp4' duration='5'/>"
                + "<Representation id='v' codecs='avc1.42c00c' bandwidth='1000' width='320' height='180'/></AdaptationSet></Period>";
        try (java.net.ServerSocket server = serve("<MPD xmlns='urn:mpeg:dash:schema:mpd:2011' type='static' mediaPresentationDuration='PT20S'>" + part + part + "</MPD>")) {
            String link = "http://127.0.0.1:" + server.getLocalPort() + "/a.mpd";
            srt(link);
            ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
            assertEquals(1, subtitleFiles());
            until(() -> subtitleFiles() == 0);
            assertEquals("Subtitle files cannot be added to this stream", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        }
    }

    private long liveStart(String path) throws Exception {
        StringBuilder list = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXT-X-MEDIA-SEQUENCE:7\n"); // no end: it goes on
        for (int i = 0; i < 60; i++) list.append("#EXTINF:5,\n").append(i).append(".ts\n");
        try (java.net.ServerSocket server = serve(list.toString())) {
            ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + server.getLocalPort() + path)));
            until(() -> player.isCurrentMediaItemLive());
            return player.getCurrentPosition();
        }
    }

    @Test public void liveStreamStartsWithWhatIsLiveNow() throws Exception {
        assertTrue("the oldest part of five minutes", liveStart("/live.m3u8") > 200_000);
        assertTrue("also when the link does not say what it is", liveStart("/live") > 200_000);
    }

    @Test public void choosingASubtitleFileDoesNotShrinkTheVideo() {
        menu(R.id.subsBtn, "Open subtitle file");
        Intent i = shadowOf(a).getNextStartedActivity();
        while (i != null && !Intent.ACTION_OPEN_DOCUMENT.equals(i.getAction())) i = shadowOf(a).getNextStartedActivity();
        assertNotNull(i);
        assertTrue((i.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
    }

    @Test public void anotherVideoClosesTheMenuOfTheOldOne() {
        a.findViewById(R.id.moreBtn).performClick();
        idle(50);
        android.app.Dialog open = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(open.isShowing());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(Uri.fromFile(file) + "?2")));
        assertFalse(open.isShowing());
    }

    @Test public void badSoundDoesNotSilenceTheNextVideo() throws Exception {
        Uri u = Uri.fromFile(file);
        queue(u, Uri.parse(u + "?2"));
        androidx.media3.common.Format sound = new androidx.media3.common.Format.Builder().setSampleMimeType("audio/ac3").build();
        androidx.media3.exoplayer.ExoPlaybackException e = androidx.media3.exoplayer.ExoPlaybackException.createForRenderer(new Exception(), "audio", 1,
                sound, androidx.media3.common.C.FORMAT_HANDLED, null, false, androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED);
        a.failed(e);
        a.failed(e);
        assertTrue(player.getTrackSelectionParameters().disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        player.seekToNextMediaItem();
        until(() -> player.getCurrentMediaItemIndex() == 1 && player.getPlaybackState() == Player.STATE_READY);
        assertFalse(player.getTrackSelectionParameters().disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        Library.queue = Collections.emptyList();
    }

    @Test public void subtitleThatArrivesLateGoesToItsOwnVideo() throws Exception {
        Uri u = Uri.fromFile(file), second = Uri.parse(u + "?2");
        srt(u.toString()); // the old one
        queue(u, second);
        player.seekToNextMediaItem();
        until(() -> player.getCurrentMediaItemIndex() == 1 && player.getPlaybackState() == Player.STATE_READY);
        String late = srt(null);
        a.addSubtitle(u.toString(), Uri.fromFile(new File(late)), "new.srt", "application/x-subrip");
        assertEquals(0, subtitleFiles());
        player.seekToPreviousMediaItem();
        until(() -> player.getCurrentMediaItemIndex() == 0 && player.getPlaybackState() == Player.STATE_READY);
        at(102, "Salam");
        assertEquals("new.srt", player.getCurrentMediaItem().localConfiguration.subtitleConfigurations.get(0).label);
        assertEquals(late, new Store(context).subtitle(u.toString())[0]);
        Library.queue = Collections.emptyList();
    }

    @Test public void languagesCountForTheNextVideoToo() throws Exception {
        new Store(context).prefs.edit().putString("audioLang", "ur").putString("textLang", "en").apply();
        ctl.pause().stop().destroy();
        start();
        assertEquals("ur", player.getTrackSelectionParameters().preferredAudioLanguages.get(0));
        assertEquals("en", player.getTrackSelectionParameters().preferredTextLanguages.get(0));
        menu(R.id.subsBtn, "Off");
        assertNull(new Store(context).prefs.getString("textLang", null));
    }

    private static androidx.appcompat.app.AlertDialog dialog() {
        return (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
    }

    private static <T extends View> T inside(View v, Class<T> type) {
        if (type.isInstance(v)) return type.cast(v);
        if (!(v instanceof android.view.ViewGroup)) return null;
        for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            T t = inside(((android.view.ViewGroup) v).getChildAt(i), type);
            if (t != null) return t;
        }
        return null;
    }

    private void press(int button) {
        dialog().getButton(button).performClick();
        idle(50);
    }

    @Test public void goesToATypedTime() {
        menu(R.id.moreBtn, "Go to time");
        inside(dialog().getWindow().getDecorView(), android.widget.EditText.class).setText("12:30");
        press(-1);
        assertEquals(750_000, player.getCurrentPosition(), 100);
        menu(R.id.moreBtn, "Go to time");
        inside(dialog().getWindow().getDecorView(), android.widget.EditText.class).setText("20:01");
        press(-1);
        assertEquals("The video is only 20:00 long", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(750_000, player.getCurrentPosition(), 100);
    }

    @Test public void bookmarks() throws Exception {
        String key = Uri.fromFile(file).toString();
        for (int s : new int[] {300, 60, 60}) {
            player.seekTo(s * 1000L + 400);
            idle(20);
            menu(R.id.moreBtn, "Bookmarks");
            choose("+ Add bookmark");
        }
        assertEquals("[60000, 300000]", new Store(context).bookmarks(key).toString());
        ctl.pause().stop().destroy();
        start();
        menu(R.id.moreBtn, "Bookmarks");
        choose("05:00");
        assertEquals(300_000, player.getCurrentPosition(), 100);
        menu(R.id.moreBtn, "Bookmarks");
        choose("Delete bookmarks");
        android.widget.ListView l = dialog().getListView();
        l.performItemClick(null, 0, 0);
        press(-1);
        assertEquals("[300000]", new Store(context).bookmarks(key).toString());
    }

    @Test public void singlePictures() throws Exception {
        player.seekTo(100_000);
        player.play();
        a.frameDialog(); // not in the menu here: without a decoder there is no picture
        assertFalse(player.getPlayWhenReady());
        assertFalse("they cover the picture", shown(R.id.controls));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        long at = player.getCurrentPosition();
        a.step(true);
        long next = player.getCurrentPosition();
        assertTrue("one picture, not " + (next - at), next > at && next - at <= 1100);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        a.step(false);
        assertTrue(player.getCurrentPosition() < next);
    }

    @Test public void soundDelayIsKeptForTheVideo() throws Exception {
        String key = Uri.fromFile(file).toString();
        a.setSoundDelay(250);
        a.setSoundDelay(99_000);
        assertEquals(5_000, new Store(context).soundDelay(key));
        assertEquals("not mixed up", 0, new Store(context).subtitleDelay(key));
        assertEquals("the clock will jump ahead", 95_000, a.place(100_000, true));
        assertEquals(100_000, a.place(100_000, false));
        assertEquals(0, a.place(2_000, true));
        a.setSoundDelay(1_000);
        player.seekTo(a.place(100_000, true)); // not started yet
        assertEquals(99_000, player.getCurrentPosition());
        assertEquals("nothing is lost when it is closed now", 100_000, a.position());
        player.seekTo(50_000);
        assertEquals(50_000, a.position());
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true).build());
        assertEquals("no sound, no jump", 60_000, a.place(60_000, true));
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, false).build());
        a.setSoundDelay(-300);
        assertEquals("an earlier sound makes the picture wait", 100_000, a.place(100_000, true));
        a.setSoundDelay(0);
        assertEquals(0, new Store(context).soundDelay(key));
    }

    /** With a later sound the player is sent to an earlier place, which must not become the remembered one. */
    @Test public void openingAndClosingLosesNothing() throws Exception {
        String key = Uri.fromFile(file).toString();
        a.setSoundDelay(1_000);
        ctl.pause().stop().destroy();
        new Store(context).savePosition(key, 100_000, LENGTH_S * 1000);
        ctl = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)));
        a = ctl.create().get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        assertEquals(99_000, player.getCurrentPosition());
        assertEquals("this is what is remembered when it is closed now", 100_000, a.position());
        ctl.start().resume();
    }

    @Test public void laterSoundMeansAnEarlierClock() {
        long[] at = {androidx.media3.exoplayer.audio.AudioSink.CURRENT_POSITION_NOT_SET};
        DelayedSound d = new DelayedSound((androidx.media3.exoplayer.audio.AudioSink) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {androidx.media3.exoplayer.audio.AudioSink.class}, (p, m, x) -> m.getName().equals("getCurrentPositionUs") ? at[0] : null));
        d.delayUs = 200_000;
        assertEquals("nothing plays yet", at[0], d.getCurrentPositionUs(false));
        at[0] = 1_000_000;
        assertEquals("the picture is 0.2 s ahead of the sound", 1_200_000, d.getCurrentPositionUs(false));
    }

    /** beep.mp4 has a key frame every 5 seconds. */
    @Test public void clipBeginsOnAKeyFrame() throws Exception {
        File beep = new File(context.getFilesDir(), "beep.mp4");
        try (InputStream in = getClass().getResourceAsStream("/beep.mp4")) {
            Files.copy(in, beep.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        assertEquals(5_000_000, Saver.keyFrameBefore(context, Uri.fromFile(beep), 7_000_000));
        assertEquals(10_000_000, Saver.keyFrameBefore(context, Uri.fromFile(beep), 10_000_000));
        assertEquals(5_000_000, Saver.keyFrameBefore(context, Uri.fromFile(beep), 9_999_000));
        assertEquals(0, Saver.keyFrameBefore(context, Uri.fromFile(beep), 0));
        Robolectric.setupContentProvider(Videos.class, "media"); // gives long.mp4, a key frame every 10 seconds
        assertEquals(10_000_000, Saver.keyFrameBefore(context, Uri.parse("content://media/external/video/media/1"), 17_000_000));
        assertEquals(-1, Saver.keyFrameBefore(context, Uri.fromFile(new File(context.getFilesDir(), "none.mp4")), 0));
    }

    /** The app has to stay alive for as long as something is saved, and no longer. */
    @Test public void savingHasAService() throws Exception {
        ServiceController<SaveService> service = Robolectric.buildService(SaveService.class).create();
        Saver.save(context, Uri.fromFile(new File(context.getFilesDir(), "none.mp4")), "None", 0, 1000, 1000, false, null, null);
        assertTrue(Saver.busy());
        Intent i = shadowOf((Application) context.getApplicationContext()).getNextStartedService();
        assertEquals(SaveService.class.getName(), i.getComponent().getClassName());
        SaveService s = service.startCommand(0, 1).get();
        assertNotNull(shadowOf(s).getLastForegroundNotification());
        for (int n = 0; n < 100 && Saver.busy(); n++) { // there is no such file
            Thread.sleep(50);
            shadowOf(getMainLooper()).idle();
        }
        assertFalse(Saver.busy());
        assertEquals("The clip could not be saved", ShadowToast.getTextOfLatestToast());
        assertTrue(shadowOf(s).isStoppedBySelf());
    }

    @Test public void clipNeedsBothEnds() {
        menu(R.id.moreBtn, "Save A-B clip");
        assertTrue(shown(R.id.prepText));
        assertFalse(Saver.busy());
    }

    @Test public void ownFoldersGridAndHiding() throws Exception {
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {
            {1L, "a.mp4", 10L, "Zoo", 100_000L, 100L, 1L, 640, 360}, {2L, "z.mp4", -20L, "Ammi", 100_000L, 100L, 2L, 640, 360},
            {3L, "b.mp4", 10L, "Zoo", 100_000L, 100L, 3L, 640, 360}};
        String base = "content://media/external/video/media/";
        Store store = new Store(context);
        store.prefs.edit().putInt("sort", Library.BY_NAME).apply();
        store.savePosition(base + 1, 50_000, 100_000);
        Thread.sleep(5);
        store.savePosition(base + 2, 50_000, 100_000);
        store.savePosition(base + 3, 100_000, 100_000); // seen to the end
        store.setFavourite(base + 3, true);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            list(m, () -> l.getChildCount() == 4);
            assertEquals("Continue watching", line(m, 0, R.id.name));
            assertTrue(line(m, 0, R.id.sub).startsWith("2 videos"));
            assertEquals("Favorites", line(m, 1, R.id.name));
            assertEquals("Ammi", line(m, 2, R.id.name));
            l.getChildAt(0).performClick();
            list(m, () -> l.getChildCount() == 2);
            assertEquals("the last one first", "z.mp4", line(m, 0, R.id.name));
            l.getChildAt(1).performClick();
            assertEquals("next goes on in its folder", 2, Library.queue.size());
            m.getOnBackPressedDispatcher().onBackPressed();
            list(m, () -> l.getChildCount() == 4);
            l.getChildAt(1).performClick();
            list(m, () -> l.getChildCount() == 1);
            assertTrue(line(m, 0, R.id.sub).startsWith("★"));
            l.getChildAt(0).findViewById(R.id.more).performClick();
            idle(50);
            choose("Remove from favorites");
            list(m, () -> l.getChildCount() == 3); // empty: back outside
            m.findViewById(R.id.viewBtn).performClick();
            list(m, () -> l.getChildCount() == 3 && l.getChildAt(1).getLeft() > 0);
            assertEquals("Ammi", line(m, 1, R.id.name));
            l.getChildAt(1).findViewById(R.id.more).performClick();
            idle(50);
            choose("Hide this folder");
            list(m, () -> l.getChildCount() == 2);
            assertEquals("hidden there too", "1 video", line(m, 0, R.id.sub));
            c.pause().stop();
            try (ActivityController<SettingsActivity> sc = Robolectric.buildActivity(SettingsActivity.class)) {
                SettingsActivity set = sc.setup().get();
                line(set.findViewById(R.id.rows), "Library").performClick();
                assertEquals("1", value(line(set.findViewById(R.id.rows), "Hidden folders")));
                line(set.findViewById(R.id.rows), "Hidden folders").performClick();
                idle(50);
                choose("Ammi");
                assertEquals("None", value(line(set.findViewById(R.id.rows), "Hidden folders")));
            }
            c.start().resume();
            list(m, () -> l.getChildCount() == 3);
        }
        Library.queue = Collections.emptyList();
    }

    private static final String BASE = "content://media/external/video/media/";

    private void threeVideos() {
        shadowOf((Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {
            {1L, "a.mp4", 10L, "Zoo", 100_000L, 100L, 1L, 640, 360}, {2L, "b.mp4", 20L, "Ammi", 100_000L, 100L, 2L, 640, 360},
            {3L, "c.mp4", 10L, "Zoo", 100_000L, 100L, 3L, 640, 360}};
        new Store(context).prefs.edit().putInt("sort", Library.BY_NAME).apply();
    }

    private void rowMenu(MainActivity m, int row, String item) {
        ((androidx.recyclerview.widget.RecyclerView) m.findViewById(R.id.list)).getChildAt(row).findViewById(R.id.more).performClick();
        idle(50);
        choose(item);
    }

    private void type(String text) {
        inside(dialog().getWindow().getDecorView(), android.widget.EditText.class).setText(text);
        dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        idle(50);
    }

    @Test public void ownPlaylists() throws Exception {
        threeVideos();
        Store store = new Store(context);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            list(m, () -> l.getChildCount() == 2);
            m.findViewById(R.id.videosTab).performClick(); // one list
            list(m, () -> l.getChildCount() == 3);
            rowMenu(m, 2, "Add to playlist");
            choose("+ New playlist");
            type("Wedding \"2024\" | ki");
            list(m, () -> l.getChildCount() == 4);
            assertEquals("Wedding \"2024\" | ki", line(m, 0, R.id.name));
            l.getChildAt(1).performLongClick(); // a and b
            list(m, () -> l.getChildCount() == 3 && m.findViewById(R.id.moreBtn).getVisibility() == View.VISIBLE);
            l.getChildAt(1).performClick();
            idle(50);
            m.findViewById(R.id.moreBtn).performClick();
            idle(50);
            choose("Add to playlist");
            choose("Wedding");
            list(m, () -> line(m, 0, R.id.sub).startsWith("3 videos"));
            m.addTo("Wedding \"2024\" | ki", Collections.singletonList(Uri.parse(BASE + 1)));
            assertEquals("not twice", 3, store.playlists().get("Wedding \"2024\" | ki").size());

            l.getChildAt(0).performClick();
            list(m, () -> l.getAdapter().getItemCount() == 3 && line(m, 0, R.id.name).endsWith(".mp4"));
            assertEquals("in the order they were put in", "c.mp4", line(m, 0, R.id.name));
            rowMenu(m, 0, "Move down in playlist");
            list(m, () -> line(m, 1, R.id.name).equals("c.mp4"));
            rowMenu(m, 2, "Move up in playlist");
            list(m, () -> line(m, 1, R.id.name).equals("b.mp4"));
            l.getChildAt(1).performClick();
            Intent i = shadowOf(m).getNextStartedActivity();
            assertEquals("Wedding \"2024\" | ki", i.getStringExtra(PlayerActivity.EXTRA_LIST));
            assertEquals(3, Library.queue.size());
            assertEquals("c.mp4", Library.queue.get(2).name);
            c.recreate();
            MainActivity again = c.get();
            androidx.recyclerview.widget.RecyclerView l2 = again.findViewById(R.id.list);
            list(again, () -> l2.getChildCount() == 3);
            assertEquals("still in the playlist", "c.mp4", line(again, 2, R.id.name));
            rowMenu(again, 2, "Remove from this playlist");
            list(again, () -> l2.getChildCount() == 2);
            again.getOnBackPressedDispatcher().onBackPressed();
            list(again, () -> l2.getChildCount() == 4);
            rowMenu(again, 0, "Rename");
            type("Nayi");
            list(again, () -> line(again, 0, R.id.name).equals("Nayi"));
            assertEquals(java.util.Arrays.asList(BASE + 1, BASE + 2), store.playlists().get("Nayi"));
            rowMenu(again, 0, "Delete playlist");
            list(again, () -> l2.getChildCount() == 3);
            assertTrue(store.playlists().isEmpty());

            again.addTo("Ek", Collections.singletonList(Uri.parse(BASE + 1)));
            list(again, () -> l2.getChildCount() == 4);
            l2.getChildAt(0).performClick();
            list(again, () -> l2.getChildCount() == 1);
            rowMenu(again, 0, "Remove from this playlist");
            list(again, () -> l2.getChildCount() == 3);
            assertTrue("not left behind empty", store.playlists().isEmpty());
        }
        Library.queue = Collections.emptyList();
    }

    @Test public void ownPlaylistIsFoundAgainAfterAndroidClosedTheApp() throws Exception {
        threeVideos();
        java.util.Map<String, java.util.List<String>> all = new java.util.LinkedHashMap<>();
        all.put("Meri", java.util.Arrays.asList(BASE + 3, BASE + 99, BASE + 2)); // 99 was deleted
        new Store(context).setPlaylists(all);
        Library.queue = Library.load(context.getContentResolver());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(BASE + 2)).putExtra(PlayerActivity.EXTRA_QUEUE, true).putExtra(PlayerActivity.EXTRA_LIST, "Meri"));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        Library.queue = Collections.emptyList();
        ctl.recreate();
        a = ctl.get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        until(() -> player.getMediaItemCount() == 2);
        assertEquals(BASE + 3, player.getMediaItemAt(0).mediaId);
        assertEquals(1, player.getCurrentMediaItemIndex());
        Library.queue = Collections.emptyList();
    }

    @Test public void recycleBin() throws Exception {
        threeVideos();
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            list(m, () -> l.getChildCount() == 2);
            l.getChildAt(1).performClick();
            list(m, () -> l.getChildCount() == 2 && line(m, 0, R.id.name).equals("a.mp4"));
            rowMenu(m, 0, "Delete");
            choose("Recycle bin");
            assertTrue(Videos.asked, Videos.asked.startsWith("create_trash_request 1 ") && Videos.asked.contains("is_trashed=1"));
            rowMenu(m, 0, "Delete");
            choose("Delete forever");
            assertTrue(Videos.asked, Videos.asked.startsWith("create_delete_request 1 "));

            Videos.asked = "";
            m.findViewById(R.id.menuBtn).performClick();
            idle(50);
            choose("Recycle bin");
            list(m, () -> org.robolectric.shadows.ShadowDialog.getLatestDialog() instanceof androidx.appcompat.app.AlertDialog && String.valueOf(dialog().getListView().getItemAtPosition(0)).startsWith("a.mp4\n"));
            assertEquals(3, dialog().getListView().getCount());
            dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            assertEquals("nothing chosen: nothing done, still open", "", Videos.asked);
            assertTrue(dialog().isShowing());
            android.widget.ListView in = dialog().getListView();
            in.performItemClick(in.getAdapter().getView(2, null, in), 2, 2);
            in.performItemClick(in.getAdapter().getView(0, null, in), 0, 0);
            dialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
            assertTrue(Videos.asked, Videos.asked.startsWith("create_trash_request 2 ") && Videos.asked.contains("is_trashed=0"));
        }
    }

    /** Two videos of one folder; the player says how long they are. */
    private Uri[] series() throws Exception {
        Uri one = Uri.fromFile(file), two = Uri.parse(one + "?2");
        Library.queue = java.util.Arrays.asList(new Video(one, "Ep 1", 7, "Drama", LENGTH_S * 1000, 1, 1, 1, 1), new Video(two, "Ep 2", 7, "Drama", LENGTH_S * 1000, 1, 1, 1, 1));
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, one).putExtra(PlayerActivity.EXTRA_QUEUE, true));
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        player.pause();
        return new Uri[] {one, two};
    }

    @Test public void introAndCreditsAreSkipped() throws Exception {
        Uri[] u = series();
        Store store = new Store(context);
        player.seekTo(90_000);
        menu(R.id.moreBtn, "Skip intro and credits");
        choose("Intro ends here (01:30)");
        player.seekTo(LENGTH_S * 1000 - 60_000);
        menu(R.id.moreBtn, "Skip intro and credits");
        choose("Credits start here (last 01:00)");
        assertEquals(90_000, store.intro(7));
        assertEquals(60_000, store.credits(7));

        player.play(); // jumped into the credits: whoever does that wants to see them
        idle(3000);
        assertEquals(0, player.getCurrentMediaItemIndex());
        player.seekTo(LENGTH_S * 1000 - 62_000);
        until(() -> player.getCurrentMediaItemIndex() == 1);
        assertEquals("starts after the intro", 90_000, player.getCurrentPosition(), 3000);
        assertEquals("the first counts as seen", 0, store.resumeFrom(u[0].toString()));
        assertEquals(1000, store.watched(u[0]));

        // The last video has nowhere to go: its credits are shown.
        player.seekTo(LENGTH_S * 1000 - 61_000);
        until(() -> player.getCurrentPosition() > LENGTH_S * 1000 - 58_000);
        assertEquals(1, player.getCurrentMediaItemIndex());
        player.pause();
        menu(R.id.moreBtn, "Skip intro and credits");
        choose("Stop skipping the intro");
        assertEquals(0, store.intro(7));
        Library.queue = Collections.emptyList();
    }

    @Test public void introDoesNotTouchAVideoHalfSeen() throws Exception {
        Store store = new Store(context);
        store.setIntro(7, 90_000);
        Uri[] u = series();
        store.savePosition(u[1].toString(), 40_000, LENGTH_S * 1000);
        player.seekToNextMediaItem();
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(40_000, player.getCurrentPosition(), 1500);
        Library.queue = Collections.emptyList();
    }

    @Test public void nextVideoWaitsWhenToldSo() throws Exception {
        Uri[] u = series();
        menu(R.id.moreBtn, "Autoplay next video");
        player.seekTo(LENGTH_S * 1000 - 2000);
        player.play();
        until(() -> !player.getPlayWhenReady());
        assertEquals("stays on this one", 0, player.getCurrentMediaItemIndex());
        assertEquals("seen to the end", 0, new Store(context).resumeFrom(u[0].toString()));
        a.findViewById(R.id.playBtn).performClick();
        until(() -> player.getCurrentMediaItemIndex() == 1 && player.isPlaying());
        // The last one ends like always, so that one press plays it again.
        player.seekTo(LENGTH_S * 1000 - 2000);
        until(() -> player.getPlaybackState() == Player.STATE_ENDED);
        a.findViewById(R.id.playBtn).performClick();
        until(() -> player.isPlaying());
        assertEquals(1, player.getCurrentMediaItemIndex());
        // "Repeat this video" is not stopped by it.
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        player.seekTo(0, LENGTH_S * 1000 - 2000);
        until(() -> player.getCurrentPosition() > LENGTH_S * 1000 - 1500);
        until(() -> player.getCurrentPosition() < 5000);
        assertTrue(player.getPlayWhenReady());
        assertEquals(0, player.getCurrentMediaItemIndex());
        Library.queue = Collections.emptyList();
    }

    private android.view.TextureView texture() { return inside(a.findViewById(R.id.playerView), android.view.TextureView.class); }

    @Test public void softwareDecoderCountsForOneVideoOnly() throws Exception {
        android.widget.TextView b = a.findViewById(R.id.decoderBtn);
        new Store(context).prefs.edit().putBoolean("software", true).apply(); // from before 2.9: it had slowed down every video
        start2();
        b = a.findViewById(R.id.decoderBtn);
        assertEquals("HW", b.getText().toString());
        b.performClick();
        assertEquals("SW", b.getText().toString());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(Uri.fromFile(file) + "?2")));
        assertEquals("another video", "HW", b.getText().toString());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)));
        assertEquals("remembered for this one", "SW", b.getText().toString());
        b.performClick();
        start2();
        assertEquals("HW", ((android.widget.TextView) a.findViewById(R.id.decoderBtn)).getText().toString());
    }

    @Test public void timesCanBeHidden() throws Exception {
        assertTrue(shown(R.id.timeText) && shown(R.id.durationText));
        menu(R.id.moreBtn, "Duration");
        assertFalse(shown(R.id.timeText) || shown(R.id.durationText) || shown(R.id.seekBar));
        touch(MotionEvent.ACTION_DOWN, 0.3f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.4f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.9f, 0.5f);
        assertEquals("only how far", "[+01:00]", ((android.widget.TextView) a.findViewById(R.id.osd)).getText().toString());
        touch(MotionEvent.ACTION_UP, 0.9f, 0.5f);
        start2();
        assertFalse("remembered", shown(R.id.timeText) || shown(R.id.durationText) || shown(R.id.seekBar));
        menu(R.id.moreBtn, "Duration");
        assertTrue(shown(R.id.timeText) && shown(R.id.durationText) && shown(R.id.seekBar));
    }

    @Test public void lengthsInTheListCanBeHidden() throws Exception {
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {{1L, "a.mp4", 10L, "Zoo", 65_000L, 100L, 1L, 640, 360}, {2L, "b.mp4", 10L, "Zoo", 1000L, 100L, 2L, 640, 360}};
        Store store = new Store(context);
        store.prefs.edit().putBoolean("folders", false).putInt("sort", Library.BY_NAME).apply();
        for (boolean grid : new boolean[] {false, true}) {
            store.setHideTimes(false);
            store.prefs.edit().putBoolean("grid", grid).apply();
            try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
                MainActivity m = c.setup().get();
                androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
                list(m, () -> l.getChildCount() == 2);
                assertEquals("01:05", line(m, 0, R.id.duration));
                assertTrue(lengthShown(m, 0) && lengthShown(m, 1));
                m.findViewById(R.id.menuBtn).performClick();
                idle(50);
                choose("Duration");
                list(m, () -> l.getChildCount() == 2 && !lengthShown(m, 0) && !lengthShown(m, 1));
                assertEquals("a.mp4", line(m, 0, R.id.name));
                c.pause().stop();
                store.setHideTimes(false); // in the player
                c.start().resume();
                list(m, () -> l.getChildCount() == 2 && lengthShown(m, 0) && lengthShown(m, 1));
            }
        }
    }

    private static boolean lengthShown(MainActivity m, int i) {
        androidx.recyclerview.widget.RecyclerView.ViewHolder h = ((androidx.recyclerview.widget.RecyclerView) m.findViewById(R.id.list)).findViewHolderForAdapterPosition(i);
        return h != null && h.itemView.findViewById(R.id.duration).getVisibility() == View.VISIBLE;
    }

    @Test public void noThumbnailsAreMadeWhileAVideoPlays() throws Exception {
        java.util.concurrent.atomic.AtomicInteger made = new java.util.concurrent.atomic.AtomicInteger();
        Thumbs t = new Thumbs(new android.content.ContextWrapper(context) {
            @Override public Context getApplicationContext() { return this; }
            @Override public android.content.ContentResolver getContentResolver() {
                return new android.content.ContentResolver(context) {
                    @Override public android.graphics.Bitmap loadThumbnail(Uri u, android.util.Size s, android.os.CancellationSignal c) {
                        made.incrementAndGet();
                        return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
                    }
                };
            }
        });
        android.widget.ImageView v = new android.widget.ImageView(context);
        t.pause(true);
        t.into(v, Uri.parse("content://media/1"));
        Thread.sleep(150);
        assertEquals(0, made.get());
        t.pause(false);
        until(() -> v.getDrawable() != null && ((android.graphics.drawable.BitmapDrawable) v.getDrawable()).getBitmap() != null);
        assertEquals("not forgotten", 1, made.get());
        t.close();
    }

    @Test public void turnedAndRecolouredPicture() throws Exception {
        String key = Uri.fromFile(file).toString();
        assertNull("the normal surface saves battery", texture());
        a.setTurn(1, false);
        assertNotNull(texture());
        assertEquals(View.GONE, ((PlayerView) a.findViewById(R.id.playerView)).getVideoSurfaceView().getVisibility());
        a.turnSeen(1);
        assertEquals(2, new Store(context).turn(key));
        a.setTurn(0, true);
        a.turnSeen(1);
        assertEquals("the mirrored video turns the other way", 7, new Store(context).turn(key));
        start2();
        assertNotNull("remembered for this video", texture());
        a.setTurn(0, false);
        start2();
        assertNull(texture());
        a.setColour(1, 40);
        assertNotNull(texture());
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse(key + "?2")));
        assertNotNull("colours count for every video", texture());
        a.setColour(1, 0);
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.fromFile(file)));
        assertNull(texture());
        assertEquals(View.VISIBLE, ((PlayerView) a.findViewById(R.id.playerView)).getVideoSurfaceView().getVisibility());
    }

    private void start2() throws Exception {
        ctl.pause().stop().destroy();
        start();
    }

    @Test public void colours() {
        float[] same = Picture.matrix(0, 0, 0).getArray();
        assertArrayEquals(new android.graphics.ColorMatrix().getArray(), same, 0.001f);
        float[] grey = Picture.matrix(0, 0, -100).getArray();
        assertEquals("red, green and blue become the same", grey[0], grey[5], 0.001f);
        assertTrue("lighter", Picture.matrix(50, 0, 0).getArray()[4] > 50);
        assertTrue("least contrast still shows something", Picture.matrix(0, -100, 0).getArray()[0] > 0.2f);
    }

    @Test public void highSubtitlesStayWhenTheButtonsCome() {
        androidx.media3.ui.SubtitleView v = ((PlayerView) a.findViewById(R.id.playerView)).getSubtitleView();
        assertTrue("above the buttons", v.getTranslationY() < 0);
        new Store(context).prefs.edit().putInt("subPlace", 60).apply();
        player.play();
        idle(4000); // buttons go away
        tap(0.5f);
        idle(400);
        assertTrue(shown(R.id.controls));
        assertEquals("high up they are not in the way", 0, v.getTranslationY(), 0);
    }

    @Test public void subtitlePlaceDialog() {
        Store store = new Store(context);
        menu(R.id.subsBtn, "Position");
        View up = null, down = null;
        for (View b : dialog().getWindow().getDecorView().getTouchables()) {
            if (!(b instanceof android.widget.Button)) continue;
            if ("Higher".contentEquals(((android.widget.Button) b).getText())) up = b;
            if ("Lower".contentEquals(((android.widget.Button) b).getText())) down = b;
        }
        up.performClick();
        up.performClick();
        assertEquals(16, store.prefs.getInt("subPlace", 8));
        for (int i = 0; i < 9; i++) down.performClick();
        assertEquals("not below the picture", 0, store.prefs.getInt("subPlace", 8));
        for (int i = 0; i < 40; i++) up.performClick();
        assertEquals("not above it", 80, store.prefs.getInt("subPlace", 8));
        dialog().getButton(android.content.DialogInterface.BUTTON_NEUTRAL).performClick();
        assertTrue("stays open", dialog().isShowing());
        assertEquals(8, store.prefs.getInt("subPlace", 8));
    }

    @Test public void soundMenu() throws Exception {
        Store store = new Store(context);
        File beep = new File(context.getFilesDir(), "sound.mp4"); // the usual test video has no sound
        try (InputStream in = getClass().getResourceAsStream("/beep.mp4")) {
            Files.copy(in, beep.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.fromFile(beep)));
        until(() -> player.getCurrentTracks().containsType(androidx.media3.common.C.TRACK_TYPE_AUDIO));
        menu(R.id.audioBtn, "Night mode");
        assertTrue(store.prefs.getBoolean("night", false));
        menu(R.id.audioBtn, "Channels");
        choose("Right channel");
        assertEquals(SoundShaper.RIGHT, store.prefs.getInt("ears", 0));
        menu(R.id.audioBtn, "Channels");
        choose("Stereo");
        menu(R.id.audioBtn, "Skip silence");
        assertTrue(((androidx.media3.exoplayer.ExoPlayer) player).getSkipSilenceEnabled());
        menu(R.id.audioBtn, "Skip silence");
        assertFalse(store.prefs.getBoolean("skipSilence", true));
        menu(R.id.audioBtn, "Night mode");
        assertFalse(store.prefs.getBoolean("night", true));
    }

    /** The settings page as the user sees it. */
    private SettingsActivity page(ActivityController<SettingsActivity> c, String name) {
        SettingsActivity set = c.setup().get();
        line(set.findViewById(R.id.rows), name).performClick();
        assertTrue(((android.widget.TextView) set.findViewById(R.id.title)).getText().toString().startsWith(name));
        return set;
    }

    private void set(SettingsActivity set, String title, String choice) {
        line(set.findViewById(R.id.rows), title).performClick();
        idle(50);
        if (choice != null) choose(choice);
    }

    @Test public void everySettingsPageOpensAndBackLeadsToTheFirst() {
        for (String name : new String[] {"Playback", "Controls and gestures", "Display", "Audio", "Subtitles", "Library", "Privacy and storage", "About"}) {
            try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
                SettingsActivity set = page(c, name);
                c.recreate();
                set = c.get();
                assertEquals("still there after turning", name, ((android.widget.TextView) set.findViewById(R.id.title)).getText().toString());
                set.findViewById(R.id.upBtn).performClick();
                assertEquals("Settings", ((android.widget.TextView) set.findViewById(R.id.title)).getText().toString());
                assertFalse(set.isFinishing());
                set.findViewById(R.id.upBtn).performClick();
                assertTrue(set.isFinishing());
            }
        }
    }

    @Test public void aboutOpensTheSourceCode() {
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity set = page(c, "About");
            line(set.findViewById(R.id.rows), "Privacy policy").performClick();
            assertEquals("https://github.com/Asimnovex6680/novex-player/blob/main/PRIVACY.md", shadowOf(set).getNextStartedActivity().getDataString());
            line(set.findViewById(R.id.rows), "Source code").performClick();
            Intent i = shadowOf(set).getNextStartedActivity();
            assertEquals(Intent.ACTION_VIEW, i.getAction());
            assertEquals("https://github.com/Asimnovex6680/novex-player", i.getDataString());
        }
    }

    @Test public void settingsReachTheOpenPlayer() throws Exception {
        androidx.media3.exoplayer.ExoPlayer exo = (androidx.media3.exoplayer.ExoPlayer) player;
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity set = page(c, "Playback");
            set(set, "Default speed", "1.5x");
            assertEquals("1.5x", value(line(set.findViewById(R.id.rows), "Default speed")));
            assertEquals(1.5f, player.getPlaybackParameters().speed, 0);
            set(set, "Repeat", "Whole list");
            assertEquals(Player.REPEAT_MODE_ALL, player.getRepeatMode());
            set(set, "Video decoder", "Software");
            assertEquals("SW", ((android.widget.TextView) a.findViewById(R.id.decoderBtn)).getText().toString());
        }
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity set = page(c, "Audio");
            set(set, "Skip silence", null);
            assertTrue(exo.getSkipSilenceEnabled());
            set(set, "Preferred audio language", "Urdu");
            assertEquals("ur", player.getTrackSelectionParameters().preferredAudioLanguages.get(0));
        }
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity set = page(c, "Display");
            set(set, "Clock", null);
            assertTrue(shown(R.id.clock));
            set(set, "Remaining time", null);
            assertEquals("-20:00", ((android.widget.TextView) a.findViewById(R.id.durationText)).getText().toString());
            set(set, "Screen orientation", "Portrait");
            assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, a.getRequestedOrientation());
            set.findViewById(R.id.upBtn).performClick();
            new Store(context).setFavourite("x", true);
            new Store(context).setIntro(7, 90_000);
            set(set, "Reset all settings", null);
            press(-1);
        }
        assertFalse(shown(R.id.clock));
        assertEquals("20:00", ((android.widget.TextView) a.findViewById(R.id.durationText)).getText().toString());
        assertEquals(1f, player.getPlaybackParameters().speed, 0);
        assertEquals(Player.REPEAT_MODE_OFF, player.getRepeatMode());
        assertEquals("HW", ((android.widget.TextView) a.findViewById(R.id.decoderBtn)).getText().toString());
        assertFalse(exo.getSkipSilenceEnabled());
        assertTrue("not a setting", new Store(context).favourite("x"));
        assertEquals("belongs to a folder", 90_000, new Store(context).intro(7));
    }

    @Test public void gesturesCanBeSwitchedOff() throws Exception {
        try (ActivityController<SettingsActivity> c = Robolectric.buildActivity(SettingsActivity.class)) {
            SettingsActivity set = page(c, "Controls and gestures");
            for (String s : new String[] {"Seek swipe", "Double tap to seek", "Brightness swipe", "Pinch to zoom"}) set(set, s, null);
        }
        long before = player.getCurrentPosition();
        touch(MotionEvent.ACTION_DOWN, 0.3f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.4f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.9f, 0.5f);
        touch(MotionEvent.ACTION_UP, 0.9f, 0.5f);
        assertEquals(before, player.getCurrentPosition());
        float light = a.getWindow().getAttributes().screenBrightness;
        touch(MotionEvent.ACTION_DOWN, 0.2f, 0.8f);
        for (float y = 0.7f; y > 0.1f; y -= 0.1f) touch(MotionEvent.ACTION_MOVE, 0.2f, y);
        touch(MotionEvent.ACTION_UP, 0.2f, 0.1f);
        assertEquals(light, a.getWindow().getAttributes().screenBrightness, 0);
        tap(0.9f);
        idle(60);
        tap(0.9f);
        assertTrue("plays or pauses instead", player.getPlayWhenReady());
        assertEquals(before, player.getCurrentPosition(), 1500);
    }

    @Test public void volumeStopsAtTheLimit() {
        new Store(context).set("maxVolume", 100);
        for (int n = 0; n < 2; n++) {
            touch(MotionEvent.ACTION_DOWN, 0.8f, 0.9f);
            for (float y = 0.8f; y > 0.1f; y -= 0.1f) touch(MotionEvent.ACTION_MOVE, 0.8f, y);
            touch(MotionEvent.ACTION_UP, 0.8f, 0.1f);
        }
        assertEquals("Volume 100%", ((android.widget.TextView) a.findViewById(R.id.osd)).getText().toString());
    }

    @Test public void withoutHistoryNothingIsRemembered() throws Exception {
        String key = Uri.fromFile(file).toString();
        Store store = new Store(context);
        store.clearHistory();
        store.set("history", false);
        player.seekTo(300_000);
        start2();
        assertEquals(0, store.resumeFrom(key));
        assertNull(store.prefs.getString("last", null));
        assertEquals(0, player.getCurrentPosition(), 1500);
        player.seekTo(300_000);
        ctl.recreate(); // Android did that, not the user
        a = ctl.get();
        player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(300_000, player.getCurrentPosition(), 1500);
    }

    @Test public void videosCanStartFromTheBeginning() throws Exception {
        new Store(context).set("resume", false);
        player.seekTo(300_000);
        start2();
        assertEquals(0, player.getCurrentPosition(), 1500);
        assertEquals("still written down", 0, new Store(context).watched(Uri.fromFile(file)), 5);
    }

    @Test public void softwareForAllButOne() {
        Store store = new Store(context);
        store.setSoftware("a", true);
        store.set("softwareDefault", true);
        assertTrue(store.software("a") && store.software("b"));
        store.setSoftware("b", false);
        assertFalse(store.software("b"));
        store.set("softwareDefault", false);
        assertTrue(store.software("a"));
        assertFalse(store.software("b"));
    }

    @Test public void menuShowsWhatIsOn() {
        assertEquals("Off", value(look(R.id.moreBtn, "Sleep timer")));
        assertTrue(on(look(R.id.moreBtn, "Duration")));
        View bg = look(R.id.moreBtn, "Background audio");
        assertFalse(on(bg));
        bg.performClick();
        assertTrue(on(bg));
        assertTrue("a switch does not close the menu", org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing());
        assertTrue(new Store(context).is("background", false));
        choose("All settings");
        Intent i = shadowOf(a).getNextStartedActivity();
        while (i != null && !SettingsActivity.class.getName().equals(i.getComponent().getClassName())) i = shadowOf(a).getNextStartedActivity(); // the sound service
        assertNotNull(i);
        assertTrue("or the video would shrink to a small window", (i.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
    }

    @Test public void sharedVideoOpens() throws Exception {
        ctl.newIntent(new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(Uri.fromFile(file) + "?s")));
        assertEquals(Uri.fromFile(file) + "?s", player.getCurrentMediaItem().mediaId);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
    }

    @Test public void lostInternetIsTriedAgain() throws Exception {
        int port;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) { port = s.getLocalPort(); }
        ctl.newIntent(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + port + "/v.mp4")));
        until(() -> player.getPlayerError() != null);
        android.widget.TextView note = a.findViewById(R.id.prepText);
        idle(100);
        assertTrue(note.getText().toString(), shown(R.id.prepText) && note.getText().toString().startsWith("No connection. Trying again"));
        player.pause();
        until(() -> note.getText().toString().endsWith("Press play to try again"));
        player.play();
        player.prepare();
        byte[] video = Files.readAllBytes(file.toPath());
        java.net.ServerSocket server = new java.net.ServerSocket(port);
        new Thread(() -> {
            while (!server.isClosed()) {
                try (java.net.Socket c = server.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()));
                    int from = 0;
                    for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) {
                        if (l.toLowerCase().startsWith("range: bytes=")) from = Integer.parseInt(l.substring(13).split("-")[0]);
                    }
                    java.io.OutputStream out = c.getOutputStream();
                    out.write(("HTTP/1.1 206 Partial Content\r\nConnection: close\r\nContent-Length: " + (video.length - from)
                            + "\r\nContent-Range: bytes " + from + "-" + (video.length - 1) + "/" + video.length + "\r\n\r\n").getBytes());
                    out.write(video, from, video.length - from);
                } catch (java.io.IOException ignored) {
                    // the player hung up, or the test is over
                }
            }
        }).start();
        try {
            until(() -> player.getPlaybackState() == Player.STATE_READY);
            idle(50);
            assertFalse("not the missing decoder of this fake phone", shown(R.id.prepText) && note.getText().toString().startsWith("Internet"));
        } finally {
            server.close();
        }
    }

    /** Leaving the app goes to the home screen. The small window has a button of its own. */
    @Test public void homeIsHome() throws Exception {
        shadowOf(context.getPackageManager()).setSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE, true);
        player.play();
        assertFalse(new Store(context).pipOnHome());
        a.onUserLeaveHint();
        assertFalse(a.isInPictureInPictureMode());
        a.findViewById(R.id.pipBtn).performClick();
        assertTrue(a.isInPictureInPictureMode());
    }

    @Test public void closingTheSmallWindowIsSilentMakingItBigIsNot() {
        new Store(context).prefs.edit().putBoolean("background", true).apply();
        android.content.res.Configuration c = a.getResources().getConfiguration();
        player.play();
        ctl.pause();
        a.onPictureInPictureModeChanged(true, c);
        assertFalse(shown(R.id.controls));
        a.onPictureInPictureModeChanged(false, c); // big again
        ctl.resume();
        assertTrue(player.getPlayWhenReady());
        assertTrue(shown(R.id.controls));
        ctl.pause();
        a.onPictureInPictureModeChanged(true, c);
        ctl.stop(); // its X: Android stops the screen first, then says that the small window is over
        assertTrue("background sound", player.getPlayWhenReady());
        a.onPictureInPictureModeChanged(false, c);
        assertFalse(player.getPlayWhenReady());
    }

    @Test public void draggingIsSilent() {
        androidx.media3.exoplayer.ExoPlayer exo = (androidx.media3.exoplayer.ExoPlayer) player;
        touch(MotionEvent.ACTION_DOWN, 0.3f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.4f, 0.5f);
        touch(MotionEvent.ACTION_MOVE, 0.6f, 0.5f);
        assertEquals(0f, exo.getVolume(), 0);
        touch(MotionEvent.ACTION_UP, 0.6f, 0.5f);
        assertEquals(1f, exo.getVolume(), 0);
    }

    @Test public void mainScreenAsksForPermission() {
        try (ActivityController<MainActivity> m = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity main = m.setup().get();
            assertEquals(View.VISIBLE, main.findViewById(R.id.allowBtn).getVisibility());
            assertNotNull(main.findViewById(R.id.pickBtn));
        }
    }

    /** A pretend MediaStore. */
    public static class Videos extends android.content.ContentProvider {
        static Object[][] rows = {}, places = {};
        @Override public android.os.ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException {
            return android.os.ParcelFileDescriptor.open(new File(getContext().getFilesDir(), "long.mp4"), android.os.ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public boolean onCreate() { return true; }
        @Override public android.database.Cursor query(Uri u, String[] cols, String s, String[] a, String o) {
            android.database.MatrixCursor c = new android.database.MatrixCursor(cols);
            for (Object[] r : cols.length == 3 ? places : rows) c.addRow(r);
            return c;
        }
        static String asked = ""; // the last question to Android about files, and for how many
        @Override public android.os.Bundle call(String method, String arg, android.os.Bundle in) {
            android.content.ClipData files = in.getParcelable("clip_data");
            asked = method + " " + (files == null ? 0 : files.getItemCount()) + " " + in.getBundle("content_values");
            if (in.get("content_values") != null) asked = method + " " + files.getItemCount() + " " + in.get("content_values");
            android.os.Bundle out = new android.os.Bundle();
            out.putParcelable("result", android.app.PendingIntent.getActivity(getContext(), 0, new Intent("ask"), android.app.PendingIntent.FLAG_IMMUTABLE));
            return out;
        }
        @Override public String getType(Uri u) { return null; }
        @Override public Uri insert(Uri u, android.content.ContentValues v) { return null; }
        @Override public int delete(Uri u, String s, String[] a) { return 0; }
        @Override public int update(Uri u, android.content.ContentValues v, String s, String[] a) { return 0; }
    }

    private static String line(MainActivity m, int i, int id) {
        androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
        androidx.recyclerview.widget.RecyclerView.ViewHolder h = l.findViewHolderForAdapterPosition(i);
        return h == null ? "" : ((android.widget.TextView) h.itemView.findViewById(id)).getText().toString(); // null: the list is being made anew
    }

    private void list(MainActivity m, BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 300 && !ok.getAsBoolean(); i++) {
            idle(10);
            Thread.sleep(5);
            View root = m.findViewById(R.id.root);
            root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 800, 1200);
        }
        assertTrue(ok.getAsBoolean());
    }

    @Test public void libraryTellsFoldersApart() throws Exception {
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {
            {1L, "a.mp4", 10L, "Novex Player", 1000L, 100L, 1L, 640, 360}, {2L, "z.mp4", 20L, "Novex Player", 1000L, 9L << 20, 2L, 640, 360}};
        Videos.places = new Object[][] {{10L, "Movies/Novex Player/", "external_primary"}, {20L, "Download/Novex Player/", "external_primary"}};
        new Store(context).prefs.edit().putInt("sort", Library.BY_NAME).apply();
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            list(m, () -> l.getChildCount() == 2);
            assertEquals("Novex Player (Download)", line(m, 0, R.id.name));
            assertEquals("Novex Player (Movies)", line(m, 1, R.id.name));
            assertFalse("no size", line(m, 0, R.id.sub).contains("MB"));
            rowMenu(m, 1, "Location"); // says where, does nothing
            rowMenu(m, 1, "Move all to another folder");
            choose("New folder");
            type(" .My/film ");
            assertTrue(Videos.asked, Videos.asked.startsWith("create_write_request 1 "));
            View send = m.findViewById(R.id.sendBtn);
            m.findViewById(R.id.receiveBtn).performClick();
            Intent next = shadowOf(m).getNextStartedActivity();
            while (next.getComponent() == null) next = shadowOf(m).getNextStartedActivity(); // the question of Android before
            assertEquals(ReceiveActivity.class.getName(), next.getComponent().getClassName());
            send.performClick(); // now choose
            android.widget.TextView heading = m.findViewById(R.id.title);
            assertEquals("Choose videos to send", heading.getText().toString());
            assertFalse(send.isEnabled());
            for (int i = 0; i < 2; i++) { // one from each folder
                l.getChildAt(i).performClick();
                list(m, () -> l.getChildCount() == 1);
                l.getChildAt(0).performClick();
                list(m, () -> l.getChildAt(0).isActivated());
                m.getOnBackPressedDispatcher().onBackPressed();
                list(m, () -> l.getChildCount() == 2);
            }
            assertEquals("2 selected", heading.getText().toString());
            assertEquals("Send 2 videos", ((android.widget.TextView) m.findViewById(R.id.sendBtnText)).getText().toString());
            send.performClick();
            assertEquals(SendActivity.class.getName(), shadowOf(m).getNextStartedActivity().getComponent().getClassName());
            assertEquals(2, SendActivity.videos.size());
            SendActivity.videos = Collections.emptyList();
            assertEquals("over", "Novex Player", heading.getText().toString());
            send.performClick();
            m.getOnBackPressedDispatcher().onBackPressed(); // changed my mind
            assertEquals("Novex Player", heading.getText().toString());
            View tabs = m.findViewById(R.id.tabs), all = m.findViewById(R.id.videosTab);
            assertTrue(m.findViewById(R.id.foldersTab).isSelected());
            all.performClick();
            list(m, () -> l.getChildCount() == 2 && line(m, 0, R.id.name).equals("a.mp4"));
            assertTrue(all.isSelected());
            m.findViewById(R.id.foldersTab).performClick();
            list(m, () -> line(m, 0, R.id.name).startsWith("Novex"));
            l.getChildAt(0).performClick();
            list(m, () -> l.getChildCount() == 1);
            assertEquals("Novex Player (Download)", ((android.widget.TextView) m.findViewById(R.id.title)).getText().toString());
            assertEquals("only at the top", View.GONE, tabs.getVisibility());
            m.getOnBackPressedDispatcher().onBackPressed();
            assertEquals(View.VISIBLE, tabs.getVisibility());
            new Store(context).prefs.edit().putInt("sort", Library.BY_SIZE).apply();
            c.recreate();
            list(c.get(), () -> ((androidx.recyclerview.widget.RecyclerView) c.get().findViewById(R.id.list)).getChildCount() == 2);
            assertTrue(line(c.get(), 0, R.id.sub), line(c.get(), 0, R.id.sub).contains("9.0 MB"));
        } finally {
            Videos.places = new Object[0][];
        }
    }

    @Test public void libraryFoldersAndChoosingSeveral() throws Exception {
        shadowOf((android.app.Application) context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO);
        Robolectric.setupContentProvider(Videos.class, "media");
        Videos.rows = new Object[][] {
            {1L, "a.mp4", 10L, "Zoo", 1000L, 100L, 1L, 640, 360}, {2L, "z.mp4", 20L, "Ammi", 1000L, 9L << 20, 2L, 640, 360},
            {3L, "b.mp4", 10L, "Zoo", 1000L, 100L, 3L, 640, 360}};
        Store store = new Store(context);
        store.prefs.edit().putInt("sort", Library.BY_NAME).apply();
        store.savePosition("content://media/external/video/media/1", 500, 1000);
        try (ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class)) {
            MainActivity m = c.setup().get();
            androidx.recyclerview.widget.RecyclerView l = m.findViewById(R.id.list);
            list(m, () -> l.getChildCount() == 2);
            assertEquals("folders by their own name", "Ammi", line(m, 0, R.id.name));
            assertTrue(line(m, 1, R.id.sub), line(m, 1, R.id.sub).endsWith("1 new"));
            store.set("history", false); // nothing is ever seen then
            c.pause().stop().restart().start().resume();
            list(m, () -> !line(m, 1, R.id.sub).contains("new"));
            store.set("history", true);
            c.pause().stop().restart().start().resume();
            list(m, () -> line(m, 1, R.id.sub).endsWith("1 new"));
            l.getChildAt(1).performClick();
            java.util.List<Row> now = ((RowAdapter) l.getAdapter()).getCurrentList();
            assertTrue("together with the title, not after it", now.size() == 2 && !now.get(0).isFolder());
            list(m, () -> l.getChildCount() == 2 && line(m, 0, R.id.name).equals("a.mp4"));
            l.getChildAt(0).performLongClick();
            android.widget.TextView title = m.findViewById(R.id.title);
            assertEquals("1 selected", title.getText().toString());
            list(m, () -> l.getChildAt(0).isActivated());
            l.getChildAt(1).performClick(); // chooses too, does not play
            assertEquals("2 selected", title.getText().toString());
            m.findViewById(R.id.shareBtn).performClick();
            idle(50);
            choose("With another app");
            Intent i = shadowOf(m).getNextStartedActivity().getParcelableExtra(Intent.EXTRA_INTENT);
            assertEquals(Intent.ACTION_SEND_MULTIPLE, i.getAction());
            assertEquals(2, i.getParcelableArrayListExtra(Intent.EXTRA_STREAM).size());
            m.getOnBackPressedDispatcher().onBackPressed();
            assertEquals("Zoo", title.getText().toString());
            assertFalse(m.isFinishing());
            c.recreate();
            assertEquals("Zoo", ((android.widget.TextView) c.get().findViewById(R.id.title)).getText().toString());
        }
    }
}
