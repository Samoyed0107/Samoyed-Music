package com.wenking.samoyedmusic.feature.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
    entryKey: Any?,
    owner: MvCollectOwner,
    context: AuthenticatedRequestContext?,
    selectedBackend: KugouBackend?,
): RealMvCollectUi {
    val sharedEntryKey = remember(entryKey) { entryKey ?: Any() }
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
    // semantic ACK correctness. Build type is not a Provider permission.
    val writesEnabled = readAuthorized
    val target = remember(video, readAuthorized) {
        video?.takeIf { readAuthorized }?.let(MvCollectIdentity::fromProviderVideo)
    }
    LaunchedEffect(
        target,
        sharedEntryKey,
        context?.accountIdentity,
        context?.sessionGeneration,
        context?.sessionNamespace,
    ) {
        owner.refreshAuthBinding()
        if (readAuthorized && target != null) {
            owner.refreshForEntry(target, sharedEntryKey)
        }
    }
    return realMvCollectUi(target, owner, readAuthorized, writesEnabled)
}

/** Shared by Single and Fullscreen; all callbacks consult the current Owner state. */
internal fun realMvCollectUi(
    target: MvCollectIdentity?,
    owner: MvCollectOwner,
    readAuthorized: Boolean,
    writesEnabled: Boolean = readAuthorized,
): RealMvCollectUi {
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
    val pending = matching && current is MvCollectOwnerState.Pending && current.desired != null
    val unresolved = current as? MvCollectOwnerState.Ambiguous
    val pendingDesired = if (pending) (current as MvCollectOwnerState.Pending).desired else null
    val visualDesired = pendingDesired ?: unresolved?.desired
    // Visual intent only; the authoritative relation remains in Owner.Relation.
    val displayedCollected = if (visualDesired != null) visualDesired == MvCollectState.Collected
        else known == MvCollectState.Collected
    val label = when {
        !readAuthorized -> "收藏状态不可读取"
        target == null -> "MV 关系待验证"
        pending -> if (pendingDesired == MvCollectState.Collected) "收藏中 · 待确认"
            else if (pendingDesired == MvCollectState.NotCollected) "取消中 · 待确认"
            else "读取中"
        unresolved != null -> "结果未确认 · 点击重试"
        current is MvCollectOwnerState.Failed -> "操作失败 · 点击重试"
        known == MvCollectState.Collected -> "已收藏"
        known == MvCollectState.NotCollected -> "收藏"
        else -> "状态未知 · 点此收藏"
    }
    return RealMvCollectUi(
        label = label,
        collected = displayedCollected,
        enabled = writesEnabled && target != null && !pending,
        onToggle = {
            val exact = target
            if (writesEnabled && exact != null) {
                // A callback can outlive its composition frame. Re-read Pending and
                // the confirmed relation before deciding whether or which write to send.
                when (val latest = owner.projectedState(exact)) {
                    is MvCollectOwnerState.Pending -> if (latest.desired == null) {
                        if (owner.lastConfirmedState(exact) == MvCollectState.Collected) owner.cancel(exact)
                        else owner.collect(exact)
                    }
                    is MvCollectOwnerState.Ambiguous -> when (latest.desired) {
                        MvCollectState.Collected -> owner.collect(exact)
                        MvCollectState.NotCollected -> owner.cancel(exact)
                        MvCollectState.Unknown, null -> owner.refresh(exact)
                    }
                    else -> {
                        val latestKnown = when (latest) {
                            is MvCollectOwnerState.Relation -> latest.state
                            is MvCollectOwnerState.Failed -> latest.observedState.takeUnless {
                                it == MvCollectState.Unknown
                            } ?: owner.lastConfirmedState(exact)
                            else -> owner.lastConfirmedState(exact)
                        }
                        if (latestKnown == MvCollectState.Collected) owner.cancel(exact)
                        else owner.collect(exact)
                    }
                }
            }
        },
    )
}
