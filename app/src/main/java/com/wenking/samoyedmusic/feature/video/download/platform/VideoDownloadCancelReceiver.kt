package com.wenking.samoyedmusic.feature.video.download.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VideoDownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != VIDEO_DOWNLOAD_CANCEL_ACTION) return
        val operationId = intent.getStringExtra(VIDEO_DOWNLOAD_OPERATION_ID_KEY)
            ?.let { runCatching { VideoDownloadOperationId(it) }.getOrNull() }
            ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ProductionVideoDownloadGraph.get(context).cancellationHost.cancel(operationId)
            } finally {
                pending.finish()
            }
        }
    }
}
