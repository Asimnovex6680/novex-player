package com.asim.videoplayer;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import java.nio.ByteBuffer;

/**
 * Two changes to the sound itself, the same on every phone: the sound for the night (quiet voices louder, bangs softer)
 * and one side or a mix of both on both ears. Always in the path, so switching never interrupts the sound.
 */
@OptIn(markerClass = UnstableApi.class)
final class SoundShaper extends BaseAudioProcessor {
    static final int STEREO = 0, MONO = 1, LEFT = 2, RIGHT = 3, SWAPPED = 4;
    private static final int BLOCK = 32; // frames with one volume, less than a thousandth of a second

    volatile boolean night; // written by the screen, read by the playback thread
    volatile int ears = STEREO;

    private float loudest; // of the last moments, 0..1
    private float gain = 1;
    private float[] frames = new float[0];

    @Override protected AudioFormat onConfigure(AudioFormat in) {
        return in.encoding == C.ENCODING_PCM_16BIT ? in : AudioFormat.NOT_SET;
    }

    @Override protected void onFlush() {
        loudest = 0;
        gain = night ? nightGain(0.1f) : 1; // from somewhere in the middle: a bang right after a skip must not be too loud
    }

    @Override public void queueInput(ByteBuffer in) {
        int bytes = in.remaining();
        if (bytes == 0) return;
        ByteBuffer out = replaceOutputBuffer(bytes);
        int channels = inputAudioFormat.channelCount, ears = channels < 2 ? STEREO : this.ears;
        boolean night = this.night;
        if (ears == STEREO && !night && gain == 1) {
            out.put(in);
            out.flip();
            return;
        }
        int total = bytes / 2 / channels;
        if (frames.length < BLOCK * channels) frames = new float[BLOCK * channels];
        float slower = (float) Math.exp(-BLOCK / (0.4 * inputAudioFormat.sampleRate)); // the volume comes back in about half a second
        for (int done = 0; done < total; done += BLOCK) {
            int n = Math.min(BLOCK, total - done);
            float peak = 0;
            for (int f = 0; f < n; f++) {
                int at = f * channels;
                for (int c = 0; c < channels; c++) frames[at + c] = in.getShort() / 32768f;
                if (ears != STEREO) mix(frames, at, channels, ears);
                for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs(frames[at + c]));
            }
            loudest = Math.max(peak, loudest * slower);
            float to = night ? nightGain(loudest) : 1, step = (to - gain) / n;
            for (int f = 0; f < n; f++) {
                gain += step;
                for (int c = 0; c < channels; c++) {
                    out.putShort((short) Math.max(-32768, Math.min(32767, Math.round(frames[f * channels + c] * gain * 32768f))));
                }
            }
            gain = to; // exactly, without the rounding of the steps
        }
        while (in.hasRemaining()) out.put(in.get()); // half a frame: never seen, but it must not be read again for ever
        out.flip();
    }

    /**
     * What sound of this loudness is multiplied by. From -30 dB on, every 10 dB more are only 4 dB more, and all of it is
     * 16 dB louder. Below -50 dB the help fades away: that is hiss, not speech.
     */
    static float nightGain(float level) {
        double db = 20 * Math.log10(Math.max(level, 1e-5));
        double up = db > -30 ? 16 - (db + 30) * 0.6 : db > -50 ? 16 : Math.max(0, 16 + (db + 50) * 0.8);
        return (float) Math.pow(10, up / 20);
    }

    /** One frame. Android's order is front left, front right, centre, bass, then the ones behind. */
    static void mix(float[] f, int at, int channels, int ears) {
        float l = f[at], r = f[at + 1];
        if (ears == SWAPPED) {
            f[at] = r;
            f[at + 1] = l;
            return;
        }
        float one = ears == LEFT ? l : ears == RIGHT ? r : (l + r) / 2;
        if (channels > 2) { // the voices are in the centre
            boolean centre = channels != 4;
            if (centre) one += f[at + 2] * 0.7f;
            int behind = channels >= 6 ? 4 : centre ? 3 : 2;
            for (int c = behind; c < channels; c++) one += f[at + c] * 0.35f;
            for (int c = 2; c < channels; c++) f[at + c] = 0;
        }
        f[at] = f[at + 1] = one;
    }
}
