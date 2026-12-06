package com.yh.cdut.server.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank(message = "学号不能为空")
        @Pattern(regexp = "\\d{6,20}", message = "学号必须是 6-20 位数字")
        String studentId,

        @NotBlank(message = "密码不能为空")
        @Size(min = 8, max = 64, message = "密码长度必须是 8-64 位")
        String password,

        @Size(max = 20, message = "昵称最多 20 个字")
        String nickname,

        String inviteCode
) {
}
