package com.wenking.samoyedmusic.feature.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileBackgroundTransportTest {
    @Test fun deniedHttpTriesSameAddressOverHttpsWithoutChangingSignedQuery() {
        val before = "http://image.example.org/path/pic.jpg?sig=AA%2Fbc%3D&size=240"
        val result = chooseProfileBackgroundTransport(before) { false }
        assertEquals("https://image.example.org/path/pic.jpg?sig=AA%2Fbc%3D&size=240", result.url)
        assertEquals(false, result.cleartextAllowed)
        assertTrue(result.httpsUpgradeAttempted)
    }

    @Test fun permittedHttpIsUnchanged() {
        val raw = "http://legacy.example.org/image.jpg"
        val result = chooseProfileBackgroundTransport(raw) { it == "legacy.example.org" }
        assertEquals(raw, result.url)
        assertEquals(true, result.cleartextAllowed)
        assertFalse(result.httpsUpgradeAttempted)
    }

    @Test fun httpsAndMissingAreUnchangedWithoutPolicyQueries() {
        val result = chooseProfileBackgroundTransport("https://image.example.org/x") {
            throw AssertionError("policy check unnecessary")
        }
        assertEquals("https://image.example.org/x", result.url)
        assertNull(result.cleartextAllowed)
        assertFalse(result.httpsUpgradeAttempted)
        assertNull(chooseProfileBackgroundTransport(null) { false }.url)
    }
}
