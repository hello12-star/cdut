package com.yh.schedule.core.cloud

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.yh.schedule.core.CredentialCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.cloudDataStore by preferencesDataStore(name = "cloud_session")

/**
 * 云账号本地状态。
 *
 * - accessToken 只放内存：进程被杀即失效，靠 refreshToken 续期；
 * - refreshToken 落盘前用 [CredentialCipher]（Android Keystore）加密，不存明文；
 * - 退出云账号只清令牌，不动本地课表/日程，避免误删数据。
 */
class CloudTokenStore(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("server_url")
        val STUDENT_ID = stringPreferencesKey("student_id")
        val USER_ID = longPreferencesKey("user_id")
        val NICKNAME = stringPreferencesKey("nickname")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val VERSION = intPreferencesKey("last_version")
        val LAST_SYNCED_AT = longPreferencesKey("last_synced_at")
    }

    @Volatile
    private var accessToken: String? = null

    val serverUrl: Flow<String> = context.cloudDataStore.data
        .map { it[Keys.SERVER_URL] ?: DEFAULT_SERVER }

    val studentId: Flow<String?> = context.cloudDataStore.data
        .map { it[Keys.STUDENT_ID] }

    val nickname: Flow<String> = context.cloudDataStore.data
        .map { it[Keys.NICKNAME] ?: "" }

    val version: Flow<Int> = context.cloudDataStore.data
        .map { it[Keys.VERSION] ?: 0 }

    val lastSyncedAt: Flow<Long> = context.cloudDataStore.data
        .map { it[Keys.LAST_SYNCED_AT] ?: 0L }

    fun currentAccessToken(): String? = accessToken

    suspend fun snapshot(): CloudSessionSnapshot {
        val p: Preferences = context.cloudDataStore.data.first()
        return CloudSessionSnapshot(
            baseUrl = p[Keys.SERVER_URL] ?: DEFAULT_SERVER,
            studentId = p[Keys.STUDENT_ID],
            refreshToken = readRefreshToken(p),
            version = p[Keys.VERSION] ?: 0,
            lastSyncedAt = p[Keys.LAST_SYNCED_AT] ?: 0L,
            deviceId = p[Keys.DEVICE_ID] ?: ensureDeviceId(),
        )
    }

    suspend fun saveLogin(response: AuthResponse, serverUrl: String) {
        val normalized = normalizeServer(serverUrl)
        val previousSid = context.cloudDataStore.data.first()[Keys.STUDENT_ID]
        val keepVersion = previousSid != null && previousSid == response.user.studentId
        val encrypted = CredentialCipher.encrypt(response.token.refreshToken)
        val deviceId = ensureDeviceId()

        context.cloudDataStore.edit { p ->
            p[Keys.SERVER_URL] = normalized
            p[Keys.STUDENT_ID] = response.user.studentId
            p[Keys.USER_ID] = response.user.id
            p[Keys.NICKNAME] = response.user.nickname
            if (encrypted != null) {
                p[Keys.REFRESH_TOKEN] = ENC_PREFIX + encrypted
            } else {
                // Keystore 不可用：宁可不持久化，也不落明文
                p.remove(Keys.REFRESH_TOKEN)
            }
            p[Keys.DEVICE_ID] = deviceId
            if (!keepVersion) {
                p[Keys.VERSION] = 0
                p[Keys.LAST_SYNCED_AT] = 0L
            }
        }
        accessToken = response.token.accessToken
    }

    suspend fun updateTokens(response: AuthResponse) {
        val encrypted = CredentialCipher.encrypt(response.token.refreshToken)
        context.cloudDataStore.edit { p ->
            if (encrypted != null) {
                p[Keys.REFRESH_TOKEN] = ENC_PREFIX + encrypted
            } else {
                p.remove(Keys.REFRESH_TOKEN)
            }
        }
        accessToken = response.token.accessToken
    }

    suspend fun setServerUrl(url: String) {
        val normalized = normalizeServer(url)
        context.cloudDataStore.edit { it[Keys.SERVER_URL] = normalized }
    }

    suspend fun setVersion(version: Int, syncedAt: Long) {
        context.cloudDataStore.edit {
            it[Keys.VERSION] = version
            it[Keys.LAST_SYNCED_AT] = syncedAt
        }
    }

    suspend fun clearSession() {
        val deviceId = ensureDeviceId()
        context.cloudDataStore.edit { p ->
            p.remove(Keys.STUDENT_ID)
            p.remove(Keys.USER_ID)
            p.remove(Keys.NICKNAME)
            p.remove(Keys.REFRESH_TOKEN)
            p[Keys.DEVICE_ID] = deviceId
            p[Keys.VERSION] = 0
            p[Keys.LAST_SYNCED_AT] = 0L
        }
        accessToken = null
    }

    private fun readRefreshToken(p: Preferences): String? {
        val stored = p[Keys.REFRESH_TOKEN] ?: return null
        if (!stored.startsWith(ENC_PREFIX)) return null
        return CredentialCipher.decrypt(stored.removePrefix(ENC_PREFIX))
    }

    private suspend fun ensureDeviceId(): String {
        val existing = context.cloudDataStore.data.first()[Keys.DEVICE_ID]
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        context.cloudDataStore.edit { it[Keys.DEVICE_ID] = created }
        return created
    }

    private fun normalizeServer(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.isBlank()) DEFAULT_SERVER else trimmed
    }

    companion object {
        private const val ENC_PREFIX = "enc:"
        const val DEFAULT_SERVER = "http://10.0.2.2:8080"
    }
}

data class CloudSessionSnapshot(
    val baseUrl: String,
    val studentId: String?,
    val refreshToken: String?,
    val version: Int,
    val lastSyncedAt: Long,
    val deviceId: String,
)
