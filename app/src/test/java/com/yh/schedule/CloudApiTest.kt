package com.yh.schedule

import com.yh.schedule.core.cloud.CloudApi
import com.yh.schedule.core.cloud.CloudResult
import com.yh.schedule.core.cloud.SyncPayload
import com.yh.schedule.core.cloud.SyncPutRequest
import com.yh.schedule.core.cloud.TokenRefresher
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CloudApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: CloudApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = CloudApi(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl() = server.url("/").toString().trimEnd('/')

    @Test
    fun getSyncParsesEnvelope() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"version":3,"updatedAt":"2026-11-23T10:00:00Z","serverTime":"x",
                 "payload":{"termStartMonday":"2026-08-31",
                 "courses":[{"name":"高等数学","room":"乙103","teacher":"李","dayOfWeek":1,
                   "startSection":1,"sectionCount":2,"startWeek":2,"endWeek":19,
                   "weekParity":0,"startTime":"08:00","endTime":"09:40","weeks":[2,3]}],
                 "events":[],"exams":[],
                 "prefs":{"themeMode":"dark","reminderHour":22,"reminderMinute":0}}}
                """.trimIndent(),
            ),
        )
        val result = api.getSync(baseUrl(), "token", null)
        assertTrue(result is CloudResult.Success)
        val data = (result as CloudResult.Success).data
        assertEquals(3, data.version)
        assertEquals("高等数学", data.payload.courses.first().name)
        assertEquals("dark", data.payload.prefs.themeMode)
    }

    @Test
    fun unauthorizedTriggersRefreshAndReplaysOnce() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"TOKEN_EXPIRED"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"version":0,"updatedAt":"","serverTime":"","payload":{}}""",
            ),
        )
        val refreshCount = AtomicInteger(0)
        val refresher = TokenRefresher {
            refreshCount.incrementAndGet()
            "new-token"
        }

        val result = api.getSync(baseUrl(), "old-token", refresher)
        assertTrue(result is CloudResult.Success)
        assertEquals(1, refreshCount.get())
        assertEquals(2, server.requestCount)
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("Bearer old-token", first.getHeader("Authorization"))
        assertEquals("Bearer new-token", second.getHeader("Authorization"))
    }

    @Test
    fun unauthorizedWithoutRefreshReturnsAuthExpired() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":"INVALID_TOKEN"}"""))
        val result = api.getSync(baseUrl(), "bad-token", null)
        assertEquals(CloudResult.AuthExpired, result)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun conflictCarriesServerVersionAndPayload() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """
                {"code":"SYNC_VERSION_CONFLICT","message":"版本冲突",
                 "details":{"version":5,"payload":{"termStartMonday":null,
                 "courses":[],"events":[],"exams":[],"prefs":{"themeMode":"light"}}}}
                """.trimIndent(),
            ),
        )
        val request = SyncPutRequest(
            baseVersion = 0,
            deviceId = "dev-a",
            deviceName = "test",
            jwAccount = "2023000001",
            payload = SyncPayload(),
        )
        val result = api.putSync(baseUrl(), "token", request, null)
        assertTrue(result is CloudResult.Conflict)
        val conflict = result as CloudResult.Conflict
        assertEquals(5, conflict.serverVersion)
        assertEquals("light", conflict.payload.prefs.themeMode)
        assertEquals(1, server.requestCount)
        assertEquals("PUT", server.takeRequest().method)
    }

    @Test
    fun putSyncSendsRecordedBaseVersion() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"version":8,"updatedAt":"2026-11-23T10:00:00Z"}""",
            ),
        )
        val request = SyncPutRequest(
            baseVersion = 7,
            deviceId = "dev-a",
            deviceName = "test",
            jwAccount = "2023000001",
            payload = SyncPayload(),
        )
        val result = api.putSync(baseUrl(), "token", request, null)
        assertTrue(result is CloudResult.Success)
        assertEquals(8, (result as CloudResult.Success).data.version)
        assertEquals(1, server.requestCount)
        val sent = server.takeRequest()
        assertEquals("PUT", sent.method)
        assertEquals("/api/v1/sync", sent.path)
        val body = kotlinx.serialization.json.Json.parseToJsonElement(sent.body.readUtf8())
        assertEquals("7", (body as kotlinx.serialization.json.JsonObject)["baseVersion"].toString())
    }

    @Test
    fun putSyncNetworkFailureReturnsFailure() = runBlocking {
        api = CloudApi(OkHttpClient.Builder().retryOnConnectionFailure(false).build())
        server.enqueue(
            MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST),
        )
        val request = SyncPutRequest(
            baseVersion = 7,
            deviceId = "dev-a",
            deviceName = "test",
            jwAccount = "2023000001",
            payload = SyncPayload(),
        )
        val result = api.putSync(baseUrl(), "token", request, null)
        assertTrue(result is CloudResult.Failure)
        assertEquals("NETWORK_ERROR", (result as CloudResult.Failure).code)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun errorBodyMapsToFailure() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setBody("""{"code":"JW_ACCOUNT_MISMATCH","message":"账号不一致"}"""),
        )
        val result = api.getSync(baseUrl(), "token", null)
        assertTrue(result is CloudResult.Failure)
        val failure = result as CloudResult.Failure
        assertEquals("JW_ACCOUNT_MISMATCH", failure.code)
        assertEquals("账号不一致", failure.message)
        assertNotNull(failure)
    }
}
