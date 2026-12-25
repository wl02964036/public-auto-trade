package com.autotrade.collect;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 測試時用 FakeFinmindClient 取代真的 FinMind，不對外連線 */
@TestConfiguration
public class FakeFinmindConfig {

    @Bean
    @Primary
    FakeFinmindClient fakeFinmindClient() {
        return new FakeFinmindClient();
    }
}
