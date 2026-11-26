package com.wenking.samoyedmusic.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudABTraceTest {
    @Test fun eventFormattingCorrelatesAttemptWithoutExposingRawIdentity() {
        val occurrence = PlaybackQueueEntryId("account=SECRET_TOKEN https://media.example/?signature=PRIVATE")
        val value = CloudABTrace.format("RESOLVE_RESULT", occurrence, attempt = 17L,
            generation = 17L, state = "Network", backend = "LITE",
            playWhenReady = true, positionMs = 0L, elapsedMs = 250L)
        assertTrue(value.contains("step=RESOLVE_RESULT"))
        assertTrue(value.contains("attempt=17 generation=17"))
        assertTrue(value.contains("backend=LITE wpr=true pos=0 elapsed=250"))
        assertFalse(value.contains("SECRET_TOKEN"))
        assertFalse(value.contains("media.example"))
        assertFalse(value.contains("signature"))
        assertEquals(value, CloudABTrace.format("RESOLVE_RESULT", occurrence, attempt = 17L,
            generation = 17L, state = "Network", backend = "LITE",
            playWhenReady = true, positionMs = 0L, elapsedMs = 250L))
    }

    @Test fun arbitraryStateCannotInjectUrlOrSecrets() {
        val value = CloudABTrace.format("MEDIA_LOAD_ERROR",
            state = "https://test.invalid/?token=SECRET",
            httpStatus = 403)
        assertTrue(value.contains("http=403"))
        assertFalse(value.contains("test.invalid"))
        assertFalse(value.contains("SECRET"))
    }
}
