package com.autotrade.job;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GithubDispatcherTests {

    @Test
    void repoSlashIsNotEncoded() {
        var p = new GithubProperties("t", "wl02964036/automated-trading-system", "collect.yml", "main");
        assertThat(GithubDispatcher.dispatchUri(p).toString()).isEqualTo(
                "https://api.github.com/repos/wl02964036/automated-trading-system/actions/workflows/collect.yml/dispatches");
    }
}
