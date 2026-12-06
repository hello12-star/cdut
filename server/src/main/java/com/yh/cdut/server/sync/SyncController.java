package com.yh.cdut.server.sync;

import com.yh.cdut.server.config.JwtAuthFilter;
import com.yh.cdut.server.sync.dto.SyncGetResponse;
import com.yh.cdut.server.sync.dto.SyncPutRequest;
import com.yh.cdut.server.sync.dto.SyncPutResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sync")
public class SyncController {

    private final SyncService syncService;

    public SyncController(SyncService syncService) {
        this.syncService = syncService;
    }

    @GetMapping
    public SyncGetResponse get(@RequestAttribute(JwtAuthFilter.ATTR_UID) long uid) {
        return syncService.get(uid);
    }

    @PutMapping
    public SyncPutResponse put(@RequestAttribute(JwtAuthFilter.ATTR_UID) long uid,
                               @RequestAttribute(JwtAuthFilter.ATTR_SID) String studentId,
                               @RequestBody(required = false) SyncPutRequest req) {
        return syncService.put(uid, studentId, req);
    }
}
