package com.yh.schedule

import com.yh.schedule.core.UpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateManagerTest {

    private fun info(code: Long, url: String = "https://example.com/$code.apk") =
        UpdateManager.UpdateInfo(
            versionCode = code,
            versionName = code.toString(),
            apkUrl = url,
        )

    @Test
    fun choosesHighestVersion() {
        val latest = UpdateManager.chooseLatest(listOf(info(16), info(17), info(15)))
        assertEquals(17L, latest?.versionCode)
    }

    @Test
    fun ignoresInvalidCandidates() {
        val blankUrl = info(99).copy(apkUrl = "")
        val zero = info(0)
        val latest = UpdateManager.chooseLatest(listOf(blankUrl, zero, info(17)))
        assertEquals(17L, latest?.versionCode)
    }

    @Test
    fun returnsNullWhenEmpty() {
        assertNull(UpdateManager.chooseLatest(emptyList()))
    }
}
