package com.yh.cdut.server.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

@Service
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String DEFAULT_SECRET = "dev-only-secret-change-me-32-chars!!";

    private final SecretKey key;
    private final JwtProperties props;

    public JwtService(JwtProperties props) {
        if (props.secret() == null || props.secret().length() < 32) {
            throw new IllegalStateException("JWT_SECRET 必须至少 32 个字符");
        }
        if (DEFAULT_SECRET.equals(props.secret())) {
            log.warn("正在使用默认 JWT_SECRET，仅限本地开发；生产必须通过环境变量注入");
        }
        this.key = Keys.hmacShaKeyFor(props.secret().getBytes(StandardCharsets.UTF_8));
        this.props = props;
    }

    public long accessTtlSeconds() {
        return props.accessTtlSeconds();
    }

    public long refreshTtlDays() {
        return props.refreshTtlDays();
    }

    /** 只放 uid / sid / iat / exp，不放昵称等可变信息 */
    public String issueAccessToken(long userId, String studentId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(Long.toString(userId))
                .claim("uid", userId)
                .claim("sid", studentId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(props.accessTtlSeconds())))
                .signWith(key)
                .compact();
    }

    public Claims parseAccessToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
