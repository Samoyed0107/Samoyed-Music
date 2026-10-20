package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.download.ActiveManagedDownload
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActiveAction
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import org.junit.Assert.assertEquals
import org.junit.Test

class R37ResumeFailureFeedbackTest {
    @Test fun resumeRejectionReasonReachesTheExistingTaskRowWithoutExposingInternalCodes() {
        val expected = mapOf(
            "AccountUnavailable" to "登录状态失效，未继续下载",
            "UnprovenTaskAccount" to "无法确认原任务账号，文件已保留",
            "AccountMismatch" to "请使用原下载账号继续",
            "SessionChanged" to "账号状态已变化，请重新验证",
            "AccessDenied" to "当前账号无该音质下载权限",
            "AuthorizationUnresolved" to "下载权限尚未验证",
            "SourceUnavailable" to "精确音源暂不可用",
            "RenditionChanged" to "音源信息已变化，文件已保留",
            "PartialMismatch" to "已有文件不兼容，已保留",
            "ExplicitResumeRequired" to "请重试以重新验证下载权限",
        )
        for ((reason, label) in expected) {
            val row = managedDownloadActiveRowPresentation(ActiveManagedDownload(
                managedDownloadId = "fixture", songId = "fixture-song", title = "Fixture", artist = "Artist",
                album = null, artworkUrl = null, durationMs = null, requestedQuality = AudioQuality.Standard,
                resolvedQuality = AudioQuality.Standard, phase = ManagedDownloadActivePhase.FailedTransfer,
                bytesTransferred = 4, expectedBytes = 8, progressFraction = 0.5,
                failureDetail = "ResumeAuthorization:$reason",
            ))
            assertEquals(reason, label, row.statusLabel)
            assertEquals(ManagedDownloadActiveAction.Retry, row.action)
            assertEquals(0.5, row.progressFraction)
        }
    }
}
