package com.wenking.samoyedmusic.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectIdentity
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwner
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwnerState
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectState

/** Only trusted Provider-backed MV identity may reach the real relation Owner. */
internal data class RealMvCollectUi(
    val label: String,
    val collected: Boolean,
    val enabled: Boolean,
    val onToggle: () -> Unit,
)

@Composable
internal fun rememberRealMvCollectUi(
    video: Video?,
    relationSongRef: RemoteCatalogRef?,
    owner: MvCollectOwner,
    context: AuthenticatedRequestContext?,
    selectedBackend: KugouBackend?,
): RealMvCollectUi {
    val ref = video?.remoteRef
    val selectedNamespace = when (selectedBackend) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
        null -> null
    }
    val readAuthorized =
        selectedNamespace != null && context != null &&
        context.sessionNamespace == selectedNamespace &&
        context.sessionGeneration.namespace == selectedNamespace
    // The Provider relation contract already owns auth, identity, admission, ACK and
    // read-back correctness. Build type is not a Provider permission.
    val writesEnabled = readAuthorized
    val target by produceState<MvCollectIdentity?>(
        null, ref, relationSongRef, video?.title, readAuthorized,
    ) {
        value = if (!readAuthorized || ref == null) null else {
            // A real provider song-to-MV relation is stronger than a catalog
            // title search. Search is a bounded fallback and requires exact ID equality.
            if (relationSongRef != null) {
                MvCollectIdentity.fromTrustedProviderSongRelation(relationSongRef, ref)
            } else {
                selectedBackend?.let { backend ->
                    video?.title?.let { MvCollectIdentity.fromTrustedSearch(it, backend, ref) }
                }
            }
        }
    }
    LaunchedEffect(
        target,
        context?.accountIdentity,
        context?.sessionGeneration,
        context?.sessionNamespace,
    ) {
        owner.refreshAuthBinding()
        if (readAuthorized && target != null) owner.refresh(requireNotNull(target))
    }
    val current = target?.let(owner::projectedState) ?: MvCollectOwnerState.Idle
    val matching = when (current) {
        is MvCollectOwnerState.Relation -> current.target == target
        is MvCollectOwnerState.Pending -> current.target == target
        is MvCollectOwnerState.Failed -> current.target == target
        is MvCollectOwnerState.Ambiguous -> current.target == target
        MvCollectOwnerState.Idle -> false
    }
    val known = when {
        matching && current is MvCollectOwnerState.Relation -> current.state
        matching && current is MvCollectOwnerState.Failed && current.observedState != MvCollectState.Unknown ->
            current.observedState
        target != null -> target?.let(owner::lastConfirmedState)
        else -> null
    }
    val pending = matching && current is MvCollectOwnerState.Pending
    val pendingDesired = if (pending) (current as MvCollectOwnerState.Pending).desired else null
    // Visual intent only; the authoritative relation remains in Owner.Relation.
    val displayedCollected = if (pendingDesired != null) pendingDesired == MvCollectState.Collected
        else known == MvCollectState.Collected
    val label = when {
        !readAuthorized -> "收藏状态不可读取"
        target == null -> "MV 关系待验证"
        pending -> if (pendingDesired == MvCollectState.Collected) "收藏中 · 待确认"
            else if (pendingDesired == MvCollectState.NotCollected) "取消中 · 待确认"
            else "读取中"
        known == MvCollectState.Collected -> "已收藏"
        known == MvCollectState.NotCollected -> "收藏"
        current is MvCollectOwnerState.Ambiguous && matching -> "结果待核对 · 点此收藏"
        else -> "状态未知 · 点此收藏"
    }
    return RealMvCollectUi(
        label = label,
        collected = displayedCollected,
        enabled = writesEnabled && target != null && !pending,
        onToggle = {
            val exact = target
            if (writesEnabled && exact != null && !pending) {
                when (known) {
                    MvCollectState.Collected -> owner.cancel(exact)
                    MvCollectState.NotCollected,
                    MvCollectState.Unknown,
                    null,
                    -> owner.collect(exact)
                }
            }
        },
    )
}
