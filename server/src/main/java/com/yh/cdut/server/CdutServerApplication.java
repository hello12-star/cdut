package com.yh.cdut.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CdutServerApplication {

    public static void main(String[] args) throws IOException {
        // SQLite 不会自动创建父目录，启动前先确保 ./data 存在
        Files.createDirectories(Path.of("data"));
        SpringApplication.run(CdutServerApplication.class, args);
    }
}
