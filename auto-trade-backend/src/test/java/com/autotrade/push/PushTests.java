package com.autotrade.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.push.PushRepository.Outbox;
import com.autotrade.push.PushRepository.Preferences;

/** 推播：訂閱網址限制、收件人與偏好、通知規則（需要 PostgreSQL，CI 會提供） */
@SpringBootTest(properties = "app.push.sender=false")
class PushTests {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry r) throws Exception {
        KeyPair k = WebPushCrypto.generate();
        String pub = WebPushCrypto.b64(WebPushCrypto.encode((ECPublicKey) k.getPublic()));
        String priv = WebPushCrypto.b64(WebPushCrypto.encodePrivate((ECPrivateKey) k.getPrivate()));
        r.add("app.push.vapid-public-key", () -> pub);
        r.add("app.push.vapid-private-key", () -> priv);
    }

    @Autowired
    private PushRepository repository;
    @Autowired
    private Notifier notifier;
    @Autowired
    private JdbcTemplate jdbc;

    private long admin;
    private long member;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM push_outbox");
        jdbc.update("DELETE FROM app_user WHERE username IN ('push-admin', 'push-member')");
        admin = jdbc.queryForObject(
                "INSERT INTO app_user (username, password_hash, role) VALUES ('push-admin', 'x', 'ADMIN') RETURNING id",
                Long.class);
        member = jdbc.queryForObject(
                "INSERT INTO app_user (username, password_hash, role) VALUES ('push-member', 'x', 'MEMBER') RETURNING id",
                Long.class);
        repository.saveSubscription(admin, "https://fcm.googleapis.com/fcm/send/admin", "p", "a", "Chrome");
        repository.saveSubscription(member, "https://web.push.apple.com/member", "p", "a", "iPhone");
    }

    @Test
    void onlyKnownPushServicesAreAccepted() {
        PushController.checkEndpoint("https://fcm.googleapis.com/fcm/send/x");
        PushController.checkEndpoint("https://web.push.apple.com/abc");
        assertThatThrownBy(() -> PushController.checkEndpoint("https://evil.example.com/x"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PushController.checkEndpoint("http://fcm.googleapis.com/x"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PushController.checkEndpoint("https://fcm.googleapis.com.evil.com/x"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void jobNotificationsGoToAdminsAndRespectPreferences() {
        notifier.jobFinished("每日盤後行情", false, true, "完成");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_outbox", Integer.class)).isZero();

        notifier.jobFinished("每日盤後行情", false, false, "失敗：HTTP 402");
        Outbox o = repository.pending(10, 3).get(0);
        assertThat(o.title()).isEqualTo("✗ 每日盤後行情 失敗");
        assertThat(repository.recipients(o)).extracting(PushRepository.Subscription::userId).containsExactly(admin);

        repository.savePreferences(admin, new Preferences(true, false, true, true));
        assertThat(repository.recipients(o)).isEmpty();
    }

    @Test
    void siteUpdatesGoToEveryoneAndTestsOnlyToYourself() {
        repository.enqueue("SITE_UPDATE", "ALL", null, "網站更新", "", "");
        notifier.test(member);
        var list = repository.pending(10, 3);
        assertThat(repository.recipients(list.get(0))).hasSize(2);
        assertThat(repository.recipients(list.get(1))).extracting(PushRepository.Subscription::userId)
                .containsExactly(member);
    }

    @Test
    void payloadOpensThePageInsideTheSite() {
        String json = new String(PushSender.payload(new Outbox(1, "AI_REPORT", "ADMINS", null, "AI 盤後報告", "標題",
                "picks", 0)), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(json).contains("\"title\":\"AI 盤後報告\"").contains("\"operation\":\"navigateLastFocusedOrOpen\"")
                .contains("\"url\":\"picks\"");
    }

    @Test
    void testNotificationsAreRateLimitedAndAdminAlertsGoFirst() {
        notifier.test(member);
        assertThat(repository.recentTest(member, 60)).isTrue();
        assertThat(repository.recentTest(admin, 60)).isFalse();
        notifier.jobFinished("每日盤後行情", false, false, "失敗");
        assertThat(repository.pending(10, 3).get(0).category()).isEqualTo("JOB_FAILED");
    }

    @Test
    void devicesPerUserAreCapped() {
        for (int i = 0; i < 12; i++) {
            if (repository.subscriptionCount(member) >= PushController.MAX_DEVICES) {
                repository.deleteOldestSubscription(member);
            }
            repository.saveSubscription(member, "https://fcm.googleapis.com/fcm/send/m" + i, "p", "a", "d");
        }
        assertThat(repository.subscriptionCount(member)).isEqualTo(PushController.MAX_DEVICES);
    }
}
