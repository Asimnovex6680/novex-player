package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig;
import androidx.media3.transformer.InAppMp4Muxer;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ApplicationProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.util.ReflectionHelpers;

/** A film without an index: the player cannot jump in it before it is repaired. */
@RunWith(RobolectricTestRunner.class)
public class SeekFixerTest {
    @Rule public final ShadowMediaCodecConfig decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs(); // without one the film is over at once

    private final Context context = ApplicationProvider.getApplicationContext();
    private final File file = new File(context.getFilesDir(), "film.mp4");
    private Uri uri = Uri.fromFile(file);
    private File copy = SeekFixer.copyFor(context, uri.toString());

    @Before public void before() {
        MediaCodecUtil.clearDecoderInfoCache(); // the tests before had none, and Media3 remembers that
        SeekFixer.muxer = new InAppMp4Muxer.Factory();
    }

    @After public void after() { SeekFixer.muxer = null; }

    private String kind = "flv"; // the one that needs a copy

    private byte[] film() throws Exception { try (InputStream in = getClass().getResourceAsStream("/noindex." + kind)) { return in.readAllBytes(); } }

    private static void until(BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 1500 && !ok.getAsBoolean(); i++) {
            shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
            Thread.sleep(5);
        }
        assertTrue("timed out", ok.getAsBoolean());
    }

    /** Opens it, jumps, and returns the copy that was needed for that. */
    private byte[] jump() throws Exception {
        ActivityController<PlayerActivity> c = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, uri));
        PlayerActivity a = c.setup().get();
        Player player = ((PlayerView) a.findViewById(R.id.playerView)).getPlayer();
        player.pause();
        until(() -> player.isCurrentMediaItemSeekable() && player.getPlaybackState() == Player.STATE_READY);
        assertEquals(1_200_000, player.getDuration(), 11_000);
        player.seekTo(900_000);
        until(() -> player.getPlaybackState() == Player.STATE_READY);
        assertEquals(900_000, player.getCurrentPosition(), 11_000);
        byte[] made = copy.exists() ? Files.readAllBytes(copy.toPath()) : null;
        for (String s : context.getCacheDir().list()) assertFalse("nothing half done stays: " + s, s.startsWith("seek_tmp"));
        a.finish();
        c.pause().stop().destroy();
        return made;
    }

    @Test public void withoutACopy() throws Exception {
        Sealed.appKey = new byte[32];
        for (String k : new String[] {"mp4", "mkv"}) {
            kind = k;
            Files.write(file.toPath(), film());
            SeekIndex.drop(uri); // that of the film before
            assertFalse(SeekIndex.make(context, uri, null, n -> true)); // and not tried again
            File other = new File(context.getFilesDir(), "other." + k), closed = new File(context.getFilesDir(), "closed." + k);
            Files.write(other.toPath(), film());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Sealed.create(null, film().length).write(new ByteArrayInputStream(film()), out, n -> true);
            Files.write(closed.toPath(), out.toByteArray());
            for (File f : new File[] {other, closed}) {
                uri = Uri.fromFile(f);
                copy = SeekFixer.copyFor(context, uri.toString());
                assertNull("no copy", jump());
                assertTrue(SeekIndex.has(uri));
            }
            byte[] cut = Arrays.copyOf(film(), film().length * 2 / 3); // a download that stopped
            File part = new File(context.getFilesDir(), "part." + k);
            Files.write(part.toPath(), cut);
            assertTrue(SeekIndex.make(context, Uri.fromFile(part), null, n -> true));
            File whole = new File(context.getFilesDir(), "stopped." + k);
            Files.write(whole.toPath(), film());
            assertFalse("cancelled", SeekIndex.make(context, Uri.fromFile(whole), null, n -> false));
        }
    }

    /** Back, home and recent of the phone come and go with our buttons. (The fake decoder tells no size, so not when there is room for them.) */
    @Test public void buttonsOfThePhone() throws Exception {
        File f = new File(context.getFilesDir(), "bars.mp4");
        try (InputStream in = getClass().getResourceAsStream("/sound.mp4")) { Files.write(f.toPath(), in.readAllBytes()); }
        for (String way : new String[] {"land", "port"}) {
            RuntimeEnvironment.setQualifiers("+" + way);
            ActivityController<PlayerActivity> c = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.fromFile(f))).setup();
            PlayerActivity a = c.get();
            for (boolean show : new boolean[] {true, false, true}) {
                ReflectionHelpers.callInstanceMethod(PlayerActivity.class, a, "setControls", ReflectionHelpers.ClassParameter.from(boolean.class, show));
                int shown = ReflectionHelpers.callInstanceMethod(a.getWindow().getInsetsController(), "getRequestedVisibleTypes");
                int buttons = android.view.WindowInsets.Type.navigationBars();
                assertEquals(way + show, show, (shown & buttons) != 0);
            }
            c.pause().stop().destroy();
        }
    }

    /** The small button under the video: for one with sound, but not for a Novex-only one. */
    @Test public void saveAudioButton() throws Exception {
        Sealed.appKey = new byte[32];
        byte[] film;
        try (InputStream in = getClass().getResourceAsStream("/sound.mp4")) { film = in.readAllBytes(); }
        ByteArrayOutputStream closed = new ByteArrayOutputStream();
        Sealed.create(null, film.length).write(new ByteArrayInputStream(film), closed, n -> true);
        for (boolean sealed : new boolean[] {true, false}) {
            File f = new File(context.getFilesDir(), sealed ? "button.novex.mp4" : "button.mp4");
            Files.write(f.toPath(), sealed ? closed.toByteArray() : film);
            ActivityController<PlayerActivity> c = Robolectric.buildActivity(PlayerActivity.class, new Intent(Intent.ACTION_VIEW, Uri.fromFile(f))).setup();
            View button = c.get().findViewById(R.id.saveAudioBtn);
            Player p = ((PlayerView) c.get().findViewById(R.id.playerView)).getPlayer();
            p.pause();
            for (int i = 0; i < 500 && p.getCurrentTracks().isEmpty(); i++) {
                shadowOf(getMainLooper()).idleFor(Duration.ofMillis(10));
                Thread.sleep(5);
            }
            shadowOf(getMainLooper()).idle();
            assertFalse(p.getCurrentTracks().isEmpty());
            assertEquals(sealed ? View.INVISIBLE : View.VISIBLE, button.getVisibility());
            button.performClick();
            assertEquals(!sealed, Saver.busy());
            Saver.cancel();
            assertFalse(Saver.busy());
            c.pause().stop().destroy();
        }
    }

    @Test public void ordinary() throws Exception {
        Files.write(file.toPath(), film());
        byte[] made = jump();
        assertFalse(Sealed.is(made));
        assertArrayEquals("not made twice", made, jump());
    }

    @Test public void novexOnly() throws Exception {
        Sealed.appKey = new byte[32];
        for (String password : new String[] {null, "correct horse"}) {
            ByteArrayOutputStream closed = new ByteArrayOutputStream();
            Sealed.create(password, film().length).write(new ByteArrayInputStream(film()), closed, n -> true);
            Files.write(file.toPath(), closed.toByteArray());
            Files.write(new File(context.getCacheDir(), "seek_tmp9.mp4").toPath(), new byte[9]); // left by an app that was closed
            if (password != null) Sealed.unlock(context, uri, password); // typed in
            byte[] made = jump();
            assertTrue("encrypted, too", Sealed.is(made));
            assertThrows("only with the key of the video", Sealed.Refused.class, () -> Sealed.read(new ByteArrayInputStream(made), password));
            if (password != null) Sealed.unlock(context, uri, password);
            assertArrayEquals("not made twice", made, jump());
        }
    }
}
