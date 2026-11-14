package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.write.AccountWriteState
import com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult
import com.wenking.samoyedmusic.feature.account.write.operationScopeOrNull

/** A terminal result can arrive without Compose ever rendering its Pending frame. */
internal fun albumCollectionWriteOutcome(
    state: AccountWriteState,
    context: AuthenticatedRequestContext?,
    catalogAlbum: RemoteCatalogRef?,
    afterGeneration: Long,
    desired: Boolean,
): AccountWriteOutcome? {
    context ?: return null
    catalogAlbum ?: return null
    val scope = state.operationScopeOrNull ?: return null
    val kind = if (!desired) "album_uncollect" else
        if (context.sessionNamespace == KugouSessionNamespace.LITE) "lite_album_collect" else "album_collect"
    if (scope.accountIdentity != context.accountIdentity ||
        scope.sessionGeneration != context.sessionGeneration ||
        scope.namespace != context.sessionNamespace ||
        context.sessionGeneration.namespace != context.sessionNamespace ||
        scope.targetKey != catalogAlbum.canonicalId() ||
        scope.operationKind != kind || scope.operationGeneration <= afterGeneration
    ) return null
    val result = when (state) {
        is AccountWriteState.Succeeded -> state.result
        is AccountWriteState.Failed -> state.result
        is AccountWriteState.Ambiguous -> state.result
        is AccountWriteState.Partial -> state.result
        else -> return null
    }
    return (result as? AccountWritePublishedResult.Single)?.outcome
}

internal data class AlbumCollectionVisuals(
    val selected: Boolean,
    val label: String,
    val canSubmit: Boolean,
    val refreshOnly: Boolean,
)

/** Local Album presentation only; confirmed relation remains owned by the read/write repositories. */
internal fun albumCollectionVisuals(
    confirmedCollected: Boolean?,
    desired: Boolean?,
    outcome: AccountWriteOutcome?,
    refreshing: Boolean = false,
): AlbumCollectionVisuals {
    val failed = outcome is AccountWriteOutcome.Failed
    val visibleDesired = desired.takeUnless { failed }
    val awaitingReadback = visibleDesired != null && outcome != null && !failed
    return AlbumCollectionVisuals(
        selected = visibleDesired ?: (confirmedCollected == true),
        label = when {
            outcome is AccountWriteOutcome.Succeeded && visibleDesired != null ->
                if (visibleDesired) "已收藏" else "收藏"
            refreshing -> "正在核对收藏状态…"
            failed -> "收藏操作失败 · 重试"
            awaitingReadback && outcome == AccountWriteOutcome.Ambiguous -> "收藏结果待核对 · 点此刷新"
            awaitingReadback -> "正在同步收藏状态 · 点此刷新"
            visibleDesired == true -> "收藏中 · 待确认"
            visibleDesired == false -> "取消收藏中 · 待确认"
            confirmedCollected == true -> "已收藏"
            confirmedCollected == false -> "收藏"
            else -> "收藏状态待核对 · 点此收藏"
        },
        canSubmit = (visibleDesired == null || outcome is AccountWriteOutcome.Succeeded) && !refreshing,
        refreshOnly = awaitingReadback && outcome !is AccountWriteOutcome.Succeeded && !refreshing,
    )
}
