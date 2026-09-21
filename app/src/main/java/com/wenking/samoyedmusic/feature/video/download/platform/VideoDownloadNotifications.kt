package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId

internal const val VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_ID = "video_downloads"
private const val VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_NAME = "Video downloads"
internal const val VIDEO_DOWNLOAD_CANCEL_ACTION = "com.wenking.samoyedmusic.action.CANCEL_VIDEO_DOWNLOAD"

internal class VideoDownloadNotificationFactory(context: Context) {
    private val applicationContext = context.applicationContext
    private val notificationManager = requireNotNull(applicationContext.getSystemService(NotificationManager::class.java))

    fun ensureChannel() {
        notificationManager.createNotificationChannel(
            NotificationChannel(
                VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_ID,
                VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    fun running(
        operationId: VideoDownloadOperationId,
        presentationTitle: String?,
    ): Notification {
        ensureChannel()
        val cancelIntent = Intent(applicationContext, VideoDownloadCancelReceiver::class.java)
            .setAction(VIDEO_DOWNLOAD_CANCEL_ACTION)
            .setData(Uri.parse("samoyedmusic://video-download/cancel/${Uri.encode(operationId.value)}"))
            .putExtra(VIDEO_DOWNLOAD_OPERATION_ID_KEY, operationId.value)
        val cancelPendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            0,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val content = presentationTitle
            ?.takeIf(String::isNotBlank)
            ?.let { "Downloading $it" }
            ?: "Video download is running"
        return Notification.Builder(applicationContext, VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Samoyed Music video download")
            .setContentText(content)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Cancel", cancelPendingIntent).build())
            .build()
    }
}

/**
 * Notification ids are platform metadata only. A process-local ownership table explicitly probes
 * integer collisions instead of treating a truncated hash as unique durable identity.
 */
internal class VideoDownloadNotificationIdRegistry(
    private val candidateFor: (VideoDownloadOperationId) -> Int = ::stableVideoDownloadNotificationId,
) {
    private data class Entry(val id: Int, var leases: Int)

    private val operationToEntry = linkedMapOf<VideoDownloadOperationId, Entry>()
    private val idToOperation = linkedMapOf<Int, VideoDownloadOperationId>()

    @Synchronized
    fun acquire(operationId: VideoDownloadOperationId): Int {
        operationToEntry[operationId]?.let { entry ->
            entry.leases += 1
            return entry.id
        }
        var candidate = candidateFor(operationId).let { if (it <= 0) 1 else it }
        val start = candidate
        while (true) {
            val owner = idToOperation[candidate]
            if (owner == null || owner == operationId) {
                operationToEntry[operationId] = Entry(candidate, leases = 1)
                idToOperation[candidate] = operationId
                return candidate
            }
            candidate = if (candidate == Int.MAX_VALUE) 1 else candidate + 1
            check(candidate != start) { "No notification id remains for Video Download execution." }
        }
    }

    @Synchronized
    fun release(operationId: VideoDownloadOperationId) {
        val entry = operationToEntry[operationId] ?: return
        check(entry.leases > 0)
        entry.leases -= 1
        if (entry.leases == 0) {
            operationToEntry.remove(operationId)
            idToOperation.remove(entry.id, operationId)
        }
    }
}
