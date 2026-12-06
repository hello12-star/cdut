package com.yh.cdut.server.sync.dto;

import java.util.List;

public record CourseDto(
        String name,
        String room,
        String teacher,
        int dayOfWeek,
        int startSection,
        int sectionCount,
        int startWeek,
        int endWeek,
        int weekParity,
        String startTime,
        String endTime,
        List<Integer> weeks
) {
}
