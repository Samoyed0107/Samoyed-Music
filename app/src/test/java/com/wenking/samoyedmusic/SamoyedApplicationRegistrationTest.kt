package com.wenking.samoyedmusic

import android.content.Context
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SamoyedApplicationRegistrationTest {
    @Test fun manifestApplicationExposesSharedCoordinatorWithoutStartupRegistration() = runBlocking {
        // Deliberately use the merged manifest, without a Config application override.
        val application = RuntimeEnvironment.getApplication()
        assertTrue("Manifest must instantiate SamoyedApplication", application is SamoyedApplication)
        val app = application as SamoyedApplication
        val prefs = app.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
        assertTrue("Startup must not create or register a device", prefs.all.isEmpty())
        val coordinator = app.liteProductionRegistration
        assertSame(coordinator, (app.applicationContext as SamoyedApplication).liteProductionRegistration)
        assertTrue("Dependency lookup must not create device identity", prefs.all.isEmpty())

        // Existing device data must be reused without a 529 transport or identity replacement.
        assertTrue(prefs.edit().putString("install_uuid", "existing-install")
            .putString("mid", "123456789012345")
            .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED")
            .putString("dfid", "provider-issued-dfid").commit())
        val before = prefs.all.toMap()
        assertEquals(LiteProductionRegistrationResult.ALREADY_REGISTERED,
            coordinator.ensureDeviceRegisteredForAccountWrite())
        assertEquals(before, prefs.all)
    }
}
