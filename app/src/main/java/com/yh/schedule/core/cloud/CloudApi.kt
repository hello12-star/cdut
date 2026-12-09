package com.yh.schedule.core.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

sealed interface CloudResult<out T> {
    data class Success<T>(val data: T) : CloudResult<T>
    data class Failure(val code: String, val message: String, val status: Int = 0) :
        CloudResult<Nothing>

    /** 401 且刷新失败：页面应提示重新登录 */
    data object AuthExpired : CloudResult<Nothing>

    /** 409：version 是服务端最新版本，payload 是云端权威快照 */
    data class Conflict(val serverVersion: Int, val payload: SyncPayload) : CloudResult<Nothing>
}

/** 401 时由调用方提供一次刷新机会；返回新的 accessToken，失败返回 null */
fun interface TokenRefresher {
    suspend fun refresh(): String?
}

/**
 * 云同步 HTTP 客户端。
 *
 * - 401 → 调 [TokenRefresher] 刷新一次 → 重放原请求；再失败返回 [CloudResult.AuthExpired]
 * - 409 → 解析服务端下发的 version + payload，交给仓库做冲突处理
 * - 不打印任何 token / payload 日志
 */
class CloudApi(
    private val client: OkHttpClient,
    private val json: Json = CloudJson,
) {

    private data class HttpOutcome(val status: Int, val body: String)

    suspend fun register(baseUrl: String, req: RegisterPayload): CloudResult<AuthResponse> =
        mapResponse(send("POST", url(baseUrl, "/api/v1/auth/register"), json.encodeToString(req)))

    suspend fun login(baseUrl: String, studentId: String, password: String): CloudResult<AuthResponse> =
        mapResponse(
            send(
                "POST",
                url(baseUrl, "/api/v1/auth/login"),
                json.encodeToString(LoginPayload(studentId, password)),
            ),
        )

    suspend fun refresh(baseUrl: String, refreshToken: String): CloudResult<AuthResponse> =
        mapResponse(
            send(
                "POST",
                url(baseUrl, "/api/v1/auth/refresh"),
                json.encodeToString(RefreshPayload(refreshToken)),
            ),
        )

    suspend fun logout(
        baseUrl: String,
        accessToken: String?,
        refreshToken: String?,
    ): CloudResult<Unit> {
        if (refreshToken.isNullOrBlank()) return CloudResult.Success(Unit)
        val out = send(
            "POST",
            url(baseUrl, "/api/v1/auth/logout"),
            json.encodeToString(LogoutPayload(refreshToken)),
            accessToken,
        )
        // 令牌已失效也算退出成功：本地无论如何都会清掉
        return if (out.status in 200..299 || out.status == 401) {
            CloudResult.Success(Unit)
        } else {
            error(out)
        }
    }

    suspend fun getSync(
        baseUrl: String,
        accessToken: String,
        refresher: TokenRefresher?,
    ): CloudResult<SyncGetResponse> {
        var out = send("GET", url(baseUrl, "/api/v1/sync"), token = accessToken)
        if (out.status == 401) {
            val newToken = refresher?.refresh() ?: return CloudResult.AuthExpired
            out = send("GET", url(baseUrl, "/api/v1/sync"), token = newToken)
            if (out.status == 401) return CloudResult.AuthExpired
        }
        return mapResponse(out)
    }

    suspend fun putSync(
        baseUrl: String,
        accessToken: String,
        req: SyncPutRequest,
        refresher: TokenRefresher?,
    ): CloudResult<SyncPutResponse> {
        val body = json.encodeToString(req)
        var out = send("PUT", url(baseUrl, "/api/v1/sync"), body, accessToken)
        if (out.status == 401) {
            val newToken = refresher?.refresh() ?: return CloudResult.AuthExpired
            out = send("PUT", url(baseUrl, "/api/v1/sync"), body, newToken)
            if (out.status == 401) return CloudResult.AuthExpired
        }
        if (out.status == 409) {
            val conflict = decode<ConflictPayload>(out.body)
            val details = conflict?.details
            if (details?.payload != null) {
                return CloudResult.Conflict(details.version, details.payload)
            }
            return error(out)
        }
        return mapResponse(out)
    }

    private fun url(baseUrl: String, path: String): String =
        baseUrl.trim().trimEnd('/') + path

    private suspend fun send(
        method: String,
        url: String,
        body: String? = null,
        token: String? = null,
    ): HttpOutcome = withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(url).header("Accept", "application/json")
            if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
            when (method) {
                "GET" -> builder.get()
                "POST" -> builder.post((body ?: "").toRequestBody(JSON_MEDIA))
                "PUT" -> builder.put((body ?: "").toRequestBody(JSON_MEDIA))
                else -> builder.method(method, null)
            }
            client.newCall(builder.build()).execute().use { res ->
                HttpOutcome(res.code, res.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            // 网络错误统一映射，不把内部异常文本抛给 UI
            HttpOutcome(0, "")
        }
    }

    private inline fun <reified T> mapResponse(out: HttpOutcome): CloudResult<T> {
        if (out.status in 200..299) {
            val data = decode<T>(out.body)
                ?: return CloudResult.Failure("BAD_RESPONSE", "服务器返回格式异常", out.status)
            return CloudResult.Success(data)
        }
        return error(out)
    }

    private fun error(out: HttpOutcome): CloudResult.Failure {
        if (out.status == 0) {
            return CloudResult.Failure("NETWORK_ERROR", "无法连接服务器，请检查地址与网络", 0)
        }
        val body = decode<ApiErrorPayload>(out.body)
        val code = body?.code?.takeIf { it.isNotBlank() } ?: "HTTP_${out.status}"
        val message = body?.message?.takeIf { it.isNotBlank() } ?: "请求失败（${out.status}）"
        return CloudResult.Failure(code, message, out.status)
    }

    private inline fun <reified T> decode(raw: String): T? =
        runCatching { json.decodeFromString<T>(raw) }.getOrNull()

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
