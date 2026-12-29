package com.asim.videoplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.view.Surface;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import androidx.media3.test.utils.FakeClock;
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig;
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.function.Function;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Plays real files (3 seconds, 50 pictures a second) through the real renderer, with pretend decoders and a pretend clock: always the same result. */
@RunWith(RobolectricTestRunner.class)
public class SteadyVideoTest {
    @Rule public final ShadowMediaCodecConfig decoders = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs();

    private final Context context = ApplicationProvider.getApplicationContext();
    private volatile int pictures, mayNotBeLeftOut, shown, waits, mostWaits;
    private volatile long earliestUs, offMs;
    private volatile float rate, told;
    private FakeClock clock;

    /** Media3's own renderer, to see what it does without us. */
    private final class Plain extends MediaCodecVideoRenderer {
        Plain(Builder b) { super(b); }

        @Override protected boolean shouldDropOutputBuffer(long earlyUs, long nowUs, boolean last) {
            count(last);
            return super.shouldDropOutputBuffer(earlyUs, nowUs, last);
        }

        @Override protected boolean processOutputBuffer(long pos, long now, MediaCodecAdapter c, ByteBuffer d, int i, int f, int n, long us, boolean skip, boolean last,
                Format format) throws ExoPlaybackException {
            boolean done = super.processOutputBuffer(pos, now, c, d, i, f, n, us, skip, last, format);
            if (done && !skip && getState() == STATE_STARTED) earliestUs = Math.max(earliestUs, us - pos);
            return done;
        }
    }

    /** Ours, written down in the same way. */
    private final class Watched extends SteadyVideo {
        private long round;

        Watched(Builder b) { super(b); }

        @Override void sleep(long ns) {
            mostWaits = Math.max(mostWaits, ++waits);
            clock.advanceTime((ns + 999_999) / 1_000_000);
        }

        @Override protected void renderOutputBufferV21(MediaCodecAdapter codec, int index, long timeUs, long releaseNs) {
            super.renderOutputBufferV21(codec, index, timeUs, releaseNs);
            if (getState() != STATE_STARTED || shown++ == 0) return; // the first one is shown while the clock starts
            offMs = Math.max(offMs, Math.abs(clock.nanoTime() - releaseNs) / 1_000_000);
        }

        @Override protected boolean shouldDropOutputBuffer(long earlyUs, long nowUs, boolean last) {
            count(last);
            return super.shouldDropOutputBuffer(earlyUs, nowUs, last);
        }

        @Override protected boolean processOutputBuffer(long pos, long now, MediaCodecAdapter c, ByteBuffer d, int i, int f, int n, long us, boolean skip, boolean last,
                Format format) throws ExoPlaybackException {
            if (now != round) waits = 0;
            round = now;
            boolean done = super.processOutputBuffer(pos, now, c, d, i, f, n, us, skip, last, format);
            if (done && !skip && getState() == STATE_STARTED) earliestUs = Math.max(earliestUs, us - pos);
            return done;
        }

        @Override protected MediaCodecAdapter.Configuration getMediaCodecConfiguration(MediaCodecInfo codec, Format f, MediaCrypto crypto, float asked) {
            MediaCodecAdapter.Configuration c = super.getMediaCodecConfiguration(codec, f, crypto, asked);
            rate = f.frameRate;
            told = c.mediaFormat.containsKey(MediaFormat.KEY_OPERATING_RATE) ? c.mediaFormat.getFloat(MediaFormat.KEY_OPERATING_RATE) : 0;
            return c;
        }
    }

    private void count(boolean last) {
        pictures++;
        if (last) mayNotBeLeftOut++;
    }

    private void play(Function<MediaCodecVideoRenderer.Builder, Renderer> renderer, String... names) throws Exception {
        clock = new FakeClock(true);
        ExoPlayer p = new ExoPlayer.Builder(context, new DefaultRenderersFactory(context) {
            @Override protected void buildVideoRenderers(Context c, int mode, MediaCodecSelector s, boolean fallback, Handler h, VideoRendererEventListener l, long joining,
                    ArrayList<Renderer> out) {
                out.add(renderer.apply(new MediaCodecVideoRenderer.Builder(c).setCodecAdapterFactory(getCodecAdapterFactory()).setMediaCodecSelector(s).setEventHandler(h).setEventListener(l)));
            }
        }.forceDisableMediaCodecAsynchronousQueueing()).setClock(clock).build(); // a decoder with a thread of its own is not on that clock
        p.setVideoSurface(new Surface(new SurfaceTexture(1)));
        for (String n : names) {
            File f = new File(context.getFilesDir(), n);
            try (InputStream in = getClass().getResourceAsStream("/" + n)) {
                Files.copy(in, f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            p.addMediaItem(MediaItem.fromUri(Uri.fromFile(f)));
        }
        pictures = mayNotBeLeftOut = shown = waits = mostWaits = 0;
        earliestUs = offMs = 0;
        p.prepare();
        p.play();
        TestPlayerRunHelper.advance(p).untilState(Player.STATE_ENDED);
        p.release();
    }

    @Test public void latePicturesMayBeLeftOutInEveryVideoOfAList() throws Exception {
        play(Plain::new, "fast.mp4", "fast.mp4");
        assertTrue("when this fails Media3 has been repaired and the workaround can go: " + mayNotBeLeftOut + " of " + pictures, mayNotBeLeftOut > pictures / 4);

        play(Watched::new, "fast.mp4", "fast.mp4", "fast.mp4");
        assertTrue("" + pictures, pictures > 100);
        assertTrue(mayNotBeLeftOut + " of " + pictures, mayNotBeLeftOut < pictures / 10);
    }

    @Test public void picturesForTheOtherSurfaceComeAtTheirTime() throws Exception {
        play(Plain::new, "fast.mp4", "fast.mkv");
        assertTrue("Media3 gives them away much earlier: " + earliestUs, earliestUs > 45_000);

        play(b -> {
            Watched v = new Watched(b);
            v.showsAtOnce = true;
            return v;
        }, "fast.mp4", "fast.mkv");
        System.out.println("NUM shown " + shown + " earliest " + earliestUs + " off " + offMs + " waits " + mostWaits);
        assertTrue("all 300 come: " + shown, shown > 290);
        assertTrue("not earlier than " + earliestUs, earliestUs > 0 && earliestUs <= SteadyVideo.HOLD_US);
        assertTrue("ms beside its time: " + offMs, offMs <= 2);
        assertEquals("the sound is fed by the same thread: one wait each time round", 1, mostWaits);
    }

    @Test public void decoderIsToldTheRateOfFilesThatDoNotSayIt() throws Exception {
        play(Watched::new, "fast.mp4");
        assertEquals("the file says it", 50, rate, 0.5f);
        assertEquals(50, told, 0.5f);
        play(Watched::new, "fast.mkv");
        assertEquals("the file does not", Format.NO_VALUE, rate, 0);
        assertTrue("told " + told, told > 30 && told <= 60);
    }

    @Test public void rateIsNeverMoreThanTheDecoderCan() {
        assertEquals(60, SteadyVideo.rate(-1, 240), 0);
        assertEquals("a 4K decoder of a small phone", 30, SteadyVideo.rate(-1, 30), 0);
        assertEquals("it does not say", -1, SteadyVideo.rate(-1, C.RATE_UNSET), 0);
    }

    @Test public void howEarlyAPictureIs() {
        assertEquals(40_000, SteadyVideo.earlyUs(1_040_000, 1_000_000, 1, 0));
        assertEquals("twice as fast, and 5 ms ago", 15_000, SteadyVideo.earlyUs(1_040_000, 1_000_000, 2, 5000));
    }
}
