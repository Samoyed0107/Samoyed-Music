package com.wenking.samoyedmusic.feature.localmusic

internal fun LocalRemovalState.terminalNotice(): String? = when (this) {
    LocalRemovalState.Idle,
    is LocalRemovalState.Removing,
    -> null
    is LocalRemovalState.Success -> "已从本地音乐移除。"
    is LocalRemovalState.StorageFailure -> "未能从本地音乐移除，歌曲仍保留在本地音乐中。请稍后重试。"
    is LocalRemovalState.RefreshFailure -> "已从本地音乐移除，但本地音乐列表刷新失败。"
}

/** Consumes each operation's terminal result once while allowing later removals. */
internal class LocalRemovalFeedbackTracker {
    private var terminalConsumed = false

    fun onRemovalAdmitted() {
        terminalConsumed = false
    }

    fun noticeFor(state: LocalRemovalState): String? = when (state) {
        is LocalRemovalState.Removing -> {
            onRemovalAdmitted()
            null
        }
        LocalRemovalState.Idle -> null
        else -> if (terminalConsumed) {
            null
        } else {
            terminalConsumed = true
            state.terminalNotice()
        }
    }
}
