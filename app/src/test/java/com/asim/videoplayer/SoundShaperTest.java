package com.asim.videoplayer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessingPipeline;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import com.google.common.collect.ImmutableList;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;

public class SoundShaperTest {
    private static final int RATE = 48_000;

    private static SoundShaper shaper(int channels, boolean night, int ears) throws Exception {
        SoundShaper s = new SoundShaper();
        s.night = night;
        s.ears = ears;
        assertTrue(s.configure(new AudioProcessor.AudioFormat(RATE, channels, C.ENCODING_PCM_16BIT)).encoding == C.ENCODING_PCM_16BIT);
        s.flush();
        assertTrue("always in the path", s.isActive());
        return s;
    }

    private static short[] run(SoundShaper s, short... in) {
        ByteBuffer b = ByteBuffer.allocateDirect(in.length * 2).order(ByteOrder.nativeOrder());
        for (short x : in) b.putShort(x);
        b.flip();
        s.queueInput(b);
        assertEquals("all of it is read", 0, b.remaining());
        ByteBuffer o = s.getOutput();
        short[] out = new short[o.remaining() / 2];
        for (int i = 0; i < out.length; i++) out[i] = o.getShort();
        return out;
    }

    /** One second of a tone on both sides. */
    private static short[] tone(double level) {
        short[] t = new short[RATE * 2];
        for (int i = 0; i < RATE; i++) t[2 * i] = t[2 * i + 1] = (short) Math.round(Math.sin(i * 2 * Math.PI * 440 / RATE) * 32767 * level);
        return t;
    }

    /** The loudest value of the second half, in dB: the volume has settled there. */
    private static double db(short[] s) {
        int max = 1;
        for (int i = s.length / 2; i < s.length; i++) max = Math.max(max, Math.abs(s[i]));
        return 20 * Math.log10(max / 32768.0);
    }

    @Test public void normalSoundIsNotTouched() throws Exception {
        short[] in = {1, -1, 32767, -32768, 0, 5};
        assertArrayEquals(in, run(shaper(2, false, SoundShaper.STEREO), in));
        assertArrayEquals("one channel has no sides", new short[] {7, 8}, run(shaper(1, false, SoundShaper.MONO), (short) 7, (short) 8));
    }

    @Test public void sides() throws Exception {
        short[] in = {1000, 3000, -200, 400};
        assertArrayEquals(new short[] {2000, 2000, 100, 100}, run(shaper(2, false, SoundShaper.MONO), in));
        assertArrayEquals(new short[] {1000, 1000, -200, -200}, run(shaper(2, false, SoundShaper.LEFT), in));
        assertArrayEquals(new short[] {3000, 3000, 400, 400}, run(shaper(2, false, SoundShaper.RIGHT), in));
        assertArrayEquals(new short[] {3000, 1000, 400, -200}, run(shaper(2, false, SoundShaper.SWAPPED), in));
        // Loud on both sides must not turn over into the other sign.
        assertArrayEquals(new short[] {32767, 32767}, run(shaper(2, false, SoundShaper.MONO), (short) 32767, (short) 32767));
    }

    @Test public void cinemaSoundKeepsTheVoices() throws Exception {
        // front left, front right, centre, bass, back left, back right
        assertArrayEquals(new short[] {1000 + 7000, 8000, 0, 0, 0, 0},
                run(shaper(6, false, SoundShaper.MONO), (short) 1000, (short) 1000, (short) 10000, (short) 30000, (short) 0, (short) 0));
        assertArrayEquals("four speakers have no centre", new short[] {350 + 350, 700, 0, 0},
                run(shaper(4, false, SoundShaper.MONO), (short) 0, (short) 0, (short) 1000, (short) 1000));
    }

    @Test public void nightBringsQuietAndLoudTogether() throws Exception {
        double quiet = db(run(shaper(2, true, SoundShaper.STEREO), tone(0.01))), middle = db(run(shaper(2, true, SoundShaper.STEREO), tone(0.1))),
                loud = db(run(shaper(2, true, SoundShaper.STEREO), tone(1)));
        assertEquals("-40 dB is 16 dB louder", -24, quiet, 0.5);
        assertEquals("-20 dB is 10 dB louder", -10, middle, 0.5);
        assertEquals("the loudest is a little softer", -2, loud, 0.5);
        assertEquals("hiss stays hiss", 0, 20 * Math.log10(SoundShaper.nightGain(0.0002f)), 0.1);
    }

    @Test public void nightNeverTurnsOver() throws Exception {
        SoundShaper s = shaper(2, true, SoundShaper.STEREO);
        run(s, tone(0.01)); // turned up by now
        short[] bang = run(s, tone(1));
        for (int i = 2; i < 200; i += 2) assertTrue("jumped at " + i, Math.abs(bang[i] - bang[i - 2]) < 14_000); // a turned over value jumps by 65000
        assertTrue(db(bang) < -1.5);
    }

    @Test public void switchedOffItIsTheVideoAgain() throws Exception {
        SoundShaper s = shaper(2, true, SoundShaper.STEREO);
        run(s, tone(0.1));
        s.night = false;
        run(s, tone(0.1));
        short[] in = tone(0.1);
        assertArrayEquals(in, run(s, in));
    }

    /** The same row of processors as in the player: ours, then the one that skips silence. */
    private static int secondsLeft(boolean skip, boolean night, double level) throws Exception {
        SoundShaper s = new SoundShaper();
        s.night = night;
        DefaultAudioSink.DefaultAudioProcessorChain chain = new DefaultAudioSink.DefaultAudioProcessorChain(s);
        chain.applySkipSilenceEnabled(skip);
        AudioProcessingPipeline row = new AudioProcessingPipeline(ImmutableList.copyOf(chain.getAudioProcessors()));
        row.configure(new AudioProcessor.AudioFormat(RATE, 2, C.ENCODING_PCM_16BIT));
        row.flush();
        long bytes = 0;
        for (int second = 0; second < 32; second++) { // a tone, 30 seconds of nothing or of something quiet, a tone
            short[] t = tone(second == 0 || second == 31 ? 0.3 : level);
            ByteBuffer in = ByteBuffer.allocateDirect(t.length * 2).order(ByteOrder.nativeOrder());
            for (short x : t) in.putShort(x);
            in.flip();
            while (in.hasRemaining()) {
                row.queueInput(in);
                bytes += taken(row);
            }
        }
        row.queueEndOfStream();
        while (!row.isEnded()) bytes += taken(row);
        return Math.round(bytes / 4f / RATE);
    }

    private static int taken(AudioProcessingPipeline row) {
        ByteBuffer out = row.getOutput();
        int n = out.remaining();
        out.position(out.limit());
        return n;
    }

    @Test public void silenceIsSkippedBehindOurProcessor() throws Exception {
        assertEquals("off: nothing is lost", 32, secondsLeft(false, false, 0));
        assertEquals("30 seconds of silence become 2", 4, secondsLeft(true, false, 0), 1);
        assertEquals("speech stays", 32, secondsLeft(true, false, 0.1));
        assertEquals("the night sound does not make silence loud", 4, secondsLeft(true, true, 0), 1);
        assertEquals("with the night sound even whispering stays", 32, secondsLeft(true, true, 0.02));
    }
}
