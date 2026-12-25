package com.autotrade.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * 需要真的 PostgreSQL：CI 會用 GitHub Actions 的 postgres 服務容器。
 */
@SpringBootTest
class DatabaseHealthControllerTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void adminCanCheckDatabase() throws Exception {
        mockMvc.perform(get("/api/health/db").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value(Matchers.startsWith("PostgreSQL")));
    }

    @Test
    void guestCannotCheckDatabase() throws Exception {
        mockMvc.perform(get("/api/health/db")).andExpect(status().isUnauthorized());
    }

    @Test
    void memberCannotCheckDatabase() throws Exception {
        mockMvc.perform(get("/api/health/db").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void flywayCreatedTables() {
        String value = jdbcTemplate.queryForObject(
                "SELECT setting_value FROM app_setting WHERE setting_key = 'schema.initialized'", String.class);
        assertThat(value).isEqualTo("true");
        Integer userTable = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_name = 'app_user'", Integer.class);
        assertThat(userTable).isEqualTo(1);
    }
}
