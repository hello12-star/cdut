package com.yh.cdut.server.sync;

import com.yh.cdut.server.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class PushRateLimiter {

    private static final int MAX_PUSHES = 10;
    private static final Duration WINDOW = Duration.ofSeconds(60);

    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    public void check(long userId, String deviceId) {
        String key = userId + "|" + deviceId;
        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);
        Deque<Instant> window = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst().isBefore(cutoff)) {
                window.pollFirst();
            }
            if (window.size() >= MAX_PUSHES) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "推送过于频繁，请稍后再试");
            }
            window.addLast(now);
        }
    }
}
