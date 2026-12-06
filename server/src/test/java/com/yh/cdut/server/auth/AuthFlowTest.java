package com.yh.cdut.server.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.support.TestDb;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        TestDb.use(registry);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper om;

    @Autowired
    JdbcTemplate jdbc;

    private String body(String studentId, String password, String invite) throws Exception {
        return om.writeValueAsString(Map.of(
                "studentId", studentId,
                "password", password,
                "nickname", "测试",
                "inviteCode", invite));
    }

    private JsonNode register(String studentId) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(studentId, "password123", "TEST-INVITE")))
                .andExpect(status().isCreated())
                .andReturn();
        return om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void registerPersistsHashedSecretsAndState() throws Exception {
        JsonNode res = register("2023000001");
        assertThat(res.path("user").path("studentId").asText()).isEqualTo("2023000001");
        assertThat(res.path("token").path("accessToken").asText()).isNotBlank();
        assertThat(res.path("token").path("refreshToken").asText()).hasSizeGreaterThan(40);

        String hash = jdbc.queryForObject(
                "SELECT password_hash FROM users WHERE student_id = ?", String.class, "2023000001");
        assertThat(hash).startsWith("$2");
        assertThat(hash).doesNotContain("password123");

        String rawRefresh = res.path("token").path("refreshToken").asText();
        String storedHash = jdbc.queryForObject(
                "SELECT token_hash FROM refresh_tokens WHERE user_id = "
                        + "(SELECT id FROM users WHERE student_id = ?)", String.class, "2023000001");
        assertThat(storedHash).isNotEqualTo(rawRefresh);
        assertThat(storedHash).hasSize(64);

        Integer version = jdbc.queryForObject(
                "SELECT version FROM sync_state WHERE user_id = "
                        + "(SELECT id FROM users WHERE student_id = ?)", Integer.class, "2023000001");
        assertThat(version).isZero();
        Integer prefs = jdbc.queryForObject(
                "SELECT COUNT(1) FROM user_prefs WHERE user_id = "
                        + "(SELECT id FROM users WHERE student_id = ?)", Integer.class, "2023000001");
        assertThat(prefs).isEqualTo(1);
    }

    @Test
    void duplicateStudentIdReturns409() throws Exception {
        register("2023000002");
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2023000002", "password123", "TEST-INVITE")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_EXISTS"));
    }

    @Test
    void wrongInviteCodeReturns403() throws Exception {
        mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("2023000003", "password123", "WRONG")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVALID_INVITE_CODE"));
    }

    @Test
    void loginPathsFollowSpec() throws Exception {
        register("2023000004");

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", "2023000004", "password", "password123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token.accessToken").isNotEmpty());

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", "2023000004", "password", "wrong-password"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", "2999999999", "password", "password123"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void refreshRotatesAndOldTokenDies() throws Exception {
        JsonNode reg = register("2023000005");
        String oldRefresh = reg.path("token").path("refreshToken").asText();

        MvcResult res = mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("refreshToken", oldRefresh))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode rotated = om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String newRefresh = rotated.path("token").path("refreshToken").asText();
        assertThat(newRefresh).isNotEqualTo(oldRefresh);

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("refreshToken", oldRefresh))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void logoutRevokesAndIsIdempotent() throws Exception {
        JsonNode reg = register("2023000006");
        String access = reg.path("token").path("accessToken").asText();
        String refresh = reg.path("token").path("refreshToken").asText();

        mvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("refreshToken", refresh))))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("refreshToken", refresh))))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of("refreshToken", refresh))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointRejectsMissingOrBadToken() throws Exception {
        mvc.perform(get("/api/v1/sync"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }
}
