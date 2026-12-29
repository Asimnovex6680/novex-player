package com.asim.videoplayer;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

/**
 * Sound later (+) or earlier (-) than the picture. The player's clock follows the sound, so the sound is left alone
 * and the clock is moved: a clock that is ahead shows later pictures to the same sound.
 */
@OptIn(markerClass = UnstableApi.class)
final class DelayedSound extends ForwardingAudioSink {
    volatile long delayUs;

    DelayedSound(AudioSink sink) { super(sink); }

    @Override public long getCurrentPositionUs(boolean sourceEnded) {
        long p = super.getCurrentPositionUs(sourceEnded);
        return p == CURRENT_POSITION_NOT_SET ? p : p + delayUs;
    }
}
