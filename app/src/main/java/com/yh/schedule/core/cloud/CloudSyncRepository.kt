package com.yh.schedule.core.cloud

import android.os.Build
import com.yh.schedule.CdutApp
import com.yh.schedule.core.ReminderCalendar
import com.yh.schedule.core.SchoolCalendar
import com.yh.schedule.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

sealed interface CloudAction {
    data object Ok : CloudAction
    data class Error(val message: String) : CloudAction
}

sealed interface SyncOutcome {
    data class Synced(val version: Int, val at: Long) : SyncOutcome
    data class Conflict(val serverVersion: Int, val payload: SyncPayload) : SyncOutcome
    data object NeedLogin : SyncOutcome
    data class Refused(val message: String) : SyncOutcome
    data class Error(val message: String) : SyncOutcome
}

/** 登录成功后自动 GET 一次的结果：只用于提示，不自动上传或覆盖 */
sealed interface CloudProbe {
    data object Empty : CloudProbe
    data class HasData(val version: Int) : CloudProbe
    data object NeedLogin : CloudProbe
    data class Error(val message: String) : CloudProbe
}

/**
 * 云同步仓库：登录态、版本比对、推拉与冲突处理都在这里，Compose 页面只做展示。
 *
 * 安全约束（spec 7.3）：
 * - 云账号学号与当前教务账号不一致 → 拒绝；
 * - 演示模式禁用云同步；
 * - 上传内容只有课表/日程/考试/偏好。
 */
class CloudSyncRepository(
    private val app: CdutApp,
    private val repo: Repository,
    val store: CloudTokenStore,
) {

    private val api = CloudApi(app.http)

    val studentId: Flow<String?> = store.studentId
    val nickname: Flow<String> = store.nickname
    val version: Flow<Int> = store.version
    val lastSyncedAt: Flow<Long> = store.lastSyncedAt
    val serverUrl: Flow<String> = store.serverUrl

    private val refresher = TokenRefresher { refreshAccessToken() }

    suspend fun login(baseUrl: String, studentId: String, password: String): CloudAction {
        validateBaseUrl(baseUrl)?.let { return CloudAction.Error(it) }
        if (studentId.isBlank() || password.isBlank()) {
            return CloudAction.Error("请输入学号与密码")
        }
        return when (val res = api.login(baseUrl, studentId.trim(), password)) {
            is CloudResult.Success -> {
                store.saveLogin(res.data, baseUrl)
                repo.setDemoMode(false)
                CloudAction.Ok
            }
            is CloudResult.Failure -> CloudAction.Error(res.message)
            else -> CloudAction.Error("登录失败，请稍后重试")
        }
    }

    suspend fun register(
        baseUrl: String,
        studentId: String,
        password: String,
        nickname: String,
        inviteCode: String,
    ): CloudAction {
        validateBaseUrl(baseUrl)?.let { return CloudAction.Error(it) }
        if (studentId.isBlank() || password.length < 8) {
            return CloudAction.Error("学号不能为空，密码至少 8 位")
        }
        return when (
            val res = api.register(
                baseUrl,
                RegisterPayload(studentId.trim(), password, nickname.trim(), inviteCode.trim()),
            )
        ) {
            is CloudResult.Success -> {
                store.saveLogin(res.data, baseUrl)
                repo.setDemoMode(false)
                CloudAction.Ok
            }
            is CloudResult.Failure -> CloudAction.Error(res.message)
            else -> CloudAction.Error("注册失败，请稍后重试")
        }
    }

    suspend fun logout() {
        val snap = store.snapshot()
        val token = store.currentAccessToken()
        api.logout(snap.baseUrl, token, snap.refreshToken)
        store.clearSession()
    }

    suspend fun updateServerUrl(url: String) = store.setServerUrl(url)

    /**
     * spec 4.2：首次登录成功后自动 GET 一次，仅提示云端是否有数据。
     * 云端为空时不自动上传；有数据时也不覆盖本机，等用户点「立即同步」再决定。
     */
    suspend fun probeAfterLogin(): CloudProbe {
        val snap = store.snapshot()
        val token = store.currentAccessToken() ?: refreshAccessToken()
            ?: return CloudProbe.NeedLogin
        return when (val res = api.getSync(snap.baseUrl, token, refresher)) {
            is CloudResult.Success ->
                if (res.data.version == 0) CloudProbe.Empty
                else CloudProbe.HasData(res.data.version)
            is CloudResult.AuthExpired -> {
                store.clearSession()
                CloudProbe.NeedLogin
            }
            is CloudResult.Failure -> CloudProbe.Error(res.message)
            is CloudResult.Conflict -> CloudProbe.Error("请求异常")
        }
    }

    /** 手动同步：GET 比对版本，再决定上传 / 冲突 / 恢复 */
    suspend fun syncNow(): SyncOutcome {
        val snap = store.snapshot()
        val sid = snap.studentId ?: return SyncOutcome.NeedLogin
        if (repo.demoMode.first()) {
            return SyncOutcome.Refused("演示模式不能使用云同步，请先登录教务账号")
        }
        val localAccount = repo.currentAccount()
        if (!localAccount.isNullOrBlank() && localAccount != sid) {
            return SyncOutcome.Refused("云账号学号与当前教务账号不一致，请退出云账号后重新登录")
        }
        val token = store.currentAccessToken() ?: refreshAccessToken()
            ?: return SyncOutcome.NeedLogin

        return when (val res = api.getSync(snap.baseUrl, token, refresher)) {
            is CloudResult.AuthExpired -> {
                store.clearSession()
                SyncOutcome.NeedLogin
            }
            is CloudResult.Failure -> SyncOutcome.Error(res.message)
            is CloudResult.Success -> {
                val cloud = res.data
                when {
                    cloud.version == 0 -> push(sid, 0)
                    snap.version == cloud.version -> push(sid, snap.version)
                    else -> SyncOutcome.Conflict(cloud.version, cloud.payload)
                }
            }
            is CloudResult.Conflict -> SyncOutcome.Error("请求异常")
        }
    }

    suspend fun silentPushAfterScrape() {
        val snap = store.snapshot()
        val sid = snap.studentId ?: return
        if (repo.demoMode.first()) return
        val localAccount = repo.currentAccount()
        if (!localAccount.isNullOrBlank() && localAccount != sid) return
        push(sid, snap.version)
    }

    suspend fun restoreFromCloud(version: Int, payload: SyncPayload): Result<Int?> =
        runCatching {
            repo.writeCloudBackup()
            repo.applySyncPayload(payload)
            store.setVersion(version, System.currentTimeMillis())
            rebuildRemindersIfEnabled()
        }

    /** 冲突选项 B：以本机数据覆盖云端 */
    suspend fun overwriteWithLocal(serverVersion: Int): SyncOutcome {
        val sid = store.snapshot().studentId ?: return SyncOutcome.NeedLogin
        return push(sid, serverVersion)
    }

    /** 应用快照后（或用户开启提醒后）自动重建日历提醒；无权限/无数据时跳过 */
    suspend fun rebuildRemindersIfEnabled(): Int? {
        if (!repo.reminderEnabled.first()) return null
        if (!ReminderCalendar.hasPermission(app)) return null
        val courses = repo.timetable(SchoolCalendar.currentWeek())
        val exams = repo.exams()
        if (courses.isEmpty() && exams.isEmpty()) return null
        val termStart = repo.currentTermStartMonday()
        val hour = repo.reminderHour.first()
        val minute = repo.reminderMinute.first()
        return withContext(Dispatchers.IO) {
            runCatching {
                ReminderCalendar.sync(app, courses, exams, termStart, hour, minute)
            }.getOrNull()
        }
    }

    private suspend fun push(sid: String, baseVersion: Int): SyncOutcome {
        val snap = store.snapshot()
        val token = store.currentAccessToken() ?: refreshAccessToken()
            ?: return SyncOutcome.NeedLogin
        val request = SyncPutRequest(
            baseVersion = baseVersion,
            deviceId = snap.deviceId,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            jwAccount = sid,
            payload = repo.buildSyncPayload(),
        )
        return when (val res = api.putSync(snap.baseUrl, token, request, refresher)) {
            is CloudResult.Success -> {
                val at = System.currentTimeMillis()
                store.setVersion(res.data.version, at)
                SyncOutcome.Synced(res.data.version, at)
            }
            is CloudResult.Conflict -> SyncOutcome.Conflict(res.serverVersion, res.payload)
            is CloudResult.AuthExpired -> {
                store.clearSession()
                SyncOutcome.NeedLogin
            }
            is CloudResult.Failure -> SyncOutcome.Error(res.message)
        }
    }

    private suspend fun refreshAccessToken(): String? {
        val snap = store.snapshot()
        val refreshToken = snap.refreshToken ?: return null
        return when (val res = api.refresh(snap.baseUrl, refreshToken)) {
            is CloudResult.Success -> {
                store.updateTokens(res.data)
                res.data.token.accessToken
            }
            else -> null
        }
    }

    private fun validateBaseUrl(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return "服务器地址需以 http:// 或 https:// 开头"
        }
        return null
    }
}
