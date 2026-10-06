package com.wenking.samoyedmusic.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouBackendPreferenceTest {
    @Test
    fun missingOrMalformedPersistence_defaultsToStandardAndNeverGuessesLite() {
        assertEquals(KugouBackendPreferenceState(KugouBackend.STANDARD, 0L), decodeKugouBackendPreferenceState(null, null, null))
        assertEquals(KugouBackendPreferenceState(KugouBackend.STANDARD, 0L), decodeKugouBackendPreferenceState(999, "lite", 41L))
        assertEquals(KugouBackendPreferenceState(KugouBackend.STANDARD, 0L), decodeKugouBackendPreferenceState(1, "unknown", 41L))
        assertEquals(KugouBackendPreferenceState(KugouBackend.LITE, 7L), decodeKugouBackendPreferenceState(1, "lite", 7L))
    }

    @Test
    fun sameBackendIsNoOpAndChangePersistsBeforePublication() {
        val persistence = RecordingPersistence(KugouBackendPreferenceState(KugouBackend.STANDARD, 3L))
        val owner = KugouBackendPreferenceOwner(persistence)
        persistence.owner = owner
        assertFalse(owner.setBackend(KugouBackend.STANDARD))
        assertEquals(0, persistence.writeCount)
        assertTrue(owner.setBackend(KugouBackend.LITE))
        assertEquals(KugouBackendPreferenceState(KugouBackend.LITE, 4L), persistence.lastWritten)
        assertEquals(KugouBackendPreferenceState(KugouBackend.LITE, 4L), owner.current)
        assertEquals(KugouBackendPreferenceState(KugouBackend.STANDARD, 3L), persistence.ownerValueAtWrite)
    }

    @Test(expected = IllegalStateException::class)
    fun failedPersistenceDoesNotPublishNewBackend() {
        val persistence = RecordingPersistence(KugouBackendPreferenceState(KugouBackend.STANDARD, 9L), false)
        val owner = KugouBackendPreferenceOwner(persistence)
        persistence.owner = owner
        try {
            owner.setBackend(KugouBackend.LITE)
        } finally {
            assertEquals(KugouBackendPreferenceState(KugouBackend.STANDARD, 9L), owner.current)
        }
    }

    private class RecordingPersistence(
        private val initial: KugouBackendPreferenceState,
        private val writeSucceeds: Boolean = true,
    ) : KugouBackendPreferencePersistence {
        var writeCount = 0
        var lastWritten: KugouBackendPreferenceState? = null
        var owner: KugouBackendPreferenceOwner? = null
        var ownerValueAtWrite: KugouBackendPreferenceState? = null
        override fun read(): KugouBackendPreferenceState = initial
        override fun write(state: KugouBackendPreferenceState): Boolean {
            writeCount += 1
            lastWritten = state
            ownerValueAtWrite = owner?.current
            return writeSucceeds
        }
    }
}
