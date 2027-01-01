package com.asim.videoplayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Which episode of what, read from the name of a file: "Drama S01E05", "Drama - Episode 12 HD", "قسط 3", "Lecture 7", "02. Basics". */
final class Episode {
    private static final Map<String, Episode> known = new ConcurrentHashMap<>(); // the library is sorted very often

    // Numbers that are no episodes: 1080p, x264, 2024, 4K ...
    private static final Pattern NOISE = Pattern.compile("\\.(?:3g[p2]|(?!ep?\\d)[a-z]\\w{1,4})$|(?<!\\p{Nd})\\p{Nd}{3,4}p(?!\\p{L})|[xh][. ]?26[45]|(?<!\\p{Nd})(?:19|20)\\p{Nd}{2}(?!\\p{Nd})|mp[34]|(?<!\\p{Nd})[48]k(?!\\p{L})"
            + "|\\p{Nd}+ ?(?:kbps|fps|bit)", Pattern.CASE_INSENSITIVE);
    private static final Pattern AGAIN = Pattern.compile("\\(\\p{Nd}+\\)"); // the (1) of a second download
    private static final Pattern YEAR = Pattern.compile("(?:19|20)\\p{Nd}{2}");
    private static final Pattern SEASON = Pattern.compile("(?<![\\p{L}\\p{Nd}])(?:season[\\s._-]*|s)(\\p{Nd}{1,2})(?!\\p{Nd})", Pattern.CASE_INSENSITIVE);
    private static final String GAP = "(?:[\\s._#:-]|no|number|نمبر)*(\\p{Nd}{1,4})(?!\\p{Nd})";
    private static final Pattern[] WORDS = {
        Pattern.compile("(?<!\\p{L})(?:(?:episode|epi|eps|ep|qist|kist|قسط)" + GAP + "|e(\\p{Nd}{1,4})(?!\\p{Nd}))", Pattern.CASE_INSENSITIVE),
        Pattern.compile("(?<!\\p{L})(?:part|pt|lecture|lesson|chapter|class|day|حصہ)" + GAP, Pattern.CASE_INSENSITIVE)};
    private static final Pattern DIGITS = Pattern.compile("\\p{Nd}+");

    final String series;
    final int number; // with the season in front. -1: not an episode
    private final int[] numbers; // when it is not clear which one it is: "Drama 3 720", "videoplayback (3)". The other videos of the folder tell

    private Episode(String series, int number, int... numbers) {
        this.series = series;
        this.number = number;
        this.numbers = numbers;
    }

    static Episode of(String name) { return known.computeIfAbsent(name, Episode::read); }

    private static Episode read(String file) {
        String all = NOISE.matcher(file).replaceAll(" "), name = AGAIN.matcher(all).replaceAll(" ");
        int at = -1, number = -1;
        for (Pattern p : WORDS) {
            Matcher m = p.matcher(name);
            if (at >= 0 || !m.find()) continue;
            at = m.start();
            number = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
        }
        if (at < 0) { // no word for it: then it has to be the only number. Names from cameras and recorders have more, or longer ones
            Matcher m = DIGITS.matcher(name);
            if (!m.find() || m.end() - m.start() > 3) return unclear(file, all);
            at = m.start();
            number = Integer.parseInt(m.group());
            if (m.find()) return unclear(file, all);
        }
        Matcher s = SEASON.matcher(name);
        if (s.find()) {
            number += 10_000 * Integer.parseInt(s.group(1));
            at = Math.min(at, s.start());
        }
        return new Episode(plain(name.substring(0, at)), number);
    }

    private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}#]+", " ").trim(); }

    /** One or two short numbers. Names with a date or a long number come from cameras, recorders and chats: these stay in the order of their time. */
    private static Episode unclear(String file, String name) {
        List<Integer> n = new ArrayList<>();
        Matcher m = DIGITS.matcher(name);
        while (m.find()) n.add(m.end() - m.start() > 3 ? -1 : Integer.parseInt(m.group()));
        boolean no = n.isEmpty() || n.size() > 2 || n.contains(-1) || YEAR.matcher(file).find();
        return no ? new Episode("", -1) : new Episode(plain(DIGITS.matcher(name).replaceAll("#")), -1, n.stream().mapToInt(i -> i).toArray());
    }

    // ---------------------------------------------------------------- among other videos

    private static final class Series {
        final Set<String> words;
        final Map<Video, Integer> videos = new LinkedHashMap<>();
        final Set<Long> folders = new HashSet<>();
        final Set<Integer> numbers = new HashSet<>();

        Series(String name) { words = new HashSet<>(Arrays.asList(name.split(" "))); }

        void add(Video v, int number) {
            videos.put(v, number);
            folders.add(v.folderId);
            numbers.add(number);
        }
    }

    /** Puts the episodes of a series together, in the order of their numbers, where the first of them is now. The others stay. */
    static void sort(List<Video> videos) {
        Map<String, Series> series = new LinkedHashMap<>();
        Map<String, List<Video>> unclear = new LinkedHashMap<>();
        for (Video v : videos) {
            Episode e = of(v.name);
            // "3.mp4" says nothing about what it is of: only the folder does
            if (e.number >= 0) series.computeIfAbsent(e.series.isEmpty() ? "/" + v.folderId : e.series, k -> new Series(e.series)).add(v, e.number);
            else if (e.numbers.length > 0) unclear.computeIfAbsent(v.folderId + "/" + e.series, k -> new ArrayList<>()).add(v);
        }
        join(series.values());
        for (Map.Entry<String, List<Video>> u : unclear.entrySet()) { // the first number that is not the same in all of them
            int count = of(u.getValue().get(0).name).numbers.length;
            for (int i = 0; i < count; i++) {
                int at = i;
                if (u.getValue().stream().mapToInt(v -> of(v.name).numbers[at]).distinct().count() < 2) continue;
                Series s = new Series("");
                for (Video v : u.getValue()) s.add(v, of(v.name).numbers[at]);
                series.put("#" + u.getKey(), s);
                break;
            }
        }
        Map<Video, Series> where = new HashMap<>();
        for (Series s : series.values()) for (Video v : s.videos.keySet()) where.put(v, s);
        Set<Series> done = new HashSet<>();
        List<Video> out = new ArrayList<>();
        for (Video v : videos) {
            Series s = where.get(v);
            if (s == null) out.add(v);
            else if (done.add(s)) {
                List<Video> in = new ArrayList<>(s.videos.keySet());
                in.sort((a, b) -> {
                    int c = Integer.compare(s.videos.get(a), s.videos.get(b));
                    return c != 0 ? c : Util.compareNames(a.name, b.name);
                });
                out.addAll(in);
            }
        }
        for (int i = 0; i < out.size(); i++) videos.set(i, out.get(i));
    }

    /** "Drama Full Ep 1" and "ARY Drama Ep 2" belong to "Drama Ep 3": the same folder, more words, and no number twice, as "Drama" and "Drama Returns" would have. */
    private static void join(Collection<Series> all) {
        List<Series> short1st = new ArrayList<>(all);
        short1st.removeIf(s -> s.words.contains(""));
        short1st.sort((a, b) -> Integer.compare(a.words.size(), b.words.size()));
        Map<String, List<Series>> byWord = new HashMap<>(); // one word of each is enough to find it
        for (Series s : short1st) {
            Series to = null;
            for (String w : s.words) {
                for (Series x : byWord.getOrDefault(w, new ArrayList<>())) {
                    if (to == null && s.words.containsAll(x.words) && !Collections.disjoint(x.folders, s.folders) && Collections.disjoint(x.numbers, s.numbers)) to = x;
                }
            }
            if (to == null) {
                byWord.computeIfAbsent(s.words.iterator().next(), k -> new ArrayList<>()).add(s);
                continue;
            }
            for (Map.Entry<Video, Integer> v : s.videos.entrySet()) to.add(v.getKey(), v.getValue());
            s.videos.clear();
        }
    }
}
