package com.yh.cdut.server.sync;

import com.yh.cdut.server.common.ApiException;
import com.yh.cdut.server.sync.dto.CourseDto;
import com.yh.cdut.server.sync.dto.EventDto;
import com.yh.cdut.server.sync.dto.ExamDto;
import com.yh.cdut.server.sync.dto.PrefsDto;
import com.yh.cdut.server.sync.dto.SyncPayload;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 服务端不信任客户端字段：条数、格式、枚举范围全部校验，越界即 400。 */
public final class SyncValidator {

    public static final int MAX_COURSES = 500;
    public static final int MAX_EVENTS = 2000;
    public static final int MAX_EXAMS = 200;

    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern TIME = Pattern.compile("(?:[01]\\d|2[0-3]):[0-5]\\d");
    private static final Pattern SYNC_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");
    private static final Set<String> THEME_MODES = Set.of("system", "light", "dark");
    private static final Set<String> EVENT_TYPES = Set.of("SCHEDULE", "DEADLINE");

    private SyncValidator() {
    }

    public static void validate(SyncPayload payload) {
        if (payload == null) fail("payload 不能为空");
        if (payload.courses() == null || payload.events() == null
                || payload.exams() == null || payload.prefs() == null) {
            fail("payload 字段不完整");
        }
        validateDateOrNull(payload.termStartMonday(), "termStartMonday");

        List<CourseDto> courses = payload.courses();
        if (courses.size() > MAX_COURSES) fail("课程数量超过上限 " + MAX_COURSES);
        for (int i = 0; i < courses.size(); i++) {
            validateCourse(courses.get(i), i);
        }

        List<EventDto> events = payload.events();
        if (events.size() > MAX_EVENTS) fail("日程数量超过上限 " + MAX_EVENTS);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < events.size(); i++) {
            validateEvent(events.get(i), i);
            if (!ids.add(events.get(i).syncId())) fail("日程 syncId 重复：" + events.get(i).syncId());
        }

        List<ExamDto> exams = payload.exams();
        if (exams.size() > MAX_EXAMS) fail("考试数量超过上限 " + MAX_EXAMS);
        for (int i = 0; i < exams.size(); i++) {
            validateExam(exams.get(i), i);
        }

        validatePrefs(payload.prefs());
    }

    private static void validateCourse(CourseDto c, int i) {
        if (c == null) fail("courses[" + i + "] 不能为空");
        requireText(c.name(), 200, "courses[" + i + "].name");
        optionalText(c.room(), 200, "courses[" + i + "].room");
        optionalText(c.teacher(), 200, "courses[" + i + "].teacher");
        inRange(c.dayOfWeek(), 1, 7, "courses[" + i + "].dayOfWeek");
        inRange(c.startSection(), 1, 12, "courses[" + i + "].startSection");
        inRange(c.sectionCount(), 1, 12, "courses[" + i + "].sectionCount");
        inRange(c.startWeek(), 0, 60, "courses[" + i + "].startWeek");
        inRange(c.endWeek(), 0, 60, "courses[" + i + "].endWeek");
        inRange(c.weekParity(), 0, 2, "courses[" + i + "].weekParity");
        requireTime(c.startTime(), "courses[" + i + "].startTime");
        requireTime(c.endTime(), "courses[" + i + "].endTime");
        if (c.weeks() != null) {
            if (c.weeks().size() > 60) fail("courses[" + i + "].weeks 过多");
            for (Integer week : c.weeks()) {
                if (week == null || week < 1 || week > 60) {
                    fail("courses[" + i + "].weeks 取值必须在 1-60");
                }
            }
        }
    }

    private static void validateEvent(EventDto e, int i) {
        if (e == null) fail("events[" + i + "] 不能为空");
        if (e.syncId() == null || !SYNC_ID.matcher(e.syncId()).matches()) {
            fail("events[" + i + "].syncId 格式不正确");
        }
        requireText(e.title(), 200, "events[" + i + "].title");
        requireDate(e.date(), "events[" + i + "].date");
        if (e.endDate() != null && !e.endDate().isBlank()) {
            requireDate(e.endDate(), "events[" + i + "].endDate");
        }
        requireTime(e.startTime(), "events[" + i + "].startTime");
        requireTime(e.endTime(), "events[" + i + "].endTime");
        optionalText(e.note(), 2000, "events[" + i + "].note");
        optionalText(e.remark(), 2000, "events[" + i + "].remark");
        if (e.type() == null || !EVENT_TYPES.contains(e.type())) {
            fail("events[" + i + "].type 只能是 SCHEDULE 或 DEADLINE");
        }
        if (e.updatedAt() < 0) fail("events[" + i + "].updatedAt 不能为负");
    }

    private static void validateExam(ExamDto x, int i) {
        if (x == null) fail("exams[" + i + "] 不能为空");
        requireText(x.course(), 200, "exams[" + i + "].course");
        requireDate(x.date(), "exams[" + i + "].date");
        optionalText(x.timeRange(), 50, "exams[" + i + "].timeRange");
        optionalText(x.room(), 200, "exams[" + i + "].room");
    }

    private static void validatePrefs(PrefsDto p) {
        if (p.themeMode() == null || !THEME_MODES.contains(p.themeMode())) {
            fail("prefs.themeMode 只能是 system/light/dark");
        }
        optionalText(p.queryOrder(), 500, "prefs.queryOrder");
        inRange(p.courseAlpha(), 0.0, 1.0, "prefs.courseAlpha");
        inRange(p.courseTextScale(), 0.5, 2.0, "prefs.courseTextScale");
        inRange(p.courseLineScale(), 0.5, 2.0, "prefs.courseLineScale");
        validateDateOrNull(p.termStartMonday(), "prefs.termStartMonday");
        inRange(p.reminderHour(), 0, 23, "prefs.reminderHour");
        inRange(p.reminderMinute(), 0, 59, "prefs.reminderMinute");
    }

    private static void requireText(String value, int max, String field) {
        if (value == null || value.isBlank()) fail(field + " 不能为空");
        if (value.length() > max) fail(field + " 长度超过 " + max);
    }

    private static void optionalText(String value, int max, String field) {
        if (value != null && value.length() > max) fail(field + " 长度超过 " + max);
    }

    private static void requireDate(String value, String field) {
        if (value == null || !DATE.matcher(value).matches()) fail(field + " 必须是 yyyy-MM-dd");
        try {
            LocalDate.parse(value);
        } catch (Exception e) {
            fail(field + " 不是合法日期");
        }
    }

    private static void validateDateOrNull(String value, String field) {
        if (value == null || value.isBlank()) return;
        requireDate(value, field);
    }

    private static void requireTime(String value, String field) {
        if (value == null || !TIME.matcher(value).matches()) fail(field + " 必须是 HH:mm");
        try {
            LocalTime.parse(value);
        } catch (Exception e) {
            fail(field + " 不是合法时间");
        }
    }

    private static void inRange(int value, int min, int max, String field) {
        if (value < min || value > max) fail(field + " 必须在 " + min + "-" + max + " 之间");
    }

    private static void inRange(double value, double min, double max, String field) {
        if (Double.isNaN(value) || value < min || value > max) {
            fail(field + " 必须在 " + min + "-" + max + " 之间");
        }
    }

    private static void fail(String message) {
        throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message);
    }
}
