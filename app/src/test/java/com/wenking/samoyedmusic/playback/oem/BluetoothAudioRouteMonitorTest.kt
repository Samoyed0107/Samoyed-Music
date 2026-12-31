package com.wenking.samoyedmusic.playback.oem

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.os.Looper
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BluetoothAudioRouteMonitorTest {
    private lateinit var context: Context
    private lateinit var audioManager: AudioManager
    private lateinit var mediaRouter: MediaRouter

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        audioManager = checkNotNull(context.getSystemService(AudioManager::class.java))
        mediaRouter = checkNotNull(context.getSystemService(MediaRouter::class.java))
    }

    @Test
    @Config(sdk = [29, 30, 31, 32])
    fun usesSelectedLegacyRouteRatherThanMerelyAvailableBluetooth() {
        val shadowRouter = Shadows.shadowOf(mediaRouter)
        val monitor = BluetoothAudioRouteMonitor(context)
        assertFalse(monitor.isBluetoothConnected())
        shadowRouter.addBluetoothRoute()
        assertTrue(monitor.isBluetoothConnected())
        // The A2DP route still exists but must no longer trigger lyrics.
        mediaRouter.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, mediaRouter.defaultRoute)
        assertFalse(monitor.isBluetoothConnected())
        shadowRouter.removeBluetoothRoute()
    }

    @Test
    fun ignoresConnectedBluetoothWhenActiveMediaRouteIsSpeakerAndTracksMediaRouterAndDeviceSwitches() {
        val shadowAudioManager = Shadows.shadowOf(audioManager)
        val shadowMediaRouter = Shadows.shadowOf(mediaRouter)

        val speaker = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            .build()
        val a2dp = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            .build()
        val bleHeadset = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLE_HEADSET)
            .build()

        // Bluetooth A2DP is connected in GET_DEVICES_OUTPUTS, but active USAGE_MEDIA route is speaker.
        shadowAudioManager.setOutputDevices(listOf(speaker, a2dp))
        shadowAudioManager.setAudioDevicesForAttributes(
            BluetoothAudioRouteMonitor.MEDIA_AUDIO_ATTRIBUTES,
            ImmutableList.of(speaker),
        )

        val monitor = BluetoothAudioRouteMonitor(context)
        assertFalse(monitor.isBluetoothConnected())

        val events = mutableListOf<Boolean>()
        monitor.start { events += it }
        assertEquals(listOf(false), events)

        // Switching active USAGE_MEDIA route to Bluetooth A2DP and notifying via MediaRouter emits true.
        shadowAudioManager.setAudioDevicesForAttributes(
            BluetoothAudioRouteMonitor.MEDIA_AUDIO_ATTRIBUTES,
            ImmutableList.of(a2dp),
        )
        assertTrue(monitor.isBluetoothConnected())
        shadowMediaRouter.addBluetoothRoute()
        val bluetoothRoute = (0 until mediaRouter.routeCount)
            .map { mediaRouter.getRouteAt(it) }
            .firstOrNull { it.name?.toString() == org.robolectric.shadows.ShadowMediaRouter.BLUETOOTH_DEVICE_NAME }
        if (bluetoothRoute != null) {
            mediaRouter.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, bluetoothRoute)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false, true), events)

        // Switching active USAGE_MEDIA route back to speaker and removing BT route via MediaRouter emits false.
        shadowAudioManager.setAudioDevicesForAttributes(
            BluetoothAudioRouteMonitor.MEDIA_AUDIO_ATTRIBUTES,
            ImmutableList.of(speaker),
        )
        assertFalse(monitor.isBluetoothConnected())
        shadowMediaRouter.removeBluetoothRoute()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false, true, false), events)

        // Switching active USAGE_MEDIA route to BLE Headset and triggering AudioDeviceCallback emits true.
        shadowAudioManager.setAudioDevicesForAttributes(
            BluetoothAudioRouteMonitor.MEDIA_AUDIO_ATTRIBUTES,
            ImmutableList.of(bleHeadset),
        )
        assertTrue(monitor.isBluetoothConnected())
        shadowAudioManager.addOutputDevice(bleHeadset, true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false, true, false, true), events)

        // stop() cleanly unregisters callbacks and suppresses further updates without crashing.
        monitor.stop()
        monitor.stop()

        shadowAudioManager.setAudioDevicesForAttributes(
            BluetoothAudioRouteMonitor.MEDIA_AUDIO_ATTRIBUTES,
            ImmutableList.of(speaker),
        )
        shadowAudioManager.removeOutputDevice(bleHeadset, true)
        shadowMediaRouter.addBluetoothRoute()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false, true, false, true), events)
    }
}
