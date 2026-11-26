package com.wenking.samoyedmusic.playback.oem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import dev.cameleonnbss.originostoolkit.core.OriginIsland

internal fun originOsSuperXOperation(activeTrackKey: String?, nextTrackKey: String): Int =
    if (activeTrackKey == nextTrackKey) 1 else 0

internal class OriginOsSuperXPublisher(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val channelId = "samoyed_origin_lyrics_v1"
    private val notificationId = 0x53052
    private var activeTrackKey: String? = null

    fun publish(trackKey: String, title: String, artist: String, currentLine: String) {
        if (trackKey.isBlank() || currentLine.isBlank()) return
        ensureChannel()
        val operation = originOsSuperXOperation(activeTrackKey, trackKey)
        val extras = OriginIsland.buildExtras(
            OriginIsland.Request(
                id = notificationId,
                title = title,
                content = currentLine,
                subText = artist.takeIf(String::isNotBlank),
                leftText = title,
                rightText = currentLine,
                template = OriginIsland.OriginIslandTemplate.ICON_TEXT,
            )
        ).apply {
            putInt("notification.superx.operation", operation)
            putString("notification.superx.scene", OriginIsland.SCENE)
        }
        val smallIcon = app.applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_media_play
        val notification = Notification.Builder(app, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(currentLine)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .addExtras(extras)
            .build()
        runCatching { manager.notify(notificationId, notification) }
        activeTrackKey = trackKey
    }

    fun clear() {
        if (activeTrackKey == null) return
        ensureChannel()
        runCatching {
            manager.notify(
                notificationId,
                Notification.Builder(app, channelId)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setOnlyAlertOnce(true)
                    .addExtras(
                        OriginIsland.buildEndExtras().apply {
                            putString("notification.superx.scene", OriginIsland.SCENE)
                        },
                    )
                    .build(),
            )
            manager.cancel(notificationId)
        }
        activeTrackKey = null
    }

    private fun ensureChannel() {
        if (manager.getNotificationChannel(channelId) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                channelId,
                "Samoyed OriginOS lyrics",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Optional OriginOS SuperX lyric updates"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
    }

}
