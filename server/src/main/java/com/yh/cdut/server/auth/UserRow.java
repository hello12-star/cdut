package com.yh.cdut.server.auth;

public record UserRow(long id, String studentId, String passwordHash, String nickname) {
}
