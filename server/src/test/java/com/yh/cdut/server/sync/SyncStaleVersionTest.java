package com.yh.cdut.server.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.support.TestDb;
import com.yh.cdut.server.sync.dto.CourseDto;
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

/**
 * 规则：推送快照时，若客户端版本号（baseVersion）比服务器上的当前版本旧，
 * 服务端必须返回 409 SYNC_VERSION_CONFLICT，附带云端最新快照，且不写入任何数据。
 *
 * <p>独立测试类 + 独立临时库，避免与 {@link SyncFlowTest} 的行数断言互相影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
class SyncStaleVersionTest {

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

    private String register(String studentId) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(Map.of(
                                "studentId", studentId,
                                "password", "password123",
                                "nickname", "版本测试",
                                "inviteCode", "TEST-INVITE"))))
                .andExpect(status().isCreated())
                .andReturn();
        return om.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("token").path("accessToken").asText();
    }

    private static SyncPayload payloadWith(String courseName) {
        CourseDto course = new CourseDto(courseName, "（宜）乙103", "李雪琳", 1, 1, 2,
                2, 19, 0, "08:00", "09:40", List.of(2, 3, 4, 5));
        return new SyncPayload("2026-08-31", List.of(course), List.of(), List.of(),
                PrefsDto.defaults());
    }

    @Test
    void staleClientVersionReturnsConflictAndDoesNotWrite() throws Exception {
        String sid = "2023100101";
        String token = register(sid);

        // 云端推进到版本 2：先 base=0，再 base=1
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(0, "dev-a", "Pixel 8", sid, payloadWith("高等数学")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(1, "dev-b", "Pixel 9", sid, payloadWith("线性代数")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        // 客户端持有版本 0 的旧快照，比服务器上的版本 2 旧 → 必须 409，且带上云端最新快照
        mvc.perform(put("/api/v1/sync")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(om.writeValueAsString(
                                new SyncPutRequest(0, "dev-stale", "旧设备", sid, payloadWith("旧版本课程")))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SYNC_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.details.version").value(2))
                .andExpect(jsonPath("$.details.payload.courses[0].name").value("线性代数"));

        // 409 不能写库：版本仍是 2，云端仍是新快照，旧快照没有覆盖上来
        mvc.perform(get("/api/v1/sync").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.payload.courses[0].name").value("线性代数"));

        assertThat(count("courses")).isEqualTo(1);
        assertThat(count("sync_log")).isEqualTo(2);
        assertThat(count("devices")).isEqualTo(2);
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT COUNT(1) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
