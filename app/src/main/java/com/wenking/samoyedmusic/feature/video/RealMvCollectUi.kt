package com.wenking.samoyedmusic.feature.video

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    // Reads are normal account functionality. Only independently unpromoted
    // Provider mutations remain under the existing Debug acceptance gate.
    val writesEnabled = com.wenking.samoyedmusic.BuildConfig.DEBUG && readAuthorized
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
    val current = owner.state
    val matching = when (current) {
        is MvCollectOwnerState.Relation -> current.target == target
        is MvCollectOwnerState.Pending -> current.target == target
        is MvCollectOwnerState.Failed -> current.target == target
        is MvCollectOwnerState.Ambiguous -> current.target == target
        MvCollectOwnerState.Idle -> false
    }
    val known = if (matching && current is MvCollectOwnerState.Relation) current.state else null
    var confirm by remember(ref, context?.accountIdentity, context?.sessionGeneration) {
        mutableStateOf<MvCollectState?>(null)
    }
    if (confirm != null && writesEnabled && target != null) {
        val previous = confirm
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (previous == MvCollectState.Collected) "确认取消 MV 收藏" else "确认收藏 MV") },
            text = { Text("Debug 受控实测：这将真实修改当前 ${selectedBackend?.name} 账号的 MV 收藏关系。仅针对已授权的测试 MV 继续。") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val exact = target ?: return@TextButton
                    if (previous == MvCollectState.Collected) owner.cancel(exact)
                    else if (previous == MvCollectState.NotCollected) owner.collect(exact)
                }) { Text("执行真实操作") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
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
        known == MvCollectState.NotCollected -> if (writesEnabled) "收藏" else "未收藏"
        current is MvCollectOwnerState.Ambiguous && matching -> "结果待核对"
        else -> "状态未知·重试"
    }
    return RealMvCollectUi(
        label = label,
        collected = displayedCollected,
        enabled = readAuthorized && target != null && !pending &&
            (writesEnabled || known == null),
        onToggle = {
            val exact = target
            if (readAuthorized && exact != null && !pending) {
                when (known) {
                    MvCollectState.Collected, MvCollectState.NotCollected ->
                        if (writesEnabled) confirm = known
                    else -> owner.refresh(exact)
                }
            }
        },
    )
}
