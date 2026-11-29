package com.wenking.samoyedmusic.feature.discover

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverGreetingTest {
    @Test fun localClockBoundaries() {
        val cases = mapOf(
            0 to "晚上好", 299 to "晚上好",
            300 to "早上好", 539 to "早上好",
            540 to "上午好", 689 to "上午好",
            690 to "中午好", 809 to "中午好",
            810 to "下午好", 1109 to "下午好",
            1110 to "晚上好", 1439 to "晚上好",
        )
        cases.forEach { (minute, greeting) -> assertEquals(greeting, discoverGreetingForMinute(minute)) }
    }
}
