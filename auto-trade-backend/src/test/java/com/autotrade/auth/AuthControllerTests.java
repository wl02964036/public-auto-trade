package com.autotrade.auth;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

/**
 * 登入流程整合測試。Google 的驗證用假的（MockitoBean）取代，其餘（資料庫、JWT、權限）都是真的。
 */
@SpringBootTest
class AuthControllerTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private GoogleIdTokenVerifier googleVerifier;

    @Autowired
    private LoginThrottle throttle;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbcTemplate.update("DELETE FROM app_user");
        throttle.reset();
    }

    private String login(String sub, String email) throws Exception {
        given(googleVerifier.verify(anyString())).willReturn(new GoogleUser(sub, email, "Test User", null));
        String body = mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"fake-google-token\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    @Test
    void newUserBecomesMember() throws Exception {
        String token = login("sub-member", "member@example.com");

        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("member@example.com"))
                .andExpect(jsonPath("$.role").value("MEMBER"));
    }

    @Test
    void adminEmailBecomesAdmin() throws Exception {
        String token = login("sub-admin", "Admin@Example.com");

        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.role").value("ADMIN"));
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void memberCannotUseAdminApi() throws Exception {
        String token = login("sub-member", "member@example.com");

        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidGoogleTokenIsRejected() throws Exception {
        given(googleVerifier.verify(anyString()))
                .willThrow(new InvalidGoogleTokenException("Google 登入憑證無效", null));

        mockMvc.perform(post("/api/auth/google")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"credential\":\"bad\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void meRequiresLogin() throws Exception {
        mockMvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void roleIsDecidedOnlyByAdminList() throws Exception {
        // 有人直接把資料庫改成 ADMIN，下次登入也會被改回 MEMBER
        login("sub-member", "member@example.com");
        jdbcTemplate.update("UPDATE app_user SET role = 'ADMIN' WHERE email = 'member@example.com'");
        String token = login("sub-member", "member@example.com");

        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.role").value("MEMBER"));
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void roleCannotBeChangedFromApi() throws Exception {
        String adminToken = login("sub-admin", "admin@example.com");
        mockMvc.perform(patch("/api/admin/users/1/role")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().is4xxClientError());
    }

    // ---------------------------------------------------------------- 帳號密碼

    private org.springframework.test.web.servlet.ResultActions register(String username, String password)
            throws Exception {
        return mockMvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    private org.springframework.test.web.servlet.ResultActions passwordLogin(String username, String password)
            throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"));
    }

    @Test
    void registerThenLoginWithPassword() throws Exception {
        register("Tester_01", "Str0ng-pass!").andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.username").value("tester_01"))
                .andExpect(jsonPath("$.user.hasPassword").value(true))
                .andExpect(jsonPath("$.user.googleLinked").value(false))
                .andExpect(jsonPath("$.user.role").value("MEMBER"));

        String body = passwordLogin("TESTER_01", "Str0ng-pass!").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");
        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.username").value("tester_01"))
                .andExpect(jsonPath("$.email").doesNotExist());

        register("tester_01", "An0ther-pass!").andExpect(status().isConflict());
    }

    @Test
    void weakPasswordsAndReservedNamesAreRejected() throws Exception {
        register("someone", "12345678").andExpect(status().isBadRequest());
        register("someone", "short").andExpect(status().isBadRequest());
        register("someone", "someone-is-me1").andExpect(status().isBadRequest());
        register("admin_tester", "Str0ng-pass!").andExpect(status().isBadRequest());
        register("ab", "Str0ng-pass!").andExpect(status().isBadRequest());
    }

    @Test
    void wrongPasswordAndUnknownUserLookTheSameAndFiveFailuresLockTheAccount() throws Exception {
        register("locky", "Str0ng-pass!").andExpect(status().isCreated());
        passwordLogin("nobody-here", "whatever-1").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("帳號或密碼錯誤"));
        for (int i = 0; i < 4; i++) {
            passwordLogin("locky", "wrong-pass-" + i).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.detail").value("帳號或密碼錯誤"));
        }
        passwordLogin("locky", "wrong-pass-5").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("嘗試次數過多，請 15 分鐘後再試"));
        // 鎖定期間就算密碼正確也不能登入
        passwordLogin("locky", "Str0ng-pass!").andExpect(status().isUnauthorized());
    }

    @Test
    void passwordOnlyAccountsAreNeverAdmin() throws Exception {
        String body = register("plain-user", "Str0ng-pass!").andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void googleAdminCanAddAPasswordAndStaysAdminWhenUsingIt() throws Exception {
        String googleToken = login("sub-admin", "admin@example.com");
        // 用 Google 登入的這次，建立密碼不需要「目前密碼」
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/me/password")
                        .header("Authorization", "Bearer " + googleToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"tester\",\"newPassword\":\"Str0ng-pass!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.hasPassword").value(true));

        String body = passwordLogin("tester", "Str0ng-pass!").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();
        String passwordToken = JsonPath.read(body, "$.token");

        // 用密碼登入時變更密碼，必須輸入目前密碼
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/me/password")
                        .header("Authorization", "Bearer " + passwordToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newPassword\":\"N3w-strong-pass\"}"))
                .andExpect(status().isBadRequest());

        // 解除 Google 後就不再是管理員
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/me/google")
                        .header("Authorization", "Bearer " + passwordToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("MEMBER"))
                .andExpect(jsonPath("$.user.googleLinked").value(false));
    }

    @Test
    void cannotRemoveTheLastLoginMethod() throws Exception {
        String googleToken = login("sub-only-google", "g@example.com");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/me/google")
                        .header("Authorization", "Bearer " + googleToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aGoogleAccountCanOnlyBeLinkedToOneUser() throws Exception {
        login("sub-taken", "taken@example.com");
        String body = register("linker", "Str0ng-pass!").andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");
        given(googleVerifier.verify(anyString())).willReturn(new GoogleUser("sub-taken", "taken@example.com", "T", null));
        mockMvc.perform(post("/api/me/google").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"x\"}"))
                .andExpect(status().isConflict());

        given(googleVerifier.verify(anyString())).willReturn(new GoogleUser("sub-new", "admin@example.com", "T", null));
        mockMvc.perform(post("/api/me/google").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.googleLinked").value(true))
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
    }

    @Test
    void aPasswordAccountCanBeMergedIntoTheGoogleAccountOfTheSamePerson() throws Exception {
        // 先註冊了帳號密碼，又另外用 Google（管理員）登入，變成兩個帳號
        login("sub-admin", "admin@example.com");
        String body = register("legacy_user", "Str0ng-pass!").andReturn().getResponse().getContentAsString();
        String passwordToken = JsonPath.read(body, "$.token");
        given(googleVerifier.verify(anyString())).willReturn(new GoogleUser("sub-admin", "admin@example.com", "V", null));

        // 沒確認合併：提示可以合併
        mockMvc.perform(post("/api/me/google").header("Authorization", "Bearer " + passwordToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"x\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MERGE_AVAILABLE"));

        // 確認合併：帳號密碼搬到 Google 那個帳號，原帳號刪除
        mockMvc.perform(post("/api/me/google").header("Authorization", "Bearer " + passwordToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"x\",\"merge\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.user.username").value("legacy_user"))
                .andExpect(jsonPath("$.user.googleLinked").value(true));
        org.assertj.core.api.Assertions.assertThat(
                jdbcTemplate.queryForObject("SELECT count(*) FROM app_user", Integer.class)).isEqualTo(1);

        passwordLogin("legacy_user", "Str0ng-pass!").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
    }

    @Test
    void theGoogleAccountCanAbsorbAnExistingPasswordAccount() throws Exception {
        register("old-account", "Str0ng-pass!").andExpect(status().isCreated());
        String googleToken = login("sub-admin", "admin@example.com");
        mockMvc.perform(post("/api/me/merge").header("Authorization", "Bearer " + googleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"old-account\",\"password\":\"wrong-pass-1\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/me/merge").header("Authorization", "Bearer " + googleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"old-account\",\"password\":\"Str0ng-pass!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("old-account"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
        org.assertj.core.api.Assertions.assertThat(
                jdbcTemplate.queryForObject("SELECT count(*) FROM app_user", Integer.class)).isEqualTo(1);
    }
}
