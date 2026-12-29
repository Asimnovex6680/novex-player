package com.asim.videoplayer;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererConfiguration;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;

/** Subtitles later (positive delay) or earlier: the subtitle renderer is told another time than the video. */
@OptIn(markerClass = UnstableApi.class)
final class DelayedText extends ForwardingRenderer {
    volatile long delayUs; // written by the screen, read by the playback thread

    DelayedText(Renderer text) { super(text); }

    private int catchUp; // after a seek there may be many lines to read, and Media3 reads one per call

    @Override public void enable(@NonNull RendererConfiguration c, @NonNull Format[] f, @NonNull SampleStream s, long positionUs, boolean joining,
            boolean start, long startUs, long offsetUs, @NonNull MediaSource.MediaPeriodId id) throws ExoPlaybackException {
        catchUp = 50;
        super.enable(c, f, s, positionUs - delayUs, joining, start, startUs - delayUs, offsetUs, id);
    }

    @Override public void resetPosition(long positionUs) throws ExoPlaybackException {
        catchUp = 50;
        super.resetPosition(positionUs - delayUs);
    }

    @Override public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
        long at = positionUs - delayUs;
        int times = catchUp > 0 ? 20 : 1;
        if (catchUp > 0) catchUp--;
        for (int i = 0; i < times; i++) super.render(at, elapsedRealtimeUs);
    }

    /** The end of a video never waits for subtitles that are still to come. */
    @Override public boolean isEnded() { return super.isEnded() || isCurrentStreamFinal(); }
}
