package com.yh.cdut.server.sync;

import com.yh.cdut.server.sync.dto.SyncPayload;

/** PUT /sync 的 baseVersion 过期时抛出，由全局异常处理转成 409 并带上云端最新快照。 */
public class SyncConflictException extends RuntimeException {

    private final int version;
    private final SyncPayload payload;

    public SyncConflictException(int version, SyncPayload payload) {
        super("版本冲突");
        this.version = version;
        this.payload = payload;
    }

    public int version() {
        return version;
    }

    public SyncPayload payload() {
        return payload;
    }
}
