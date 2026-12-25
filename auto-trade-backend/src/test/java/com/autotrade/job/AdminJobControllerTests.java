package com.autotrade.job;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.autotrade.collect.FakeFinmindConfig;

@SpringBootTest
@Import(FakeFinmindConfig.class)
class AdminJobControllerTests {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void listsAllJobsAndBackfillIsManualOnly() throws Exception {
        mockMvc.perform(get("/api/admin/jobs").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].key", Matchers.hasItems("daily-market", "history-backfill",
                        "monthly-revenue", "reference-data", "stock-news", "daily-price")))
                .andExpect(jsonPath("$[?(@.key == 'history-backfill')].cron").value(Matchers.contains("-")))
                .andExpect(jsonPath("$[?(@.key == 'history-backfill')].nextRunAt").value(Matchers.contains(Matchers.nullValue())))
                .andExpect(jsonPath("$[0].cronEditable").value(true));
    }

    @Test
    void invalidCronIsRejected() throws Exception {
        mockMvc.perform(patch("/api/admin/jobs/daily-market")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")).jwt(j -> j.claim("email", "a@b.c")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cron\":\"not a cron\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void membersCannotSeeJobs() throws Exception {
        mockMvc.perform(get("/api/admin/jobs").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void dataStatusIsAvailableToAdmin() throws Exception {
        mockMvc.perform(get("/api/admin/data-status").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(14))
                .andExpect(jsonPath("$[?(@.dataset == 'trading_day')].first_date").exists());
    }

    @Test
    void finmindStatusNeverExposesTheToken() throws Exception {
        // 測試環境沒有設定 token
        mockMvc.perform(get("/api/admin/finmind").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").doesNotExist());
        mockMvc.perform(get("/api/admin/finmind").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }
}
