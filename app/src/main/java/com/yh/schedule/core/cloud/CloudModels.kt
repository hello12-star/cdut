package com.yh.schedule.core.cloud

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 云同步 DTO：字段与 docs/cloud-sync/spec.md 4.3 完全一致。
 *
 * 安全边界：这里只承载课表/日程/考试/偏好，**没有任何教务密码、Cookie 或 CAS 字段**，
 * 序列化白名单测试会守着这一点。
 */
@Serializable
data class CloudUser(
    val id: Long,
    val studentId: String,
    val nickname: String = "",
)

@Serializable
data class CloudToken(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = "Bearer",
    val expiresIn: Long = 900,
)

@Serializable
data class AuthResponse(
    val user: CloudUser,
    val token: CloudToken,
)

@Serializable
data class RegisterPayload(
    val studentId: String,
    val password: String,
    val nickname: String = "",
    val inviteCode: String = "",
)

@Serializable
data class LoginPayload(
    val studentId: String,
    val password: String,
)

@Serializable
data class RefreshPayload(val refreshToken: String)

@Serializable
data class LogoutPayload(val refreshToken: String)

@Serializable
data class CoursePayload(
    val name: String,
    val room: String = "",
    val teacher: String = "",
    val dayOfWeek: Int,
    val startSection: Int,
    val sectionCount: Int,
    val startWeek: Int,
    val endWeek: Int,
    val weekParity: Int = 0,
    val startTime: String = "",
    val endTime: String = "",
    val weeks: List<Int> = emptyList(),
)

@Serializable
data class EventPayload(
    val syncId: String,
    val title: String,
    val date: String,
    val endDate: String = "",
    val startTime: String = "08:00",
    val endTime: String = "09:00",
    val note: String = "",
    val type: String = "SCHEDULE",
    val remark: String = "",
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
)

@Serializable
data class ExamPayload(
    val course: String,
    val date: String,
    val timeRange: String = "",
    val room: String = "",
)

@Serializable
data class CloudPrefs(
    val themeMode: String = "system",
    val showWeekend: Boolean = false,
    val showOverdue: Boolean = false,
    val webViewDark: Boolean = false,
    val queryOrder: String = "",
    val courseAlpha: Double = 1.0,
    val courseTextScale: Double = 1.0,
    val courseLineScale: Double = 1.0,
    val infiniteWheel: Boolean = true,
    val autoRefreshLogin: Boolean = false,
    val colorfulCourses: Boolean = true,
    val termStartMonday: String? = null,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 22,
    val reminderMinute: Int = 0,
)

@Serializable
data class SyncPayload(
    val termStartMonday: String? = null,
    val courses: List<CoursePayload> = emptyList(),
    val events: List<EventPayload> = emptyList(),
    val exams: List<ExamPayload> = emptyList(),
    val prefs: CloudPrefs = CloudPrefs(),
)

@Serializable
data class SyncGetResponse(
    val version: Int,
    val updatedAt: String = "",
    val serverTime: String = "",
    val payload: SyncPayload = SyncPayload(),
)

@Serializable
data class SyncPutRequest(
    val baseVersion: Int,
    val deviceId: String,
    val deviceName: String,
    val jwAccount: String,
    val payload: SyncPayload,
)

@Serializable
data class SyncPutResponse(
    val version: Int,
    val updatedAt: String = "",
)

@Serializable
data class ErrorDetails(
    val version: Int = 0,
    val payload: SyncPayload? = null,
)

@Serializable
data class ApiErrorPayload(
    val code: String = "",
    val message: String = "",
    val details: ErrorDetails? = null,
)

/** 409 时服务端下发的完整错误体 */
@Serializable
data class ConflictPayload(
    val code: String = "",
    val message: String = "",
    val details: ErrorDetails? = null,
)

val CloudJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    // termStartMonday 为 null 时直接省略，避免服务端把显式 null 当字段存在
    explicitNulls = false
}
