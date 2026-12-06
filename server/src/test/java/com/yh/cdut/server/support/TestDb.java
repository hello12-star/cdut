package com.yh.cdut.server.support;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** 每个测试类一份独立的 SQLite 文件库，避免测试互相污染。 */
public final class TestDb {

    private TestDb() {
    }

    public static void use(DynamicPropertyRegistry registry) {
        use(registry, Map.of());
    }

    public static void use(DynamicPropertyRegistry registry, Map<String, String> extra) {
        Path dir;
        try {
            dir = Files.createTempDirectory("cdut-test-");
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试目录", e);
        }
        String url = "jdbc:sqlite:" + dir.resolve("cdut.db").toAbsolutePath()
                .toString().replace('\\', '/')
                + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on";
        registry.add("spring.datasource.url", () -> url);
        registry.add("app.register.invite-code",
                () -> extra.getOrDefault("invite", "TEST-INVITE"));
        for (Map.Entry<String, String> e : extra.entrySet()) {
            if (!"invite".equals(e.getKey())) {
                registry.add(e.getKey(), e::getValue);
            }
        }
    }
}
