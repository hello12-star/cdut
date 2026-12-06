package com.yh.cdut.server.sync.dto;

import java.util.List;

public record SyncPayload(
        String termStartMonday,
        List<CourseDto> courses,
        List<EventDto> events,
        List<ExamDto> exams,
        PrefsDto prefs
) {

    public static SyncPayload empty() {
        return new SyncPayload(null, List.of(), List.of(), List.of(), PrefsDto.defaults());
    }
}
