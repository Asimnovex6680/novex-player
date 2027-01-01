package com.asim.videoplayer;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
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
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;

/** A film without an index: the player cannot jump in it before it is repaired. */
@RunWith(RobolectricTestRunner.class)
public class SeekFixerTest {
    @Rule public final ShadowMediaCodecConfig decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs(); // without one the film is over at once

    private final Context context = ApplicationProvider.getApplicationContext();
    private final File file = new File(context.getFilesDir(), "film.mp4");
    private final Uri uri = Uri.fromFile(file);
    private final File copy = SeekFixer.copyFor(context, uri.toString());

    @Before public void before() {
        MediaCodecUtil.clearDecoderInfoCache(); // the tests before had none, and Media3 remembers that
        SeekFixer.muxer = new InAppMp4Muxer.Factory();
    }

    @After public void after() { SeekFixer.muxer = null; }

    private byte[] film() throws Exception { try (InputStream in = getClass().getResourceAsStream("/noindex.mp4")) { return in.readAllBytes(); } }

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
        byte[] made = Files.readAllBytes(copy.toPath());
        for (String s : context.getCacheDir().list()) assertFalse("nothing half done stays: " + s, s.startsWith("seek_tmp"));
        a.finish();
        c.pause().stop().destroy();
        return made;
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
