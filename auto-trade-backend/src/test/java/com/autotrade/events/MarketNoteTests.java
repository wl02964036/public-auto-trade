package com.autotrade.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.collect.FakeFinmindConfig;

/** 市場大事：手動記、AI 查完存成待確認、確認後才進資料包（需要 PostgreSQL，CI 會提供） */
@SpringBootTest
@Import(FakeFinmindConfig.class)
@Transactional
class MarketNoteTests {

    @Autowired
    private MarketNoteService service;
    @Autowired
    private MarketNoteRepository repository;
    @Autowired
    private JdbcTemplate jdbc;

    private long admin;
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Taipei"));

    @BeforeEach
    void setUp() {
        admin = jdbc.queryForObject(
                "INSERT INTO app_user (google_sub, role) VALUES ('market-note-test', 'MEMBER') RETURNING id", Long.class);
    }

    @Test
    void manualNotesAreActiveAndGoIntoThePackWhileValid() {
        Map<String, Object> n = service.create(admin,
                new MarketNoteService.NoteInput(today.minusDays(1), " 國安基金宣布進場 ", null, null));
        assertThat(n.get("status")).isEqualTo("ACTIVE");
        assertThat(n.get("title")).isEqualTo("國安基金宣布進場");
        assertThat(n.get("validUntil")).isEqualTo(today.minusDays(1).plusDays(30).toString());
        // 未來 14 天內預定的事也帶；太遠的、過期的不帶
        service.create(admin, new MarketNoteService.NoteInput(today.plusDays(10), "預定的事", "細項", today.plusDays(20)));
        service.create(admin, new MarketNoteService.NoteInput(today.plusDays(20), "太遠的事", null, today.plusDays(30)));
        service.create(admin, new MarketNoteService.NoteInput(today.minusDays(40), "過期的事", null, today.minusDays(1)));
        assertThat(repository.forPack(admin, today)).extracting(m -> m.get("title"))
                .containsExactly("國安基金宣布進場", "預定的事");

        assertThatThrownBy(() -> service.create(admin, new MarketNoteService.NoteInput(today, "", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.create(admin,
                new MarketNoteService.NoteInput(today, "太長的有效期", null, today.plusDays(181))))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void aiResearchNeedsConfirmationBeforeTheReportsSeeIt() {
        long found = insertResearching("國安基金進場");
        long missing = insertResearching("不存在的事");
        long silent = insertResearching("AI 沒回覆的事");
        List<String> log = new ArrayList<>();
        int[] r = repository.saveResearch(Map.of("notes", List.of(
                Map.of("id", found, "found", true, "eventDate", today.toString(), "title", "國安基金宣布第 10 次進場護盤",
                        "detail", "授權視情況動用資金", "validUntil", today.plusDays(400).toString(),
                        "sources", List.of(Map.of("title", "中央社", "url", "https://www.cna.com.tw/a"),
                                Map.of("title", "壞的", "url", "javascript:alert(1)")),
                        "comment", ""),
                Map.of("id", missing, "found", false, "comment", "最近沒有這件事"))), log);
        assertThat(r).containsExactly(1, 2);

        Map<String, Object> f = service.get(admin, found);
        assertThat(f.get("status")).isEqualTo("PENDING");
        // 有效期最多 180 天；只收 https 來源
        assertThat(f.get("validUntil")).isEqualTo(today.plusDays(180).toString());
        assertThat((List<?>) f.get("sources")).hasSize(1);
        assertThat(service.get(admin, missing)).containsEntry("status", "FAILED").containsEntry("aiComment", "最近沒有這件事");
        assertThat(service.get(admin, silent).get("status")).isEqualTo("FAILED");
        // 待確認的不進資料包；確認後才進
        assertThat(repository.forPack(admin, today)).isEmpty();
        service.update(admin, found, new MarketNoteService.NoteInput(today, "國安基金進場護盤", "授權視情況動用資金",
                today.plusDays(30)), true);
        assertThat(service.get(admin, found).get("status")).isEqualTo("ACTIVE");
        assertThat(repository.forPack(admin, today)).extracting(m -> m.get("title")).containsExactly("國安基金進場護盤");

        service.delete(admin, found);
        assertThat(repository.forPack(admin, today)).isEmpty();
    }

    private long insertResearching(String query) {
        return jdbc.queryForObject(
                "INSERT INTO market_note (user_id, query, status) VALUES (?, ?, 'RESEARCHING') RETURNING id", Long.class,
                admin, query);
    }
}
