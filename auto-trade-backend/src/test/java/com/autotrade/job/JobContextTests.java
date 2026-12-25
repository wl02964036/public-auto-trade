package com.autotrade.job;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JobContextTests {

    @Test
    void keepsTheBeginningAndTheEndOfLongLogs() {
        JobContext ctx = new JobContext(text -> {
        });
        for (int i = 1; i <= 1000; i++) {
            ctx.log("line " + i);
        }
        String text = ctx.text();
        assertThat(text).contains(" line 1\n").contains(" line 60\n").doesNotContain(" line 61\n");
        assertThat(text).contains("中間省略 700 行").contains(" line 761\n").endsWith(" line 1000");
    }
}
