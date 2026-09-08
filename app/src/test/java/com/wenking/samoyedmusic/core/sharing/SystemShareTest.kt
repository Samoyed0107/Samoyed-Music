package com.wenking.samoyedmusic.core.sharing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemShareTest {
    @Test
    fun videoPayloadUsesCurrentMetadataAndDoesNotFabricateAUrl() {
        val payload = textSharePayload(
            title = "夜色漫游",
            creator = "林岚",
            chooserTitle = "分享视频",
        )

        assertEquals("夜色漫游", payload.subject)
        assertEquals("夜色漫游 · 林岚", payload.text)
        assertFalse(payload.text.contains("http"))
    }

    @Test
    fun ownedStableUrlIsIncludedWithoutChangingMetadata() {
        val payload = textSharePayload("MV", "Artist", "Share", "https://example.test/video/1")

        assertTrue(payload.text.startsWith("MV · Artist"))
        assertTrue(payload.text.endsWith("https://example.test/video/1"))
    }
}
