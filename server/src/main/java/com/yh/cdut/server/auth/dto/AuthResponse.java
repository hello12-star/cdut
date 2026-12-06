package com.yh.cdut.server.auth.dto;

public record AuthResponse(UserDto user, TokenDto token) {
}
