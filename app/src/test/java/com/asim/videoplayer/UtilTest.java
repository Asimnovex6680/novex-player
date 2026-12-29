package com.asim.videoplayer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UtilTest {
    @Test public void time() {
        assertEquals("00:00", Util.time(-5));
        assertEquals("01:05", Util.time(65_999));
        assertEquals("2:00:01", Util.time(7_201_000));
    }

    @Test public void speed() {
        assertEquals("1x", Util.speed(1f));
        assertEquals("0.25x", Util.speed(0.25f));
        assertEquals("1.5x", Util.speed(1.5f));
    }

    @Test public void resume() {
        assertEquals(0, Util.resumeFrom(3000, 600_000));
        assertEquals(60_000, Util.resumeFrom(60_000, 600_000));
        assertEquals(0, Util.resumeFrom(590_000, 600_000)); // the last seconds
        assertEquals(50_000, Util.resumeFrom(50_000, 60_000));
        assertEquals(0, Util.resumeFrom(50_000, 0));
    }

    @Test public void names() {
        assertTrue(Util.compareNames("Ep 2", "ep 10") < 0);
        assertTrue(Util.compareNames("a", "ab") < 0);
        assertEquals(0, Util.compareNames("Film 01", "film 1"));
        assertEquals("+0.5 s", Util.delay(500));
        assertEquals("-1.0 s", Util.delay(-1000));
    }

    @Test public void namesWithUrduDigits() {
        // An order that contradicts itself makes Java's sort throw, and the library crash.
        String[] n = {"5", "a", "\u0663", "\u06f7", "12", "\u0627", "7b", "b7"};
        for (String x : n) for (String y : n) for (String z : n) {
            if (Util.compareNames(x, y) < 0 && Util.compareNames(y, z) < 0) assertTrue(x + y + z, Util.compareNames(x, z) < 0);
        }
    }

    @Test public void links() {
        assertEquals("b\na", Util.remember("a", "b"));
        assertEquals("a\nb", Util.remember("b\na", "a"));
        assertEquals("x", Util.remember("", "x"));
        assertEquals(10, Util.remember("1\n2\n3\n4\n5\n6\n7\n8\n9\n10", "x").split("\n").length);
        assertEquals("application/x-mpegURL", Util.streamMime("application/vnd.apple.mpegurl"));
        assertNull(Util.streamMime("video/*"));
    }

    @Test public void subtitleLetters() throws Exception {
        String urdu = "\u0633\u0644\u0627\u0645 \u062f\u0646\u06cc\u0627", french = "Voil\u00e0 le caf\u00e9";
        assertEquals(french, Subtitles.decode(french.getBytes("UTF-8")));
        assertEquals(french, Subtitles.decode(("\ufeff" + french).getBytes("UTF-8")));
        assertEquals(french, Subtitles.decode(french.getBytes("windows-1252")));
        assertEquals("\u0633\u0644\u0627\u0645", Subtitles.decode("\u0633\u0644\u0627\u0645".getBytes("windows-1256")));
        assertEquals(urdu, Subtitles.decode(urdu.getBytes("UTF-16")));
    }

    @Test public void subtitles() {
        assertEquals("application/x-subrip", Util.subtitleMime("Film.SRT"));
        assertNull(Util.subtitleMime("film.mp4"));
        assertNull(Util.subtitleMime(null));
    }

    @Test public void typedTimes() {
        assertEquals(5 * 60_000, Util.parseTime("5"));
        assertEquals(750_000, Util.parseTime(" 12:30 "));
        assertEquals(750_000, Util.parseTime("12.30"));
        assertEquals(5_025_000, Util.parseTime("1:23:45"));
        for (String bad : new String[] {"", " ", ":", "abc", "1:2:3:4", "-5", "12:", "99999999999", ":30"}) {
            long t = Util.parseTime(bad);
            assertEquals(bad, bad.equals("12:") ? 12 * 60_000 : -1, t);
        }
        assertEquals("01:05.040", Util.exactTime(65_040));
    }

    @Test public void delaysWithHalfSteps() {
        assertEquals("+0.1 s", Util.delay(100));
        assertEquals("-0.05 s", Util.delay(-50));
        assertEquals("+0.0 s", Util.delay(0));
    }

    @Test public void fileNames() {
        assertEquals("Ep 2", Util.fileName("Ep 2.mp4"));
        assertEquals("a_b_c", Util.fileName("a/b:c.mkv"));
        assertEquals("Video", Util.fileName(".mp4"));
        assertEquals("Mr. Bean", Util.fileName("Mr. Bean"));
        assertTrue(Util.fileName(new String(new char[300]).replace("\0", "\u0939")).getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 210);
        String faces = Util.fileName("x" + new String(new char[100]).replace("\0", "\ud83d\ude00"));
        assertFalse(Character.isHighSurrogate(faces.charAt(faces.length() - 1)));
    }
}
