package com.wenking.samoyedmusic.feature.account.auth

import android.net.NetworkCapabilities
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class AndroidValidatedNetworkMonitorTest {
    @Test
    fun internetWithoutAndroidValidation_doesNotTriggerAuthenticatedRecovery() {
        val capabilities = ShadowNetworkCapabilities.newInstance()
        Shadow.extract<ShadowNetworkCapabilities>(capabilities)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

        assertFalse(AndroidValidatedNetworkMonitor.isValidated(capabilities))
    }

    @Test
    fun internetWithAndroidValidation_isEligibleForAuthenticatedRecovery() {
        val capabilities = ShadowNetworkCapabilities.newInstance()
        Shadow.extract<ShadowNetworkCapabilities>(capabilities).apply {
            addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        assertTrue(AndroidValidatedNetworkMonitor.isValidated(capabilities))
    }
}
