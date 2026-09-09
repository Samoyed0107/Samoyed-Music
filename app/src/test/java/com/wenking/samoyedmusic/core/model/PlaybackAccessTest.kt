package com.wenking.samoyedmusic.core.model

import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlaybackAccessTest {
    @Test
    fun unresolvedIsDistinctFromEveryPreviouslyKnownAccessState() {
        assertNotEquals(PlaybackAccess.Free, PlaybackAccess.Unresolved)
        assertNotEquals(PlaybackAccess.VipRequired, PlaybackAccess.Unresolved)
        assertNotEquals(PlaybackAccess.Unavailable("not licensed"), PlaybackAccess.Unresolved)
    }
}
