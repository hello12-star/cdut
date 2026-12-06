package com.yh.cdut.server.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.support.TestDb;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExpiredTokenTest {

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        TestDb.use(registry, Map.of("app.jwt.access-ttl-seconds", "-1"));
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper om;

    @Test
    void expiredAccessTokenReturnsTokenExpired() throws Exception {
        var res = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", "2023000020",
                                "password", "password123",
                                "nickname", "x",
                                "inviteCode", "TEST-INVITE"))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String token = json.path("token").path("accessToken").asText();

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_EXPIRED"));
    }
}
