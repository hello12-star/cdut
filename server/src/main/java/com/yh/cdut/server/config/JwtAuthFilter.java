package com.yh.cdut.server.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.common.ApiError;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * 轻量鉴权：只校验 Bearer JWT 并把 uid / sid 放进请求属性，不引入 Spring Security 过滤链。
 * 公开路径直接放行，其余 /api/** 一律要求合法令牌。
 */
@Component
@Order(1)
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String ATTR_UID = "uid";
    public static final String ATTR_SID = "sid";

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/v1/health",
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh"
    );

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    public JwtAuthFilter(JwtService jwtService, ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) return true;
        return PUBLIC_PATHS.contains(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            writeError(response, 401, "INVALID_TOKEN", "缺少访问令牌");
            return;
        }
        String token = header.substring("Bearer ".length()).trim();
        try {
            Claims claims = jwtService.parseAccessToken(token);
            Object uid = claims.get("uid");
            Object sid = claims.get("sid");
            if (uid == null || sid == null) {
                writeError(response, 401, "INVALID_TOKEN", "访问令牌不完整");
                return;
            }
            request.setAttribute(ATTR_UID, ((Number) uid).longValue());
            request.setAttribute(ATTR_SID, sid.toString());
            filterChain.doFilter(request, response);
        } catch (ExpiredJwtException e) {
            writeError(response, 401, "TOKEN_EXPIRED", "访问令牌已过期");
        } catch (Exception e) {
            writeError(response, 401, "INVALID_TOKEN", "访问令牌无效");
        }
    }

    private void writeError(HttpServletResponse response, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiError.of(code, message));
    }
}
