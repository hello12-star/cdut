package com.yh.schedule

import com.yh.schedule.core.cloud.CloudJson
import com.yh.schedule.core.cloud.CoursePayload
import com.yh.schedule.core.cloud.EventPayload
import com.yh.schedule.core.cloud.SyncPayload
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudModelsTest {

    @Test
    fun payloadNeverContainsCredentialFields() {
        val payload = SyncPayload(
            termStartMonday = "2026-08-31",
            courses = listOf(
                CoursePayload("高等数学", "乙103", "李", 1, 1, 2, 2, 19),
            ),
            events = listOf(
                EventPayload("6f1c2a9e0b7d4c3f8a51d2e3b4c5a6f7", "交作业", "2026-11-30"),
            ),
        )
        val text = CloudJson.encodeToString(payload).lowercase()
        listOf("password", "cookie", "castgc", "tgc", "token", "webvpn_ticket", "grade")
            .forEach { forbidden ->
                assertFalse("快照不应包含 $forbidden", text.contains(forbidden))
            }
        assertTrue(text.contains("高等数学"))
    }
}
