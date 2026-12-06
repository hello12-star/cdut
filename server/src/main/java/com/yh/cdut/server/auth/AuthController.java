package com.yh.cdut.server.auth;

import com.yh.cdut.server.auth.dto.AuthResponse;
import com.yh.cdut.server.auth.dto.LoginRequest;
import com.yh.cdut.server.auth.dto.LogoutRequest;
import com.yh.cdut.server.auth.dto.RefreshRequest;
import com.yh.cdut.server.auth.dto.RegisterRequest;
import com.yh.cdut.server.config.JwtAuthFilter;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(req));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req) {
        return authService.login(req);
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@RequestBody(required = false) RefreshRequest req) {
        return authService.refresh(req == null ? null : req.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestAttribute(JwtAuthFilter.ATTR_UID) long uid,
                                       @RequestBody(required = false) LogoutRequest req) {
        authService.logout(uid, req == null ? null : req.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
