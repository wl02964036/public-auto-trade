package com.autotrade.global;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.autotrade.global.NewsHighlights.Article;
import com.autotrade.global.NewsHighlights.Event;

/** 標題都是虛構的 */
class NewsHighlightsTests {

    private static final List<String> USUAL = IntStream.range(0, 150)
            .mapToObj(i -> "Memory supplier " + i + " discusses inventory and packaging plans").toList();

    private static Article a(String source, String title) {
        return new Article("2026-12-05 07:00", "NVDA", source, title, "https://example.com/" + title.hashCode());
    }

    private static List<Article> sample() {
        List<Article> list = new ArrayList<>(List.of(
                a("Yahoo", "Acme faces filing delay after senate hearing"),
                a("Yahoo", "Senate hearing puts Acme filing under scrutiny"),
                a("Reuters", "Senate hearing: Acme boss questioned on filing"),
                a("Yahoo", "What the senate hearing means for suppliers"),
                a("CNBC", "Acme slides as senate hearing begins"),
                a("Yahoo", "Senate hearing rattles suppliers"),
                a("Yahoo", "3 Stocks to buy now before the senate hearing")));
        for (int i = 0; i < 12; i++) {
            list.add(a("Yahoo", "Memory supplier discusses inventory and packaging number " + i));
        }
        return list;
    }

    @Test
    void findsTheStoryManyArticlesReport() {
        List<Event> events = NewsHighlights.pick(sample(), USUAL, 5);
        Event first = events.get(0);
        assertThat(first.keywords()).contains("senate");
        assertThat(first.articles()).isEqualTo(6); // 農場標題不算
        assertThat(first.top()).hasSize(3).extracting(Article::source).contains("Reuters");
        // 平常就很多的字不是大事
        assertThat(events).noneMatch(e -> e.keywords().contains("inventory"));
    }

    @Test
    void sameHeadlineUnderSeveralSymbolsCountsOnce() {
        List<Article> same = IntStream.range(0, 10).mapToObj(i -> a("Yahoo", "Senate hearing rattles suppliers")).toList();
        assertThat(NewsHighlights.clean(same)).hasSize(1);
        assertThat(NewsHighlights.pick(same, USUAL, 5)).isEmpty();
    }

    @Test
    void staysQuietWithoutEnoughHistory() {
        assertThat(NewsHighlights.pick(sample(), USUAL.subList(0, 50), 5)).isEmpty();
        assertThat(NewsHighlights.pick(List.of(), USUAL, 5)).isEmpty();
    }

    @Test
    void recognisesClickbait() {
        assertThat(NewsHighlights.noise("Should You Buy Acme Stock?")).isTrue();
        assertThat(NewsHighlights.noise("5 Best AI Stocks to Buy for 2027")).isTrue();
        assertThat(NewsHighlights.noise("Acme delays quarterly filing")).isFalse();
    }
}
