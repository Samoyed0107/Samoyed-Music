package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTextMatchingTest {
    @Test
    fun findsChineseSubstring() {
        assertEquals(
            SearchTextMatch(start = 1, endExclusive = 3),
            findSearchTextMatch("你存在我深深的脑海里", "存在"),
        )
    }

    @Test
    fun latinMatching_isCaseInsensitive() {
        assertEquals(
            SearchTextMatch(start = 5, endExclusive = 7),
            findSearchTextMatch("Take Me Hand", "mE"),
        )
    }

    @Test
    fun blankOrMissingQuery_hasNoMatch() {
        assertNull(findSearchTextMatch("Take Me Hand", "   "))
        assertNull(findSearchTextMatch("Take Me Hand", "other"))
    }
}
