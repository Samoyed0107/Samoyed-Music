package com.wenking.samoyedmusic.feature.player

import org.junit.Assert.assertEquals
import org.junit.Test

class StandardPlayerTimeFormattingTest {
    @Test
    fun elapsedZeroMillisecondsRemainsVisibleAsZeroMinutesZeroSeconds() {
        assertEquals("0:00", formatPlayerTime(0L))
    }
}
