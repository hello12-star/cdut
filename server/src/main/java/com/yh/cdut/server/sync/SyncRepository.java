package com.yh.cdut.server.sync;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.sync.dto.CourseDto;
import com.yh.cdut.server.sync.dto.EventDto;
import com.yh.cdut.server.sync.dto.ExamDto;
import com.yh.cdut.server.sync.dto.PrefsDto;
import com.yh.cdut.server.sync.dto.SyncPayload;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class SyncRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public SyncRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StateRow(int version, String updatedAt) {
    }

    public void ensureState(long userId) {
        jdbc.update("INSERT OR IGNORE INTO sync_state(user_id, version, updated_at) VALUES (?, 0, ?)",
                userId, java.time.Instant.now().toString());
    }

    public Optional<StateRow> state(long userId) {
        List<StateRow> rows = jdbc.query(
                "SELECT version, updated_at FROM sync_state WHERE user_id = ?",
                (rs, i) -> new StateRow(rs.getInt("version"), rs.getString("updated_at")),
                userId);
        return rows.stream().findFirst();
    }

    /** 乐观锁：只有当前版本等于 expected 才递增，返回受影响行数 */
    public int bumpVersion(long userId, int expected, int next, String now) {
        return jdbc.update(
                "UPDATE sync_state SET version = ?, updated_at = ? WHERE user_id = ? AND version = ?",
                next, now, userId, expected);
    }

    public SyncPayload loadPayload(long userId) {
        List<CourseDto> courses = jdbc.query(
                "SELECT * FROM courses WHERE user_id = ? ORDER BY day_of_week, start_section, id",
                courseMapper(), userId);
        List<EventDto> events = jdbc.query(
                "SELECT * FROM custom_events WHERE user_id = ? ORDER BY date, sync_id",
                eventMapper(), userId);
        List<ExamDto> exams = jdbc.query(
                "SELECT * FROM exams WHERE user_id = ? ORDER BY exam_date, id",
                (rs, i) -> new ExamDto(rs.getString("course"), rs.getString("exam_date"),
                        rs.getString("time_range"), rs.getString("room")),
                userId);
        PrefsDto prefs = loadPrefs(userId).orElse(PrefsDto.defaults());
        return new SyncPayload(prefs.termStartMonday(), courses, events, exams, prefs);
    }

    public Optional<PrefsDto> loadPrefs(long userId) {
        List<PrefsDto> rows = jdbc.query(
                "SELECT * FROM user_prefs WHERE user_id = ?",
                (rs, i) -> new PrefsDto(
                        rs.getString("theme_mode"),
                        rs.getInt("show_weekend") == 1,
                        rs.getInt("show_overdue") == 1,
                        rs.getInt("webview_dark") == 1,
                        rs.getString("query_order"),
                        rs.getDouble("course_alpha"),
                        rs.getDouble("course_text_scale"),
                        rs.getDouble("course_line_scale"),
                        rs.getInt("infinite_wheel") == 1,
                        rs.getInt("auto_refresh_login") == 1,
                        rs.getInt("colorful_courses") == 1,
                        rs.getString("term_start_monday"),
                        rs.getInt("reminder_enabled") == 1,
                        rs.getInt("reminder_hour"),
                        rs.getInt("reminder_minute")),
                userId);
        return rows.stream().findFirst();
    }

    /** 整包替换：旧数据先删干净，避免被删课程/日程在云端残留 */
    public void replaceAll(long userId, SyncPayload payload, String deviceId, String now) {
        jdbc.update("DELETE FROM courses WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM custom_events WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM exams WHERE user_id = ?", userId);

        List<CourseDto> courses = payload.courses();
        for (int i = 0; i < courses.size(); i++) {
            CourseDto c = courses.get(i);
            jdbc.update("INSERT INTO courses(user_id, name, room, teacher, day_of_week, "
                            + "start_section, section_count, start_week, end_week, week_parity, "
                            + "start_time, end_time, weeks_json, sort_order) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    userId, c.name(), nz(c.room()), nz(c.teacher()), c.dayOfWeek(),
                    c.startSection(), c.sectionCount(), c.startWeek(), c.endWeek(), c.weekParity(),
                    c.startTime(), c.endTime(), weeksJson(c.weeks()), i);
        }

        for (EventDto e : payload.events()) {
            jdbc.update("INSERT INTO custom_events(user_id, sync_id, title, date, end_date, "
                            + "start_time, end_time, note, type, remark, updated_at, deleted, "
                            + "client_device_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    userId, e.syncId(), e.title(), e.date(), nz(e.endDate()),
                    e.startTime(), e.endTime(), nz(e.note()), e.type(), nz(e.remark()),
                    e.updatedAt(), e.deleted() ? 1 : 0, nz(deviceId));
        }

        for (ExamDto x : payload.exams()) {
            jdbc.update("INSERT INTO exams(user_id, course, exam_date, time_range, room) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    userId, x.course(), x.date(), nz(x.timeRange()), nz(x.room()));
        }

        PrefsDto p = payload.prefs();
        jdbc.update("INSERT INTO user_prefs(user_id, theme_mode, show_weekend, show_overdue, "
                        + "webview_dark, query_order, course_alpha, course_text_scale, course_line_scale, "
                        + "infinite_wheel, auto_refresh_login, colorful_courses, term_start_monday, "
                        + "reminder_enabled, reminder_hour, reminder_minute, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(user_id) DO UPDATE SET "
                        + "theme_mode = excluded.theme_mode, show_weekend = excluded.show_weekend, "
                        + "show_overdue = excluded.show_overdue, webview_dark = excluded.webview_dark, "
                        + "query_order = excluded.query_order, course_alpha = excluded.course_alpha, "
                        + "course_text_scale = excluded.course_text_scale, "
                        + "course_line_scale = excluded.course_line_scale, "
                        + "infinite_wheel = excluded.infinite_wheel, "
                        + "auto_refresh_login = excluded.auto_refresh_login, "
                        + "colorful_courses = excluded.colorful_courses, "
                        + "term_start_monday = excluded.term_start_monday, "
                        + "reminder_enabled = excluded.reminder_enabled, "
                        + "reminder_hour = excluded.reminder_hour, "
                        + "reminder_minute = excluded.reminder_minute, "
                        + "updated_at = excluded.updated_at",
                userId, p.themeMode(), b(p.showWeekend()), b(p.showOverdue()),
                b(p.webViewDark()), nz(p.queryOrder()), p.courseAlpha(), p.courseTextScale(),
                p.courseLineScale(), b(p.infiniteWheel()), b(p.autoRefreshLogin()),
                b(p.colorfulCourses()), p.termStartMonday(), b(p.reminderEnabled()),
                p.reminderHour(), p.reminderMinute(), now);
    }

    public void insertLog(long userId, String deviceId, int version, int courses, int events,
                          int exams, String now) {
        jdbc.update("INSERT INTO sync_log(user_id, device_id, version, courses, events, exams, "
                        + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                userId, nz(deviceId), version, courses, events, exams, now);
    }

    public void upsertDevice(long userId, String deviceId, String deviceName, String now) {
        if (deviceId == null || deviceId.isBlank()) return;
        jdbc.update("INSERT INTO devices(id, user_id, name, last_seen_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT(id) DO UPDATE SET name = excluded.name, "
                        + "last_seen_at = excluded.last_seen_at "
                        + "WHERE devices.user_id = excluded.user_id",
                deviceId, userId, nz(deviceName), now, now);
    }

    private RowMapper<CourseDto> courseMapper() {
        return (rs, i) -> new CourseDto(
                rs.getString("name"),
                rs.getString("room"),
                rs.getString("teacher"),
                rs.getInt("day_of_week"),
                rs.getInt("start_section"),
                rs.getInt("section_count"),
                rs.getInt("start_week"),
                rs.getInt("end_week"),
                rs.getInt("week_parity"),
                rs.getString("start_time"),
                rs.getString("end_time"),
                parseWeeks(rs.getString("weeks_json")));
    }

    private RowMapper<EventDto> eventMapper() {
        return (rs, i) -> new EventDto(
                rs.getString("sync_id"),
                rs.getString("title"),
                rs.getString("date"),
                rs.getString("end_date"),
                rs.getString("start_time"),
                rs.getString("end_time"),
                rs.getString("note"),
                rs.getString("type"),
                rs.getString("remark"),
                rs.getLong("updated_at"),
                rs.getInt("deleted") == 1);
    }

    private String weeksJson(List<Integer> weeks) {
        try {
            return mapper.writeValueAsString(weeks == null ? List.of() : weeks);
        } catch (Exception e) {
            throw new IllegalStateException("周次序列化失败", e);
        }
    }

    private List<Integer> parseWeeks(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return mapper.readValue(raw, new TypeReference<List<Integer>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static int b(boolean value) {
        return value ? 1 : 0;
    }
}
