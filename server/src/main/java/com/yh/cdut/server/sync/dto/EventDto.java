package com.yh.cdut.server.sync.dto;

public record EventDto(
        String syncId,
        String title,
        String date,
        String endDate,
        String startTime,
        String endTime,
        String note,
        String type,
        String remark,
        long updatedAt,
        boolean deleted
) {
}
