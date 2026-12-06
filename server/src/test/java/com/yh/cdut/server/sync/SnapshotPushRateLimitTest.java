package com.yh.cdut.server.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.support.TestDb;
import com.yh.cdut.server.sync.dto.CourseDto;
import com.yh.cdut.server.sync.dto.EventDto;
import com.yh.cdut.server.sync.dto.ExamDto;
import com.yh.cdut.server.sync.dto.PrefsDto;
import com.yh.cdut.server.sync.dto.SyncPayload;
import com.yh.cdut.server.sync.dto.SyncPutRequest;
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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 规则：同一 device 在 60 秒内推送快照超过 10 次，第 11 次起返回 429，且不写库。 */
@SpringBootTest
@AutoConfigureMockMvc
class SnapshotPushRateLimitTest {

    private static final int LIMIT = 10;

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

    private JsonNode register(String studentId) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", studentId,
                                "password", "password123",
                                "nickname", "限流测试",
                                "inviteCode", "TEST-INVITE"))))
                .andExpect(status().isCreated())
                .andReturn();
        return om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static SyncPayload payload() {
        CourseDto course = new CourseDto("高等数学", "（宜）乙103", "李雪琳", 1, 1, 2,
                2, 19, 0, "08:00", "09:40", List.of(2, 3, 4, 5));
        EventDto event = new EventDto("6f1c2a9e0b7d4c3f8a51d2e3b4c5a6f7", "限流测试",
                "2026-11-30", "2026-11-30", "23:59", "23:59", "", "DEADLINE", "",
                1795443491000L, false);
        ExamDto exam = new ExamDto("大学物理", "2026-12-20", "09:00-11:00", "（宜）甲201");
        PrefsDto prefs = new PrefsDto("dark", true, false, false, "", 0.8, 1.0, 1.0,
                true, false, true, "2026-08-31", true, 22, 30);
        return new SyncPayload("2026-08-31", List.of(course), List.of(event),
                List.of(exam), prefs);
    }

    private org.springframework.test.web.servlet.ResultActions push(String token,
                                                                    SyncPutRequest req) throws Exception {
        return mvc.perform(put("/api/v1/sync")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(om.writeValueAsString(req)));
    }

    @Test
    void sameDeviceOverTenPushesWithinSixtySecondsReturns429() throws Exception {
        String sid = "2023300001";
        String token = register(sid).path("token").path("accessToken").asText();

        // 前 10 次推送都发生在几毫秒内，远小于 60 秒窗口，应当全部放行
        for (int baseVersion = 0; baseVersion < LIMIT; baseVersion++) {
            push(token, new SyncPutRequest(baseVersion, "dev-rate", "Pixel 8", sid, payload()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(baseVersion + 1));
        }
        assertThat(count("sync_log")).isEqualTo(LIMIT);

        // 第 11 次：同一 device，仍在 60 秒窗口内 → 429
        push(token, new SyncPutRequest(LIMIT, "dev-rate", "Pixel 8", sid, payload()))
                .andExpect(status().isTooManyRequests());

        // 被限流的推送不得写库
        assertThat(count("sync_log")).isEqualTo(LIMIT);
        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(LIMIT));
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(1) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
