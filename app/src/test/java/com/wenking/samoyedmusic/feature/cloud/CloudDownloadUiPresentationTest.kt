package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmissionOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudDownloadUiPresentationTest {
    @Test
    fun menuPresentation_projectsEveryManagedDownloadPhaseTruthfully() {
        val expected = mapOf(
            ManagedDownloadActivePhase.Starting to "准备下载",
            ManagedDownloadActivePhase.Transferring to "原文件下载中",
            ManagedDownloadActivePhase.Paused to "原文件下载已暂停",
            ManagedDownloadActivePhase.Resuming to "正在继续下载",
            ManagedDownloadActivePhase.FailedTransfer to "原文件下载失败",
            ManagedDownloadActivePhase.FailedPublication to "文件保存失败",
            ManagedDownloadActivePhase.Publishing to "正在保存文件",
        )

        expected.forEach { (phase, label) ->
            val presentation = cloudDownloadMenuPresentation(phase, completed = false, submitting = false)
            assertEquals(label, presentation.label)
            assertFalse(presentation.enabled)
        }
        assertEquals(
            "已下载原文件",
            cloudDownloadMenuPresentation(null, completed = true, submitting = false).label,
        )
        assertEquals(
            "准备下载",
            cloudDownloadMenuPresentation(null, completed = false, submitting = true).label,
        )
        val idle = cloudDownloadMenuPresentation(null, completed = false, submitting = false)
        assertEquals("下载原文件", idle.label)
        assertTrue(idle.enabled)
    }

    @Test
    fun admissionFeedback_isSanitizedAndDoesNotInventVipOrAuthFailures() {
        assertNull(cloudDownloadAdmissionFeedback(ManagedDownloadAdmissionOutcome.Admitted))
        assertEquals(
            "下载状态仍在恢复，请稍后重试。",
            cloudDownloadAdmissionFeedback(ManagedDownloadAdmissionOutcome.NotReady),
        )
        assertEquals(
            "当前云盘原文件暂不可下载。",
            cloudDownloadAdmissionFeedback(ManagedDownloadAdmissionOutcome.NotRequestable),
        )
        val failed = cloudDownloadAdmissionFeedback(
            ManagedDownloadAdmissionOutcome.Failed("HTTP 599 token=secret VIP_REQUIRED"),
        )
        assertEquals("原文件下载暂时无法开始，请稍后重试。", failed)
        assertFalse(failed.orEmpty().contains("token"))
        assertFalse(failed.orEmpty().contains("VIP"))
        assertFalse(failed.orEmpty().contains("登录"))
    }

    @Test
    fun submissionState_preventsDuplicateAdmissionUntilResultFinishes() {
        val state = CloudDownloadSubmissionState()
        assertTrue(state.tryBegin("managed-a"))
        assertFalse(state.tryBegin("managed-a"))
        assertTrue(state.isSubmitting("managed-a"))
        state.finish("managed-a")
        assertFalse(state.isSubmitting("managed-a"))
        assertTrue(state.tryBegin("managed-a"))
    }

    @Test
    fun secondarySongActionCopy_distinguishesCatalogQualityFromCloudOriginalDownload() {
        assertTrue(cloudDownloadToLocalUnavailableReason.contains("普通歌曲"))
        assertTrue(cloudDownloadToLocalUnavailableReason.contains("下载原文件"))
        assertFalse(cloudDownloadToLocalUnavailableReason == "当前版本暂不支持")
    }
}
