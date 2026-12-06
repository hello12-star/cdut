package com.yh.cdut.server.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.util.List;
import java.util.Optional;

@Repository
public class UserRepository {

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserRow> findByStudentId(String studentId) {
        List<UserRow> rows = jdbc.query(
                "SELECT id, student_id, password_hash, nickname FROM users WHERE student_id = ?",
                (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("student_id"),
                        rs.getString("password_hash"), rs.getString("nickname")),
                studentId);
        return rows.stream().findFirst();
    }

    public Optional<UserRow> findById(long id) {
        List<UserRow> rows = jdbc.query(
                "SELECT id, student_id, password_hash, nickname FROM users WHERE id = ?",
                (rs, i) -> new UserRow(rs.getLong("id"), rs.getString("student_id"),
                        rs.getString("password_hash"), rs.getString("nickname")),
                id);
        return rows.stream().findFirst();
    }

    public boolean existsByStudentId(String studentId) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(1) FROM users WHERE student_id = ?", Integer.class, studentId);
        return n != null && n > 0;
    }

    public long insert(String studentId, String passwordHash, String nickname, String now) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO users(student_id, password_hash, nickname, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, studentId);
            ps.setString(2, passwordHash);
            ps.setString(3, nickname);
            ps.setString(4, now);
            ps.setString(5, now);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) throw new IllegalStateException("无法获取新用户 id");
        return key.longValue();
    }
}
