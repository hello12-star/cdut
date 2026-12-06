package com.yh.cdut.server.auth;

import com.yh.cdut.server.auth.dto.TokenDto;
import com.yh.cdut.server.common.ApiException;
import com.yh.cdut.server.config.JwtProperties;
import com.yh.cdut.server.config.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class TokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final JwtService jwtService;
    private final JwtProperties props;

    public TokenService(JdbcTemplate jdbc, JwtService jwtService, JwtProperties props) {
        this.jdbc = jdbc;
        this.jwtService = jwtService;
        this.props = props;
    }

    public TokenDto issue(long userId, String studentId) {
        String access = jwtService.issueAccessToken(userId, studentId);
        String refresh = insertRefreshToken(userId);
        return new TokenDto(access, refresh, "Bearer", jwtService.accessTtlSeconds());
    }

    /** 轮换：旧令牌立即撤销，新令牌只在本次响应里返回一次 */
    public TokenDto rotate(String rawToken, String studentId) {
        if (rawToken == null || rawToken.isBlank()) {
            throw invalidRefresh();
        }
        String hash = sha256Hex(rawToken);
        List<RefreshRow> rows = jdbc.query(
                "SELECT id, user_id, expires_at FROM refresh_tokens "
                        + "WHERE token_hash = ? AND revoked_at IS NULL",
                (rs, i) -> new RefreshRow(rs.getLong("id"), rs.getLong("user_id"),
                        rs.getString("expires_at")),
                hash);
        Optional<RefreshRow> row = rows.stream().findFirst();
        if (row.isEmpty()) throw invalidRefresh();
        RefreshRow r = row.get();
        if (Instant.parse(r.expiresAt()).isBefore(Instant.now())) {
            throw invalidRefresh();
        }
        int revoked = jdbc.update(
                "UPDATE refresh_tokens SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
                Instant.now().toString(), r.id());
        if (revoked == 0) throw invalidRefresh();
        return issue(r.userId(), studentId);
    }

    public void revoke(long userId, String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return;
        jdbc.update(
                "UPDATE refresh_tokens SET revoked_at = ? "
                        + "WHERE user_id = ? AND token_hash = ? AND revoked_at IS NULL",
                Instant.now().toString(), userId, sha256Hex(rawToken));
    }

    private String insertRefreshToken(long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String now = Instant.now().toString();
        String expires = Instant.now().plus(props.refreshTtlDays(), ChronoUnit.DAYS).toString();
        jdbc.update(
                "INSERT INTO refresh_tokens(user_id, token_hash, expires_at, created_at) "
                        + "VALUES (?, ?, ?, ?)",
                userId, sha256Hex(raw), expires, now);
        return raw;
    }

    private static ApiException invalidRefresh() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "刷新令牌无效或已过期");
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private record RefreshRow(long id, long userId, String expiresAt) {
    }
}
