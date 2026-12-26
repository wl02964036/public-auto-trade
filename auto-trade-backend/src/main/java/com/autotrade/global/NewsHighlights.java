package com.autotrade.global;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 從大量英文新聞標題挑出「很多篇在報的同一件事」（2026-12 輝達延交季報、聽證會被雜訊淹沒之後加的）。
 * <p>
 * 做法：找最近兩天突然變多的關鍵字（跟之前兩週比），再把含有這些字的標題收成一件事。
 * 不比標題相似度：各家寫法差太多，同一件事湊不成一群。只看報導量，不判斷好壞。
 */
public final class NewsHighlights {

    /** symbol 是 "-" 代表大盤新聞 */
    public record Article(String time, String symbol, String source, String title, String url) {
    }

    /** 一件事：幾篇在報、關鍵字、最有代表性的幾則 */
    public record Event(int articles, List<String> keywords, List<Article> top) {
    }

    static final int MIN_MENTIONS = 5;
    static final double MIN_LIFT = 2.5;
    static final int TOP_ARTICLES = 3;

    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9\\-]+|\\d+-[a-z]");
    /** 投資教學、農場標題 */
    private static final Pattern NOISE = Pattern.compile("\\bshould you\\b|\\bbetter buy\\b|\\bcould (turn|make)\\b"
            + "|\\bmillionaire\\b|\\b\\d+ (\\w+ ){0,3}(stocks?|etfs?|reasons?)\\b|prediction:|\\bif you('d)? invested\\b"
            + "|\\binvestment in\\b.*\\b(worth|ago)\\b|\\bis it too late\\b|\\bto buy (now|and hold|in|hand)\\b"
            + "|\\b(a )?(stock )?buy(, sell,? or hold)?( right)? now\\b|\\bcramer\\b|\\bhistory says\\b|\\bforever\\b"
            + "|market (report|forecast|size)|global forecast", Pattern.CASE_INSENSITIVE);
    private static final Set<String> TRUSTED = Set.of("Reuters", "CNBC", "Bloomberg");

    /** 常見字、公司名（永遠很多，不代表有大事）與看不出是什麼事的字 */
    private static final Set<String> STOP = words("""
            a an the of to in on for and or is are was were be been as at by with from its it this that these those than
            then but not no you your we our he she his her they their them who what why how when where which will would
            could should can may might has have had do does did after before over under into out up down off about amid
            says say said here heres more most just now new still again vs per via if so all any some one two three get
            gets make makes stock stocks share shares market markets invest investor investors buy sell best top wall
            street today tonight week weeks month months year years day days report reports analyst analysts price prices
            target targets nasdaq inc corp company companies news watch know need better big biggest nyse nvidia nvda
            micron tsmc tsm taiwan semiconductor semiconductors asml intel intc applied materials amat lam research lrcx
            amd broadcom chip chips chipmaker artificial intelligence tech technology growth earnings revenue billion
            million trillion sales quarter forecast global manufacturing holding holdings fund etf etfs update sector
            reuters cnbc yahoo fall falls fell rise rises rose higher lower jump jumps drop drops sink sinks slide slides
            slip slips tumble tumbles gain gains surge surges soar soars plunge plunges rally rallies climb climbs
            monday tuesday wednesday thursday friday saturday sunday january february march april june july august
            september october november december outlook valuation rating ratings upgrade downgrade first next last long
            term time trade trades trading data center centers demand spending bull bear case run dividend return returns
            huge key really look looks like ahead back high low strong keep keeps good great right near won win wins take
            takes takeaway going goes went come comes eye eyes lead leads leading move moves end ends start starts set
            sets raise raises cut cuts face faces hit hits add adds see sees show shows tell tells give gives put puts
            while only much many every other another between through against during because despite chief ceo cfo
            opinion morning bid stock's power announce announces launch launches future futures world asia europe
            hold holds holder since christmas own owns bets bet favor favors picks pick loads bought buying selling
            """);

    private NewsHighlights() {
    }

    private static Set<String> words(String text) {
        Set<String> out = new HashSet<>();
        for (String w : text.strip().split("\\s+")) {
            out.add(stem(w));
        }
        return Set.copyOf(out);
    }

    private static String stem(String w) {
        return w.length() > 5 ? w.replaceAll("(ing|ed|es|s)$", "") : w;
    }

    public static boolean noise(String title) {
        return NOISE.matcher(title).find();
    }

    static Set<String> keywords(String title) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = WORD.matcher(title.toLowerCase(Locale.ROOT).replace('’', '\'').replaceAll("'s\\b", ""));
        while (m.find()) {
            String w = stem(m.group());
            if (w.length() >= 3 && !STOP.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    /** 去掉雜訊與重複標題（同一則會掛在好幾檔底下） */
    public static List<Article> clean(List<Article> list) {
        Set<String> seen = new HashSet<>();
        return list.stream().filter(a -> !noise(a.title()) && seen.add(a.title().toLowerCase(Locale.ROOT))).toList();
    }

    /**
     * @param recent   最近兩天的新聞
     * @param baseline 再之前約兩週的標題（拿來比「平常多常出現」）；太少時不挑，免得把平常的字當成大事
     */
    public static List<Event> pick(List<Article> recent, List<String> baseline, int limit) {
        List<Article> now = clean(recent);
        List<Set<String>> tokens = now.stream().map(a -> keywords(a.title())).toList();
        Map<String, Integer> count = count(tokens);
        Set<String> seen = new HashSet<>();
        List<Set<String>> old = baseline.stream().filter(t -> !noise(t) && seen.add(t.toLowerCase(Locale.ROOT)))
                .map(NewsHighlights::keywords).toList();
        if (now.isEmpty() || old.size() < 100) {
            return List.of();
        }
        Map<String, Integer> before = count(old);
        Map<String, Double> score = new HashMap<>();
        count.forEach((w, c) -> {
            double lift = ((double) c / now.size()) / ((before.getOrDefault(w, 0) + 1.0) / old.size());
            if (c >= MIN_MENTIONS && lift >= MIN_LIFT) {
                score.put(w, c * Math.log(lift));
            }
        });
        Map<String, Double> all = Map.copyOf(score);
        Set<Integer> left = new LinkedHashSet<>();
        for (int i = 0; i < now.size(); i++) {
            left.add(i);
        }
        List<Event> events = new ArrayList<>();
        while (!score.isEmpty() && events.size() < limit) {
            String main = score.keySet().stream().max(Comparator.<String>comparingDouble(w -> score.get(w)
                    * left.stream().filter(i -> tokens.get(i).contains(w)).count() / count.get(w))
                    .thenComparing(Comparator.reverseOrder())).orElseThrow();
            List<Integer> core = left.stream().filter(i -> tokens.get(i).contains(main)).toList();
            // 常跟主字一起出現的字，也算這件事的關鍵字
            Map<String, Integer> together = count(core.stream().map(tokens::get).toList());
            Set<String> related = together.entrySet().stream()
                    .filter(e -> !e.getKey().equals(main) && score.containsKey(e.getKey())
                            && e.getValue() >= Math.max(2, 0.3 * core.size())
                            && e.getValue() >= 0.4 * count.get(e.getKey()))
                    .map(Map.Entry::getKey).collect(Collectors.toSet());
            List<Integer> group = left.stream().filter(i -> tokens.get(i).contains(main)
                    || tokens.get(i).stream().filter(related::contains).count() >= 2).toList();
            score.remove(main);
            related.forEach(score::remove);
            if (group.size() < MIN_MENTIONS) {
                continue;
            }
            List<Article> top = group.stream()
                    .sorted(Comparator.comparingDouble(i -> -quality(now.get(i), tokens.get(i), all)))
                    .limit(TOP_ARTICLES).map(now::get).toList();
            List<String> words = new ArrayList<>(List.of(main));
            related.stream().sorted(Comparator.comparingDouble(w -> -all.get(w))).limit(4).forEach(words::add);
            events.add(new Event(group.size(), words, top));
            left.removeAll(new HashSet<>(group));
        }
        return events;
    }

    private static double quality(Article a, Set<String> tokens, Map<String, Double> score) {
        double sum = tokens.stream().mapToDouble(w -> score.getOrDefault(w, 0.0)).sum();
        return sum / (Math.sqrt(tokens.size()) + 1) * (TRUSTED.contains(a.source()) ? 1.5 : 1);
    }

    private static Map<String, Integer> count(List<Set<String>> tokens) {
        Map<String, Integer> out = new HashMap<>();
        tokens.forEach(t -> t.forEach(w -> out.merge(w, 1, Integer::sum)));
        return out;
    }
}
