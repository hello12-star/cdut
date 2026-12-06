package com.yh.cdut.server.sync.dto;

public record SyncGetResponse(
        int version,
        String updatedAt,
        String serverTime,
        SyncPayload payload
) {
}
