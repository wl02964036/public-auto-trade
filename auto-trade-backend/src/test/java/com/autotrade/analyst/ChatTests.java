package com.autotrade.analyst;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.job.JobContext;
import com.autotrade.job.JobService;

/** AI 對話：一次一題、每天上限、回答存回並推播、沒回答的標失敗（需要 PostgreSQL，CI 會提供） */
@SpringBootTest(properties = "app.push.sender=false")
class ChatTests {

    static final Path ANSWER;

    static {
        try {
            ANSWER = Files.createTempDirectory("chat").resolve("report.json");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void file(DynamicPropertyRegistry r) {
        r.add("app.analyst.file", ANSWER::toString);
    }

    @MockitoBean
    private JobService jobs;
    @Autowired
    private ChatService chat;
    @Autowired
    private AiChatJob job;
    @Autowired
    private JdbcTemplate jdbc;

    private long user;
    private final JobContext ctx = new JobContext(t -> {
    });

    @BeforeEach
    void setUp() throws Exception {
        Files.deleteIfExists(ANSWER);
        jdbc.update("DELETE FROM push_outbox");
        jdbc.update("DELETE FROM ai_question");
        jdbc.update("DELETE FROM app_user WHERE username = 'chat-admin'");
        user = jdbc.queryForObject(
                "INSERT INTO app_user (username, password_hash, role) VALUES ('chat-admin', 'x', 'ADMIN') RETURNING id",
                Long.class);
        when(jobs.runNow(eq(ChatService.JOB_KEY), any())).thenReturn(99L);
    }

    @Test
    void oneQuestionAtATimeAndAnswersArePushed() throws Exception {
        var q = chat.ask(user, null, "  6488 可以加碼嗎？ ");
        assertThat(q.get("question")).isEqualTo("6488 可以加碼嗎？");
        assertThatThrownBy(() -> chat.ask(user, null, "再問一題")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("上一題還在回答");

        long id = ((Number) q.get("id")).longValue();
        Files.writeString(ANSWER, "{\"answers\":[{\"id\":" + id + ",\"answer\":\"先不要加碼，等回到週 MA20。\"},"
                + "{\"id\":123456,\"answer\":\"不存在的題目\"}]}");
        job.run(ctx);
        assertThat(jdbc.queryForObject("SELECT status FROM ai_question WHERE id = ?", String.class, id))
                .isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT title FROM push_outbox", String.class)).isEqualTo("AI 回答了你的問題");
        assertThat(chat.history(user, 30)).hasSize(1);
    }

    @Test
    void missingAnswerFailsTheQuestion() {
        long id = ((Number) chat.ask(user, null, "今天大盤怎麼看").get("id")).longValue();
        assertThatThrownBy(() -> job.run(ctx)).hasMessageContaining("沒有產生回答");
        assertThat(jdbc.queryForObject("SELECT status FROM ai_question WHERE id = ?", String.class, id))
                .isEqualTo("FAILED");
    }

    @Test
    void dailyLimit() {
        for (int i = 0; i < ChatService.DAILY_LIMIT; i++) {
            jdbc.update("INSERT INTO ai_question (user_id, question, status) VALUES (?, 'q', 'DONE')", user);
        }
        assertThatThrownBy(() -> chat.ask(user, null, "第 21 題")).hasMessageContaining("今天已經問了");
    }
}
