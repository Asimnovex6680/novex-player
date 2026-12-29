package com.asim.videoplayer;

import java.util.Locale;

/** Small pure helpers, kept free of Android classes so they can be unit tested. */
final class Util {
    private Util() {}

    static String time(long ms) {
        long s = Math.max(0, ms) / 1000, h = s / 3600, m = (s % 3600) / 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s % 60)
                : String.format(Locale.US, "%02d:%02d", m, s % 60);
    }

    static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.1f MB", bytes / (double) (1L << 20));
        return (bytes >> 10) + " KB";
    }

    static String speed(float v) {
        String s = String.format(Locale.US, "%.2f", v);
        return s.replaceAll("\\.?0+$", "") + "x";
    }

    static String delay(long ms) { return String.format(Locale.US, ms % 100 == 0 ? "%+.1f s" : "%+.2f s", ms / 1000f); }

    /** With the thousandths, for single pictures. */
    static String exactTime(long ms) { return time(ms) + String.format(Locale.US, ".%03d", Math.max(0, ms) % 1000); }

    /** "1:23:45", "12:30", or only minutes: "5". In ms, or -1 when it is not a time. */
    static long parseTime(String s) {
        String[] p = s.trim().split("[:. ]+");
        if (p.length == 0 || p.length > 3) return -1;
        long sum = 0;
        try {
            for (String x : p) {
                int n = Integer.parseInt(x);
                if (n < 0 || n > 99_999) return -1;
                sum = sum * 60 + n;
            }
        } catch (NumberFormatException e) {
            return -1;
        }
        return (p.length == 1 ? sum * 60 : sum) * 1000;
    }

    /** The start of a file name for something made from this video. */
    static String fileName(String title) {
        String s = title.replaceAll("\\.[A-Za-z0-9]{2,4}$", "").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (s.length() > 70) s = s.substring(0, Character.isHighSurrogate(s.charAt(69)) ? 69 : 70).trim(); // Android allows 255 bytes, a Hindi letter takes 3
        return s.isEmpty() ? "Video" : s;
    }

    /** Names the way people count: "Ep 2" before "Ep 10". */
    static int compareNames(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char x = a.charAt(i), y = b.charAt(j);
            if (digit(x) && digit(y)) {
                int i2 = i, j2 = j;
                while (i2 < a.length() && digit(a.charAt(i2))) i2++;
                while (j2 < b.length() && digit(b.charAt(j2))) j2++;
                int c = new java.math.BigInteger(a.substring(i, i2)).compareTo(new java.math.BigInteger(b.substring(j, j2)));
                if (c != 0) return c;
                i = i2;
                j = j2;
            } else {
                int c = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (c != 0) return c;
                i++;
                j++;
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    /** 0-9 only. Urdu and Arabic digits sort as letters: mixed in, the order would contradict itself and the sort crash. */
    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    /** The type of a stream when the sender names one that matters, else null: the player finds out by itself. */
    static String streamMime(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.US);
        return t.contains("mpegurl") ? "application/x-mpegURL" : t.contains("dash+xml") ? "application/dash+xml" : null;
    }

    /** Puts a link on top of the list of used ones (one per line), at most ten. */
    static String remember(String links, String link) {
        StringBuilder b = new StringBuilder(link);
        int n = 1;
        for (String l : links.split("\n")) {
            if (l.isEmpty() || l.equals(link) || n >= 10) continue;
            b.append('\n').append(l);
            n++;
        }
        return b.toString();
    }

    static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    static long clamp(long v, long lo, long hi) { return Math.max(lo, Math.min(hi, v)); }

    /**
     * Where to continue a video. Nothing for the first 5 seconds, and from the start again when only
     * the last 5% (at most 15 seconds) was left.
     */
    static long resumeFrom(long pos, long dur) {
        if (pos < 5000 || dur <= 0) return 0;
        return pos > dur - Math.min(15000, dur / 20) ? 0 : pos;
    }

    /** Mime type of a subtitle file from its name, or null when it is not a subtitle we can read. */
    static String subtitleMime(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".srt")) return "application/x-subrip";
        if (n.endsWith(".vtt")) return "text/vtt";
        if (n.endsWith(".ass") || n.endsWith(".ssa")) return "text/x-ssa";
        if (n.endsWith(".ttml") || n.endsWith(".dfxp") || n.endsWith(".xml")) return "application/ttml+xml";
        return null;
    }
}
