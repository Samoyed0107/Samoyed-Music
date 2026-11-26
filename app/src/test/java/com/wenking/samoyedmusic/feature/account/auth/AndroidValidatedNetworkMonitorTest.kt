package com.wenking.samoyedmusic.feature.account.auth

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNetwork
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

    @Test
    fun authenticationAndPlaybackShareOneCallbackAndPlaybackSeesValidatedHandoff() {
        val application = RuntimeEnvironment.getApplication()
        val connectivity = Shadows.shadowOf(application.getSystemService(ConnectivityManager::class.java))
        connectivity.setActiveNetworkInfo(null)
        val auth = AndroidValidatedNetworkMonitor(application)
        val playback = AndroidValidatedNetworkMonitor(application, includeValidatedHandoffs = true)
        var authRegains = 0
        var playbackRegains = 0
        try {
            auth.start { authRegains++ }
            playback.start { playbackRegains++ }
            val callback = connectivity.networkCallbacks.single()
            val wifi = ShadowNetwork.newInstance(10)
            val mobile = ShadowNetwork.newInstance(11)
            val internet = ShadowNetworkCapabilities.newInstance()
            Shadow.extract<ShadowNetworkCapabilities>(internet).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = ShadowNetworkCapabilities.newInstance()
            Shadow.extract<ShadowNetworkCapabilities>(validated).apply {
                addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            callback.onAvailable(wifi)
            callback.onCapabilitiesChanged(wifi, internet)
            assertFalse(playback.hasValidatedNetwork())
            assertEquals(0, playbackRegains)
            callback.onCapabilitiesChanged(wifi, validated)
            assertEquals(1, authRegains)
            assertEquals(1, playbackRegains)

            callback.onAvailable(mobile)
            callback.onCapabilitiesChanged(wifi, validated)
            assertFalse(playback.hasValidatedNetwork())
            callback.onCapabilitiesChanged(mobile, validated)
            callback.onLost(wifi)
            assertTrue(playback.hasValidatedNetwork())
            assertEquals(1, authRegains)
            assertEquals(2, playbackRegains)

            auth.stop()
            assertEquals(1, connectivity.networkCallbacks.size)
            callback.onLost(mobile)
            callback.onAvailable(wifi)
            callback.onCapabilitiesChanged(wifi, validated)
            assertEquals(1, authRegains)
            assertEquals(3, playbackRegains)
        } finally {
            auth.stop()
            playback.stop()
        }
        assertTrue(connectivity.networkCallbacks.isEmpty())
    }
}
