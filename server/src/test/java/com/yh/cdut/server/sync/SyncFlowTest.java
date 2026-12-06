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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SyncFlowTest {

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
        MvcResult res = mvc.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                                .post("/api/v1/auth/register")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(om.writeValueAsString(Map.of(
                                        "studentId", studentId,
                                        "password", "password123",
                                        "nickname", "同步测试",
                                        "inviteCode", "TEST-INVITE"))))
                .andExpect(status().isCreated())
                .andReturn();
        return om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static SyncPayload payload() {
        CourseDto course = new CourseDto("高等数学", "（宜）乙103", "李雪琳", 1, 1, 2,
                2, 19, 0, "08:00", "09:40", List.of(2, 3, 4, 5));
        EventDto event = new EventDto("6f1c2a9e0b7d4c3f8a51d2e3b4c5a6f7", "云同步测试",
                "2026-11-30", "2026-11-30", "23:59", "23:59", "", "DEADLINE", "",
                1795443491000L, false);
        ExamDto exam = new ExamDto("大学物理", "2026-12-20", "09:00-11:00", "（宜）甲201");
        PrefsDto prefs = new PrefsDto("dark", true, false, false, "", 0.8, 1.0, 1.0,
                true, false, true, "2026-08-31", true, 22, 30);
        return new SyncPayload("2026-08-31", List.of(course), List.of(event),
                List.of(exam), prefs);
    }

    @Test
    void emptyGetReturnsVersionZeroAndDefaults() throws Exception {
        JsonNode reg = register("2023100001");
        String token = reg.path("token").path("accessToken").asText();

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.payload.courses").isEmpty())
                .andExpect(jsonPath("$.payload.events").isEmpty())
                .andExpect(jsonPath("$.payload.exams").isEmpty())
                .andExpect(jsonPath("$.payload.termStartMonday").doesNotExist())
                .andExpect(jsonPath("$.payload.prefs.reminderHour").value(22))
                .andExpect(jsonPath("$.payload.prefs.reminderMinute").value(0));
    }

    @Test
    void putConflictAndRetry() throws Exception {
        String sid = "2023100002";
        JsonNode reg = register(sid);
        String token = reg.path("token").path("accessToken").asText();

        SyncPutRequest first = new SyncPutRequest(0, "dev-a", "Pixel 8", sid, payload());
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(first)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.payload.courses[0].name").value("高等数学"))
                .andExpect(jsonPath("$.payload.events[0].syncId")
                        .value("6f1c2a9e0b7d4c3f8a51d2e3b4c5a6f7"))
                .andExpect(jsonPath("$.payload.prefs.themeMode").value("dark"))
                .andExpect(jsonPath("$.payload.prefs.reminderMinute").value(30))
                .andExpect(jsonPath("$.payload.termStartMonday").value("2026-08-31"));

        assertThat(count("courses")).isEqualTo(1);
        assertThat(count("custom_events")).isEqualTo(1);
        assertThat(count("exams")).isEqualTo(1);
        assertThat(count("sync_log")).isEqualTo(1);
        assertThat(count("devices")).isEqualTo(1);

        // 同一个 baseVersion 再提交 → 409，且不写库
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(first)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SYNC_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.version").value(1))
                .andExpect(jsonPath("$.details.payload.courses[0].name").value("高等数学"));
        assertThat(count("courses")).isEqualTo(1);
        assertThat(count("sync_log")).isEqualTo(1);

        // 用服务端返回的 version 重发
        SyncPutRequest retry = new SyncPutRequest(1, "dev-b", "Pixel 9", sid,
                new SyncPayload("2026-08-31", List.of(), List.of(), List.of(),
                        PrefsDto.defaults()));
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(retry)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // 整包替换后旧数据不残留
        assertThat(count("courses")).isZero();
        assertThat(count("custom_events")).isZero();
        assertThat(count("exams")).isZero();
        assertThat(count("sync_log")).isEqualTo(2);
        assertThat(count("devices")).isEqualTo(2);
    }

    @Test
    void jwAccountMismatchForbidden() throws Exception {
        String sid = "2023100003";
        String token = register(sid).path("token").path("accessToken").asText();

        SyncPutRequest req = new SyncPutRequest(0, "dev-a", "Pixel", "2023999999", payload());
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(req)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("JW_ACCOUNT_MISMATCH"));

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void invalidPayloadRejectedAndVersionUnchanged() throws Exception {
        String sid = "2023100004";
        String token = register(sid).path("token").path("accessToken").asText();

        CourseDto bad = new CourseDto("坏数据", "", "", 9, 1, 2, 2, 19, 0,
                "08:00", "09:40", List.of(1));
        SyncPayload badPayload = new SyncPayload(null, List.of(bad), List.of(), List.of(),
                PrefsDto.defaults());
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(0, "dev-a", "Pixel", sid, badPayload))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        List<EventDto> tooMany = new ArrayList<>();
        for (int i = 0; i < 2001; i++) {
            tooMany.add(new EventDto("syncid" + String.format("%026d", i), "t",
                    "2026-11-30", "", "08:00", "09:00", "", "SCHEDULE", "", 0L, false));
        }
        SyncPayload huge = new SyncPayload(null, List.of(), tooMany, List.of(),
                PrefsDto.defaults());
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(0, "dev-a", "Pixel", sid, huge))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.payload.courses").isEmpty());
    }

    @Test
    void unknownPathReturnsNotFoundJson() throws Exception {
        String token = register("2023100005").path("token").path("accessToken").asText();
        mvc.perform(get("/api/v1/not-exists").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void usersAreIsolated() throws Exception {
        String sidA = "2023100006";
        String tokenA = register(sidA).path("token").path("accessToken").asText();
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(0, "dev-a", "Pixel", sidA, payload()))))
                .andExpect(status().isOk());

        String tokenB = register("2023100007").path("token").path("accessToken").asText();
        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + tokenB))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.payload.courses").isEmpty());
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(1) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
