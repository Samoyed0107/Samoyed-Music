package com.wenking.samoyedmusic.feature.download

import org.junit.Assert.assertTrue
import org.junit.Test

class LiteDownloadConfirmationFeedbackTest {
    private fun batch(
        admitted: Int = 0, downloaded: Int = 0, managed: Int = 0,
        notRequestable: Int = 0, failed: Int = 0, notReady: Int = 0,
    ) = ManagedDownloadBatchResult(1, admitted, downloaded, managed, notRequestable, failed, notReady)

    @Test fun eachTypedOutcomeHasTruthfulNonSilentFeedback() {
        assertTrue(liteDownloadConfirmationFeedback(batch(admitted = 1)).contains("下载任务"))
        assertTrue(liteDownloadConfirmationFeedback(batch(admitted = 1)).contains("尚未完成"))
        assertTrue(liteDownloadConfirmationFeedback(batch(downloaded = 1)).contains("下载记录"))
        assertTrue(liteDownloadConfirmationFeedback(batch(managed = 1)).contains("已有下载任务"))
        assertTrue(liteDownloadConfirmationFeedback(batch(notReady = 1)).contains("目录尚未准备好"))
        assertTrue(liteDownloadConfirmationFeedback(batch(notRequestable = 1)).contains("不可用"))
        assertTrue(liteDownloadConfirmationFeedback(batch(failed = 1)).contains("准入失败"))
        assertTrue(liteDownloadConfirmationFeedback(null).contains("处理失败"))
        assertTrue(liteDownloadConfirmationFeedback(batch()).contains("未创建"))
    }

    @Test fun feedbackNeverReportsCompletedOrExposesProviderInternals() {
        val results = listOf(null, batch(admitted = 1), batch(downloaded = 1),
            batch(managed = 1), batch(notReady = 1),
            batch(notRequestable = 1), batch(failed = 1))
        results.map(::liteDownloadConfirmationFeedback).forEach { message ->
            assertTrue(message.isNotBlank())
            assertTrue(!message.contains("下载成功"))
            assertTrue(!message.contains("Token", ignoreCase = true))
            assertTrue(!message.contains("Hash", ignoreCase = true))
        }
    }
}
