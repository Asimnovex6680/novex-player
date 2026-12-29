package com.asim.videoplayer;

import android.media.MediaCrypto;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import java.nio.ByteBuffer;
import java.util.concurrent.locks.LockSupport;

/** Media3's video renderer without three things that made videos stutter. Everything here runs on the playback thread. */
@OptIn(markerClass = UnstableApi.class)
class SteadyVideo extends MediaCodecVideoRenderer {
    private static final float USUAL_MOST = 60; // pictures per second
    /** The playback thread comes by every 10 ms, and a picture is due up to 22 ms before its own time (to be ready for the screen's next refresh). */
    static final long HOLD_US = 32_000;

    /** The surface shows a picture as soon as it gets it, not at the time that is written on it. See Picture. */
    volatile boolean showsAtOnce;

    private long shownUs = C.TIME_UNSET; // the picture handled last
    private long roundUs, waitedUs = C.TIME_UNSET; // when this round of the playback thread began, and the last one with a wait in it
    private long beforeUs = C.TIME_UNSET; // the last picture of the video before this one in the list

    SteadyVideo(Builder b) { super(b); }

    /**
     * Only mp4 files say how many pictures a second they have. For the others (mkv, webm, ts) the decoder was told nothing,
     * and may then run at the slow clock that is enough for 30. Never more than it says it can do: it could refuse to start.
     */
    @NonNull @Override protected MediaCodecAdapter.Configuration getMediaCodecConfiguration(@NonNull MediaCodecInfo codec, @NonNull Format f,
            @Nullable MediaCrypto crypto, float rate) {
        return super.getMediaCodecConfiguration(codec, f, crypto, f.frameRate > 0 || f.width <= 0 ? rate
                : rate(rate, codec.getMaxSupportedFrameRate(f.width, f.height)));
    }

    static float rate(float asked, float most) { return most > 0 ? Math.max(asked, Math.min(USUAL_MOST, most)) : asked; }

    @Override protected boolean processOutputBuffer(long positionUs, long elapsedRealtimeUs, @Nullable MediaCodecAdapter codec, @Nullable ByteBuffer data,
            int index, int flags, int samples, long timeUs, boolean decodeOnly, boolean last, @NonNull Format format) throws ExoPlaybackException {
        roundUs = elapsedRealtimeUs;
        if (showsAtOnce && !decodeOnly && getState() == STATE_STARTED) {
            long early = earlyUs(timeUs, positionUs, getPlaybackSpeed(), getClock().elapsedRealtime() * 1000 - elapsedRealtimeUs);
            // One wait each time round: the sound is fed by this thread too, and the buttons are heard by it.
            if (early > HOLD_US || early > 0 && waitedUs == roundUs) return false; // asked again soon
        }
        // When the next video of a list goes on with the same decoder, Media3 1.8 still knows the end of the one before, and takes
        // every picture for the last one. That one is never left out: after one slow moment the video ran behind its sound.
        // Fixed there in 1.9.
        return super.processOutputBuffer(positionUs, elapsedRealtimeUs, codec, data, index, flags, samples, timeUs, decodeOnly,
                last && getLastBufferInStreamPresentationTimeUs() > beforeUs, format);
    }

    @Override protected void onProcessedOutputBuffer(long timeUs) {
        shownUs = timeUs;
        super.onProcessedOutputBuffer(timeUs);
    }

    @Override protected void onProcessedStreamChange() {
        super.onProcessedStreamChange();
        beforeUs = shownUs;
    }

    @Override protected void onPositionReset(long positionUs, boolean joining) throws ExoPlaybackException {
        super.onPositionReset(positionUs, joining);
        shownUs = beforeUs = C.TIME_UNSET;
    }

    static long earlyUs(long timeUs, long positionUs, float speed, long sinceUs) { return (long) ((timeUs - positionUs) / speed) - sinceUs; }

    @Override protected void renderOutputBufferV21(@NonNull MediaCodecAdapter codec, int index, long timeUs, long releaseNs) {
        if (showsAtOnce) {
            long left = releaseNs - getClock().nanoTime();
            if (left > 0) {
                waitedUs = roundUs;
                sleep(Math.min(left, HOLD_US * 1000));
            }
        }
        super.renderOutputBufferV21(codec, index, timeUs, releaseNs);
    }

    void sleep(long ns) { LockSupport.parkNanos(ns); }
}
