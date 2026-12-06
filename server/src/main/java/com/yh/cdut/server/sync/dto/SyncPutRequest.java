package com.yh.cdut.server.sync.dto;

public record SyncPutRequest(
        int baseVersion,
        String deviceId,
        String deviceName,
        String jwAccount,
        SyncPayload payload
) {
}
