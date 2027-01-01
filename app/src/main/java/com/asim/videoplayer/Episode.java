package com.asim.videoplayer;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Which episode of what, read from the name of a file: "Drama S01E05", "Drama - Episode 12 HD", "قسط 3", "Lecture 7", "02. Basics". */
final class Episode {
    private static final Episode NONE = new Episode("", -1);
    private static final Map<String, Episode> known = new ConcurrentHashMap<>(); // the library is sorted very often

    // Numbers that are no episodes: 1080p, x264, 2024, 4K, and the (1) of a second download
    private static final Pattern NOISE = Pattern.compile("\\.\\w{2,4}$|(?<!\\p{Nd})\\p{Nd}{3,4}p(?!\\p{L})|[xh][. ]?26[45]|(?<!\\p{Nd})(?:19|20)\\p{Nd}{2}(?!\\p{Nd})|mp[34]|(?<!\\p{Nd})[48]k(?!\\p{L})"
            + "|\\(\\p{Nd}+\\)|\\p{Nd}+ ?(?:kbps|fps|bit)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEASON = Pattern.compile("(?<![\\p{L}\\p{Nd}])(?:season[\\s._-]*|s)(\\p{Nd}{1,2})(?!\\p{Nd})", Pattern.CASE_INSENSITIVE);
    private static final String GAP = "(?:[\\s._#:-]|no|number|نمبر)*(\\p{Nd}{1,4})(?!\\p{Nd})";
    private static final Pattern[] WORDS = {
        Pattern.compile("(?<!\\p{L})(?:(?:episode|epi|eps|ep|qist|kist|قسط)" + GAP + "|e(\\p{Nd}{1,4})(?!\\p{Nd}))", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?<!\\p{L})(?:part|pt|lecture|lesson|chapter|class|day|حصہ)" + GAP, Pattern.CASE_INSENSITIVE)};
    private static final Pattern DIGITS = Pattern.compile("\\p{Nd}+");

    final String series;
    final int number; // with the season in front. -1: not an episode

    private Episode(String series, int number) {
        this.series = series;
        this.number = number;
    }

    static Episode of(String name) { return known.computeIfAbsent(name, Episode::read); }

    private static Episode read(String file) {
        String name = NOISE.matcher(file).replaceAll(" ");
        int at = -1, number = -1;
        for (Pattern p : WORDS) {
            Matcher m = p.matcher(name);
            if (at >= 0 || !m.find()) continue;
            at = m.start();
            number = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
        }
        if (at < 0) { // no word for it: then it has to be the only number. Names from cameras and recorders have more, or longer ones
            Matcher m = DIGITS.matcher(name);
            if (!m.find() || m.end() - m.start() > 3) return NONE;
            at = m.start();
            number = Integer.parseInt(m.group());
            if (m.find()) return NONE;
        }
        Matcher s = SEASON.matcher(name);
        if (s.find()) {
            number += 10_000 * Integer.parseInt(s.group(1));
            at = Math.min(at, s.start());
        }
        return new Episode(name.substring(0, at).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim(), number);
    }
}
