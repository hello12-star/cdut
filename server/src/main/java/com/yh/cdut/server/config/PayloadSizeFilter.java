package com.yh.cdut.server.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yh.cdut.server.common.ApiError;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 请求体上限保护：spec 4.3 要求 PUT /sync 的请求体 ≤ 2 MB。
 * 超限直接 413，不进入反序列化，避免大 JSON 占内存。
 */
@Component
@Order(0)
public class PayloadSizeFilter extends OncePerRequestFilter {

    private static final long MAX_BYTES = 2L * 1024 * 1024;

    private final ObjectMapper objectMapper;

    public PayloadSizeFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !("/api/v1/sync".equals(request.getRequestURI())
                && "PUT".equalsIgnoreCase(request.getMethod()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length > MAX_BYTES) {
            response.setStatus(413);
            response.setCharacterEncoding("UTF-8");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getWriter(),
                    ApiError.of("PAYLOAD_TOO_LARGE", "请求体不能超过 2 MB"));
            return;
        }
        filterChain.doFilter(request, response);
    }
}
