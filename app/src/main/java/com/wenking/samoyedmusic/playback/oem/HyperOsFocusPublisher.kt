// Original isolated adapter over Apache-2.0 HyperNotification focus-api:1.4.
// Constructing a Focus V3 notification does NOT establish OEM whitelist admission.
// Does not replace MediaSession playback notification or add Shizuku/Root.
package com.wenking.samoyedmusic.playback.oem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.xzakota.hyper.notification.focus.FocusNotification
import com.xzakota.hyper.notification.island.model.TextInfo

internal fun buildHyperOsLyricExtras(
    packageName: String,
    title: String,
    currentLine: String,
    nextLine: String?,
): android.os.Bundle = FocusNotification.buildV3 {
    business = "lyric_display"
    isShowNotification = true
    enableFloat = false
    updatable = true
    ticker = currentLine
    aodTitle = currentLine.take(20)
    chatInfo {
        this.title = title
        content = nextLine.orEmpty()
        appIconPkg = packageName
    }
    island {
        islandProperty = 1
        bigIslandArea {
            imageTextInfoLeft {
                type = 1
                textInfo { this.title = title }
            }
            textInfo = TextInfo().apply { this.title = currentLine }
        }
    }
}

internal class HyperOsFocusPublisher(context: Context) {
    private val app = context.applicationContext
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val channel = "samoyed_focus_lyrics_v1"
    private val id = 0x53051

    fun publish(title: String, currentLine: String, nextLine: String?) {
        if (currentLine.isBlank()) return
        ensureChannel()
        val extras = buildHyperOsLyricExtras(
            packageName = app.packageName,
            title = title,
            currentLine = currentLine,
            nextLine = nextLine,
        )
        val notification = Notification.Builder(app, channel)
            .setSmallIcon(app.applicationInfo.icon.takeIf { it != 0 }
                ?: android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(currentLine)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .addExtras(extras)
            .build()
        runCatching { notifications.notify(id, notification) }
        // A successful notify() is NOT proof of Focus/Island acceptance.
    }

    fun clear() = runCatching { notifications.cancel(id) }.let { Unit }

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(channel) != null) return
        notifications.createNotificationChannel(
            NotificationChannel(channel, "Samoyed lyrics",
                NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }
}
