package com.wenking.samoyedmusic.feature.download

/**
 * Truthful feedback for the one-Song Lite download confirmation.
 * Admission creates a task, not a completed/verified local file.
 * Never expose provider responses, identifiers, or internal failure strings.
 */
enum class DownloadConfirmationFailureKind {
    Timeout,
    Network,
    AuthRequired,
    AccessRestricted,
    FormatUnsupported,
    ProviderFailure,
}

internal fun liteDownloadConfirmationFeedback(result: ManagedDownloadBatchResult?): String = when {
    result == null -> "下载请求处理失败，未确认创建任务"
    result.newlyAdmittedCount > 0 ->
        "已加入下载任务，请在下载管理查看进度（尚未完成下载）"
    result.alreadyDownloadedCount > 0 -> "此音质已有下载记录，请在下载管理查看"
    result.alreadyManagedCount > 0 -> "此音质已有下载任务，请在下载管理查看"
    result.notReadyCount > 0 -> "下载目录尚未准备好，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.Timeout ->
        "下载请求超时，请稍后重试，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.Network ->
        "网络连接异常，无法获取下载地址，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.AuthRequired ->
        "登录状态已失效，请重新登录后重试，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.AccessRestricted ->
        "当前账号或音源权限不支持下载此音质，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.FormatUnsupported ->
        "音源格式不受支持或无法验证，未创建任务"
    result.primaryFailureKind == DownloadConfirmationFailureKind.ProviderFailure ->
        "音源服务暂时拒绝或返回异常，请稍后重试，未创建任务"
    result.notRequestableCount > 0 -> "当前资源身份、会话或下载权限不可用，未创建任务"
    result.admissionFailedCount > 0 -> "下载准入失败，未能获取有效音源，未创建任务"
    else -> "未创建下载任务，请检查资源与登录状态"
}
