package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StandardDownloadConfirmationFeedbackTest {
    private fun batch(admitted: Int = 0, downloaded: Int = 0, managed: Int = 0,
                      failed: Int = 0, notReady: Int = 0, notRequestable: Int = 0) =
        ManagedDownloadBatchResult(1, admitted, downloaded, managed, notRequestable, failed, notReady)

    @Test fun allThreeVipTiersSilentlyEnqueue() {
        for (quality in listOf(AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)) {
            assertNull(standardDownloadConfirmationFeedback(quality, batch(admitted = 1)))
            assertNotNull(standardDownloadConfirmationFeedback(quality, batch(failed = 1)))
            assertNotNull(standardDownloadConfirmationFeedback(quality, null))
            assertEquals("此音质已有下载记录或任务",
                standardDownloadConfirmationFeedback(quality, batch(managed = 1)))
            assertEquals("此音质已有下载记录或任务",
                standardDownloadConfirmationFeedback(quality, batch(downloaded = 1)))
        }
    }

    @Test fun failedVipConfirmationHasOneAccurateMessage() {
        assertEquals("下载目录尚未准备好，未创建任务",
            standardDownloadConfirmationFeedback(AudioQuality.HiRes, batch(notReady = 1)))
        assertEquals("资源身份或会话不可用，未创建任务",
            standardDownloadConfirmationFeedback(AudioQuality.SuperQuality, batch(notRequestable = 1)))
        assertEquals("会员权益或精确音源未获验证，未创建任务；不会自动重试",
            standardDownloadConfirmationFeedback(AudioQuality.HighQuality, batch(failed = 1)))
    }

    @Test fun standard128kKeepsOriginalResultFeedback() {
        assertEquals("已开始下载，请在下载管理查看进度",
            standardDownloadConfirmationFeedback(AudioQuality.Standard, batch(admitted = 1)))
        assertEquals("此音质已有下载记录或任务",
            standardDownloadConfirmationFeedback(AudioQuality.Standard, batch(downloaded = 1)))
        assertEquals("下载验证失败，未开始传输",
            standardDownloadConfirmationFeedback(AudioQuality.Standard, null))
        assertEquals("下载权益或精确音源未获验证，未开始传输；不会自动重复提交",
            standardDownloadConfirmationFeedback(AudioQuality.Standard, batch(failed = 1)))
        assertEquals("已开始下载，请在下载管理查看进度",
            standardDownloadConfirmationFeedback(AudioQuality.Unknown, batch(admitted = 1)))
    }
}
