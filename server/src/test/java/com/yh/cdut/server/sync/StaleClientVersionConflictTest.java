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

/** 规则：推送快照时，客户端持有的版本号比服务端旧，必须返回 409，且不写库。 */
@SpringBootTest
@AutoConfigureMockMvc
class StaleClientVersionConflictTest {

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
                                "nickname", "旧版本冲突测试",
                                "inviteCode", "TEST-INVITE"))))
                .andExpect(status().isCreated())
                .andReturn();
        return om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static SyncPayload payload() {
        CourseDto course = new CourseDto("高等数学", "（宜）乙103", "李雪琳", 1, 1, 2,
                2, 19, 0, "08:00", "09:40", List.of(2, 3, 4, 5));
        EventDto event = new EventDto("6f1c2a9e0b7d4c3f8a51d2e3b4c5a6f7", "旧版本冲突测试",
                "2026-11-30", "2026-11-30", "23:59", "23:59", "", "DEADLINE", "",
                1795443491000L, false);
        ExamDto exam = new ExamDto("大学物理", "2026-12-20", "09:00-11:00", "（宜）甲201");
        PrefsDto prefs = new PrefsDto("dark", true, false, false, "", 0.8, 1.0, 1.0,
                true, false, true, "2026-08-31", true, 22, 30);
        return new SyncPayload("2026-08-31", List.of(course), List.of(event),
                List.of(exam), prefs);
    }

    private void pushOk(String token, SyncPutRequest req, int expectedVersion) throws Exception {
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(expectedVersion));
    }

    @Test
    void clientVersionOlderThanServerReturns409() throws Exception {
        String sid = "2023200001";
        String token = register(sid).path("token").path("accessToken").asText();

        // 先把服务端版本推到 2
        pushOk(token, new SyncPutRequest(0, "dev-a", "Pixel 8", sid, payload()), 1);
        pushOk(token, new SyncPutRequest(1, "dev-a", "Pixel 8", sid, payload()), 2);

        // 客户端还拿着 0 / 1，都比服务端的 2 旧
        for (int staleVersion : new int[]{0, 1}) {
            mvc.perform(put("/api/v1/sync")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(om.writeValueAsString(new SyncPutRequest(
                                    staleVersion, "dev-b", "Pixel 9", sid, payload()))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SYNC_VERSION_CONFLICT"))
                    .andExpect(jsonPath("$.details.version").value(2))
                    .andExpect(jsonPath("$.details.payload.courses[0].name").value("高等数学"));
        }

        // 冲突请求不得改库：版本、数据、同步日志都保持不变
        assertThat(count("sync_log")).isEqualTo(2);
        assertThat(count("devices")).isEqualTo(1);
        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.payload.courses[0].name").value("高等数学"));
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(1) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
