package com.wenking.samoyedmusic.playback.oem

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.wenking.samoyedmusic.playback.SystemLyricsPreference

internal fun isBluetoothAudioOutputType(deviceType: Int): Boolean = when (deviceType) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST -> true
    else -> false
}

internal fun shouldProjectLyricTitle(
    preference: SystemLyricsPreference,
    bluetoothAudioConnected: Boolean,
): Boolean = preference.lockScreenLyrics || (preference.carBluetoothLyrics && bluetoothAudioConnected)

internal class BluetoothAudioRouteMonitor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val audioManager = runCatching {
        appContext.getSystemService(AudioManager::class.java)
    }.getOrNull()
    private val mediaRouter = runCatching {
        appContext.getSystemService(MediaRouter::class.java)
    }.getOrNull()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var callback: AudioDeviceCallback? = null
    private var routerCallback: MediaRouter.SimpleCallback? = null
    private var listener: ((Boolean) -> Unit)? = null
    private var lastConnected: Boolean? = null

    fun isBluetoothConnected(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            audioManager?.getAudioDevicesForAttributes(MEDIA_AUDIO_ATTRIBUTES)
                ?.any { isBluetoothAudioOutputType(it.type) } == true
        } else {
            // Connected/paired is not necessarily selected for media playback.
            mediaRouter?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)?.deviceType ==
                MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH
        }
    }.getOrDefault(false)

    fun start(onChanged: (Boolean) -> Unit) {
        stop()
        listener = onChanged
        val current = isBluetoothConnected()
        lastConnected = current
        onChanged(current)

        audioManager?.let { manager ->
            val deviceCallback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = notifyIfChanged()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = notifyIfChanged()
            }
            if (runCatching { manager.registerAudioDeviceCallback(deviceCallback, mainHandler) }.isSuccess) {
                callback = deviceCallback
            }
        }

        mediaRouter?.let { router ->
            val routeCallback = object : MediaRouter.SimpleCallback() {
                override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) =
                    notifyIfChanged()

                override fun onRouteUnselected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) =
                    notifyIfChanged()

                override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) =
                    notifyIfChanged()
            }
            if (runCatching {
                    router.addCallback(
                        MediaRouter.ROUTE_TYPE_LIVE_AUDIO,
                        routeCallback,
                        0,
                    )
                }.isSuccess
            ) {
                routerCallback = routeCallback
            }
        }
    }

    fun stop() {
        val manager = audioManager
        val registeredDeviceCallback = callback
        val router = mediaRouter
        val registeredRouterCallback = routerCallback
        callback = null
        routerCallback = null
        listener = null
        lastConnected = null
        if (manager != null && registeredDeviceCallback != null) {
            runCatching { manager.unregisterAudioDeviceCallback(registeredDeviceCallback) }
        }
        if (router != null && registeredRouterCallback != null) {
            runCatching { router.removeCallback(registeredRouterCallback) }
        }
    }

    private fun notifyIfChanged() {
        val activeListener = listener ?: return
        val current = isBluetoothConnected()
        if (lastConnected == current) return
        lastConnected = current
        activeListener.invoke(current)
    }

    internal companion object {
        val MEDIA_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
