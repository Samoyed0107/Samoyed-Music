package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality

/**
 * Only successful, newly admitted Standard VIP downloads are silent. Existing
 * task feedback and Standard/128K messages retain their R32 behavior.
 * A null result denotes an admission exception, not a successful enqueue.
 */
internal fun standardDownloadConfirmationFeedback(
    quality: AudioQuality,
    result: ManagedDownloadBatchResult?,
): String? {
    // Unknown is not one of the three selectable VIP download tiers.
    if (quality == AudioQuality.Standard || quality == AudioQuality.Unknown) return when {
        result == null -> "下载验证失败，未开始传输"
        result.newlyAdmittedCount > 0 -> "已开始下载，请在下载管理查看进度"
        result.alreadyDownloadedCount + result.alreadyManagedCount > 0 -> "此音质已有下载记录或任务"
        else -> "下载权益或精确音源未获验证，未开始传输；不会自动重复提交"
    }
    return when {
        result == null -> "下载验证失败，未创建任务"
        result.newlyAdmittedCount > 0 -> null
        result.alreadyDownloadedCount + result.alreadyManagedCount > 0 -> "此音质已有下载记录或任务"
        result.notReadyCount > 0 -> "下载目录尚未准备好，未创建任务"
        result.notRequestableCount > 0 -> "资源身份或会话不可用，未创建任务"
        else -> "会员权益或精确音源未获验证，未创建任务；不会自动重试"
    }
}
