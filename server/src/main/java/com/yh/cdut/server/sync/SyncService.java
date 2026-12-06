package com.yh.cdut.server.sync;

import com.yh.cdut.server.common.ApiException;
import com.yh.cdut.server.sync.dto.SyncGetResponse;
import com.yh.cdut.server.sync.dto.SyncPayload;
import com.yh.cdut.server.sync.dto.SyncPutRequest;
import com.yh.cdut.server.sync.dto.SyncPutResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class SyncService {

    private final SyncRepository repo;
    private final PushRateLimiter rateLimiter;

    public SyncService(SyncRepository repo, PushRateLimiter rateLimiter) {
        this.repo = repo;
        this.rateLimiter = rateLimiter;
    }

    public SyncGetResponse get(long userId) {
        repo.ensureState(userId);
        SyncRepository.StateRow state = repo.state(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "INTERNAL_ERROR", "同步状态不可用"));
        SyncPayload payload = state.version() == 0
                ? SyncPayload.empty()
                : repo.loadPayload(userId);
        return new SyncGetResponse(state.version(), state.updatedAt(),
                Instant.now().toString(), payload);
    }

    @Transactional
    public SyncPutResponse put(long userId, String jwtStudentId, SyncPutRequest req) {
        if (req == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "请求体不能为空");
        }
        rateLimiter.check(userId, req.deviceId());
        if (req.jwAccount() == null || !req.jwAccount().trim().equals(jwtStudentId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "JW_ACCOUNT_MISMATCH",
                    "请求中的教务账号与云账号不一致");
        }
        if (req.baseVersion() < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "baseVersion 不能为负");
        }
        if (req.deviceId() != null && req.deviceId().length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "deviceId 过长");
        }
        if (req.deviceName() != null && req.deviceName().length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "deviceName 过长");
        }
        SyncPayload payload = req.payload();
        SyncValidator.validate(payload);

        String now = Instant.now().toString();
        repo.ensureState(userId);
        SyncRepository.StateRow state = repo.state(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "INTERNAL_ERROR", "同步状态不可用"));
        if (state.version() != req.baseVersion()) {
            throw conflict(userId, state);
        }

        int nextVersion = req.baseVersion() + 1;
        int updated = repo.bumpVersion(userId, req.baseVersion(), nextVersion, now);
        if (updated == 0) {
            // 同一 JVM 内连接池只有 1 条连接，理论上到不了这里；作为最后一道乐观锁兜底
            SyncRepository.StateRow latest = repo.state(userId)
                    .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                            "INTERNAL_ERROR", "同步状态不可用"));
            throw conflict(userId, latest);
        }

        repo.replaceAll(userId, payload, req.deviceId(), now);
        repo.insertLog(userId, req.deviceId(), nextVersion, payload.courses().size(),
                payload.events().size(), payload.exams().size(), now);
        repo.upsertDevice(userId, req.deviceId(), req.deviceName(), now);
        return new SyncPutResponse(nextVersion, now);
    }

    private SyncConflictException conflict(long userId, SyncRepository.StateRow state) {
        return new SyncConflictException(state.version(), repo.loadPayload(userId));
    }
}
