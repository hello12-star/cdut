package com.yh.cdut.server.auth.dto;

public record TokenDto(String accessToken, String refreshToken, String tokenType, long expiresIn) {
}
