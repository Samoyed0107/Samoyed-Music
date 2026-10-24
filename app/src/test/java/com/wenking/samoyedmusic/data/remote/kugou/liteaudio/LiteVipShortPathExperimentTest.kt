package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LiteVipShortPathExperimentTest {
    @Test fun debugMarkerIsExplicitAndDisabledByDefault() {
        val context = RuntimeEnvironment.getApplication()
        val marker = File(context.filesDir, "debug-lite-vip-short-path-r1.enabled")
        marker.delete()
        assertFalse(LiteVipShortPathExperiment.isEnabled(context))
        assertTrue(marker.createNewFile())
        try {
            assertTrue(LiteVipShortPathExperiment.isEnabled(context))
        } finally {
            marker.delete()
        }
    }
}
