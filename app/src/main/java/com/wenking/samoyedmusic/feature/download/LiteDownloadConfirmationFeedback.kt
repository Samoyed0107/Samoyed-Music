package com.wenking.samoyedmusic.feature.download

/**
 * Truthful feedback for the one-Song Lite download confirmation.
 * Admission creates a task, not a completed/verified local file.
 * Never expose provider responses, identifiers, or internal failure strings.
 */
internal fun liteDownloadConfirmationFeedback(result: ManagedDownloadBatchResult?): String = when {
    result == null -> "下载请求处理失败，未确认创建任务"
    result.newlyAdmittedCount > 0 ->
        "已加入下载任务，请在下载管理查看进度（尚未完成下载）"
    result.alreadyDownloadedCount > 0 -> "此音质已有下载记录，请在下载管理查看"
    result.alreadyManagedCount > 0 -> "此音质已有下载任务，请在下载管理查看"
    result.notReadyCount > 0 -> "下载目录尚未准备好，未创建任务"
    result.notRequestableCount > 0 -> "当前资源身份、会话或下载权限不可用，未创建任务"
    result.admissionFailedCount > 0 -> "下载准入失败，权益或精确音源未获验证，未创建任务"
    else -> "未创建下载任务，请检查资源与登录状态"
}
