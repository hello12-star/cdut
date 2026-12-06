package com.yh.cdut.server.auth;

import com.yh.cdut.server.auth.dto.AuthResponse;
import com.yh.cdut.server.auth.dto.LoginRequest;
import com.yh.cdut.server.auth.dto.RegisterRequest;
import com.yh.cdut.server.auth.dto.TokenDto;
import com.yh.cdut.server.auth.dto.UserDto;
import com.yh.cdut.server.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class AuthService {

    private final UserRepository users;
    private final TokenService tokens;
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder encoder;
    private final String inviteCode;

    /** 账号不存在时也跑一次 BCrypt，避免通过响应耗时枚举学号 */
    private final String dummyHash;

    public AuthService(UserRepository users, TokenService tokens, JdbcTemplate jdbc,
                       BCryptPasswordEncoder encoder,
                       @Value("${app.register.invite-code:}") String inviteCode) {
        this.users = users;
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.inviteCode = inviteCode == null ? "" : inviteCode.trim();
        this.dummyHash = encoder.encode("timing-attack-mitigation");
    }

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        if (inviteCode.isBlank()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTER_DISABLED", "注册未开放");
        }
        if (req.inviteCode() == null || !inviteCode.equals(req.inviteCode().trim())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "INVALID_INVITE_CODE", "邀请码错误");
        }
        String studentId = req.studentId().trim();
        if (users.existsByStudentId(studentId)) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS", "该学号已注册");
        }
        String nickname = req.nickname() == null ? "" : req.nickname().trim();
        String now = Instant.now().toString();
        long userId;
        try {
            userId = users.insert(studentId, encoder.encode(req.password()), nickname, now);
        } catch (DataIntegrityViolationException e) {
            // 并发注册同一学号：唯一索引兜底
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_EXISTS", "该学号已注册");
        }
        jdbc.update("INSERT INTO sync_state(user_id, version, updated_at) VALUES (?, 0, ?)",
                userId, now);
        jdbc.update("INSERT INTO user_prefs(user_id, updated_at) VALUES (?, ?)", userId, now);
        TokenDto token = tokens.issue(userId, studentId);
        return new AuthResponse(new UserDto(userId, studentId, nickname), token);
    }

    public AuthResponse login(LoginRequest req) {
        String studentId = req.studentId().trim();
        UserRow user = users.findByStudentId(studentId).orElse(null);
        String hash = user == null ? dummyHash : user.passwordHash();
        boolean matched = encoder.matches(req.password(), hash);
        if (user == null || !matched) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "学号或密码错误");
        }
        TokenDto token = tokens.issue(user.id(), user.studentId());
        return new AuthResponse(new UserDto(user.id(), user.studentId(), user.nickname()), token);
    }

    public AuthResponse refresh(String refreshToken) {
        UserRow user = resolveRefreshUser(refreshToken);
        TokenDto token = tokens.rotate(refreshToken, user.studentId());
        return new AuthResponse(new UserDto(user.id(), user.studentId(), user.nickname()), token);
    }

    public void logout(long userId, String refreshToken) {
        tokens.revoke(userId, refreshToken);
    }

    private UserRow resolveRefreshUser(String refreshToken) {
        // rotate 内部还要再查一次，这里先拿到用户信息以组装响应。
        // 为避免把校验逻辑散落两处，这里直接调用一次 rotate 的校验分支不现实，
        // 因此用 token 哈希查用户 id，再交给 rotate 做最终校验。
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "刷新令牌无效或已过期");
        }
        String hash = TokenService.sha256Hex(refreshToken);
        var ids = jdbc.query(
                "SELECT user_id FROM refresh_tokens WHERE token_hash = ? AND revoked_at IS NULL",
                (rs, i) -> rs.getLong("user_id"), hash);
        if (ids.isEmpty()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "刷新令牌无效或已过期");
        }
        return users.findById(ids.get(0))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        "INVALID_REFRESH_TOKEN", "刷新令牌无效或已过期"));
    }
}
