package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOperationScope
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.account.write.operationScopeOrNull
import com.wenking.samoyedmusic.feature.account.write.acknowledgedPlaylistSave

internal data class PlaylistFavoritePresentation(
    val visible: Boolean,
    val selected: Boolean,
    val enabled: Boolean,
    val label: String,
    val refreshOnly: Boolean = false,
    val acknowledgedScope: AccountWriteOperationScope? = null,
)

internal fun playlistFavoritePresentation(
    available: Boolean,
    saved: Boolean,
    writePending: Boolean,
    writeState: AccountWriteState,
    context: AuthenticatedRequestContext?,
    targetKey: String,
    membershipRefreshing: Boolean = true,
): PlaylistFavoritePresentation {
    val normal = PlaylistFavoritePresentation(available, saved, available && !writePending,
        if (saved) "已收藏" else "收藏")
    context ?: return normal
    val scope = writeState.operationScopeOrNull?.takeIf {
        it.accountIdentity == context.accountIdentity && it.sessionGeneration == context.sessionGeneration &&
            it.namespace == context.sessionNamespace && context.sessionGeneration.namespace == it.namespace &&
            it.targetKey == targetKey
    } ?: return normal
    val desired = when (scope.operationKind) {
        "playlist_save" -> true
        "playlist_unsave", "lite_playlist_unsave" -> false
        else -> return normal
    }
    return when (writeState) {
        is AccountWriteState.Pending -> PlaylistFavoritePresentation(true, desired, false,
            if (desired) "收藏中 · 待确认" else "取消中 · 待确认")
        is AccountWriteState.Succeeded, is AccountWriteState.Ambiguous -> {
            if (available && saved == desired) normal.copy(acknowledgedScope = scope)
            else if (writeState.acknowledgedPlaylistSave(context, targetKey) != null) {
                PlaylistFavoritePresentation(true, true, !writePending, "已收藏")
            }
            else if (writeState is AccountWriteState.Ambiguous) {
                if (membershipRefreshing) {
                    PlaylistFavoritePresentation(true, desired, false, "正在核对…", refreshOnly = true)
                } else {
                    PlaylistFavoritePresentation(true, desired, !writePending, "结果待核对 · 点击核对", refreshOnly = true)
                }
            } else if (membershipRefreshing) {
                PlaylistFavoritePresentation(true, desired, false, if (desired) "已收藏" else "收藏")
            } else PlaylistFavoritePresentation(true, desired, !writePending,
                if (desired) "已收藏 · 点击同步" else "已取消 · 点击同步", refreshOnly = true)
        }
        else -> normal
    }
}
