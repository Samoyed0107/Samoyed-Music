package com.wenking.samoyedmusic.feature.download

import android.content.pm.ApplicationInfo
import com.wenking.samoyedmusic.data.remote.kugou.download.StandardVipProviderPreparationPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StandardVipProductionAssemblyTest {
    @Test fun bothDebugAndNonDebugBuildsAssembleTheSupportedPreparationPort() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.applicationInfo
        val originalFlags = info.flags
        try {
            info.flags = originalFlags or ApplicationInfo.FLAG_DEBUGGABLE
            val debugPort = productionStandardVipPreparationPort(app)
            info.flags = originalFlags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
            val releasePort = productionStandardVipPreparationPort(app)
            assertTrue(debugPort is StandardVipProviderPreparationPort)
            assertEquals(debugPort.javaClass, releasePort.javaClass)
            assertTrue(releasePort.supported)
        } finally {
            info.flags = originalFlags
        }
    }
}
