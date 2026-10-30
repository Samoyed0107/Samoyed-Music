package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadOption
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadQualityState
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadQualitySurface
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistDownloadScope
import com.wenking.samoyedmusic.feature.playlist.playlistDownloadQualityLabel

/**
 * Native Lite Album adapter for the shared download-quality picker.
 *
 * Album provider-native identity remains native: the adapter uses stable native keys only as picker
 * row keys and never fabricates a canonical Song/MixSongID.
 */
@Composable
internal fun LiteAlbumDownloadConfirmation(
    candidates: List<LiteAlbumDownloadCandidate>,
    repository: DownloadQualityCapabilityRepository = KugouDownloadQualityCapabilityRepository(),
    onConfirm: (List<LiteAlbumDownloadCandidate>, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    durableStateByNativeKey: Map<String, DownloadQualityDurableState> = emptyMap(),
) {
    val request = remember(candidates) {
        PlaylistDownloadRequest(
            scope = PlaylistDownloadScope.Selection,
            trackIds = candidates.map { it.identity.stableKey },
        )
    }
    var checks by remember(candidates, repository) {
        mutableStateOf<List<DownloadCapabilityResult>?>(null)
    }
    var retry by remember(candidates) { mutableIntStateOf(0) }
    var selectedQuality by remember(candidates) { mutableStateOf<AudioQuality?>(null) }

    LaunchedEffect(candidates, retry) {
        checks = null
        selectedQuality = null
        checks = candidates.map { candidate ->
            repository.query(
                DownloadCapabilityQuery(
                    songRef = null,
                    contentHash = candidate.candidateHash,
                    nativeAlbum = candidate.identity,
                ),
            )
        }
    }

    val loadedChecks = checks
    val options = loadedChecks?.let { results ->
        AudioQuality.providerRequestable.map { quality ->
            val capabilities = results.map { result ->
                (result as? DownloadCapabilityResult.Success)
                    ?.capabilities
                    ?.filter { it.quality == quality }
                    ?.singleOrNull()
            }
            val missing = capabilities.count { it == null }
            val vip = capabilities.count { it?.access == DownloadAccess.VipRequired }
            val candidate = capabilities.count { it?.access == DownloadAccess.ExactSourceCandidate }
            val auth = capabilities.count { it?.access == DownloadAccess.AuthRequired }
            val unavailable = capabilities.count {
                it?.access is DownloadAccess.Unavailable ||
                    it?.access == DownloadAccess.Unresolved
            }
            val enabled = missing == 0 && auth == 0 && unavailable == 0 &&
                capabilities.all { capability ->
                    capability?.access == DownloadAccess.Free ||
                        capability?.access == DownloadAccess.VipRequired ||
                        capability?.access == DownloadAccess.ExactSourceCandidate
                }
            val detail = buildList {
                if (vip > 0) add("需 VIP $vip 首")
                if (candidate > 0) add("下载时验证权限 $candidate 首")
                if (auth > 0) add("需登录 $auth 首")
                if (unavailable > 0) add("暂不可用 $unavailable 首")
                if (missing > 0) add("未验证 $missing 首")
            }.joinToString("；").takeIf(String::isNotBlank)
            val durableStates = candidates.map { durableStateByNativeKey[it.identity.stableKey] ?: DownloadQualityDurableState() }
            val completed = durableStates.count {
                quality in it.completedRequestedQualities || quality in it.completedResolvedQualities
            }
            val active = durableStates.count { quality in it.activeRequestedQualities }
            val durableReason = when {
                candidates.isNotEmpty() && completed == candidates.size -> "该音质已下载"
                candidates.isNotEmpty() && completed + active == candidates.size -> "该音质已有下载记录或任务"
                else -> null
            }
            PlaylistDownloadOption(
                quality = quality,
                label = playlistDownloadQualityLabel(quality),
                estimatedBytes = null,
                requiresPrivilege = vip > 0,
                enabled = enabled && durableReason == null,
                unavailableReason = durableReason ?: detail,
            )
        }
    }.orEmpty()

    val state: PlaylistDownloadQualityState = if (loadedChecks == null) {
        PlaylistDownloadQualityState.Loading
    } else {
        PlaylistDownloadQualityState.Content(
            request = request,
            tracks = emptyList(),
            options = options,
        )
    }
    LaunchedEffect(options) {
        selectedQuality = options.firstOrNull { it.enabled }?.quality
    }

    PlaylistDownloadQualitySurface(
        request = request,
        state = state,
        selectedQuality = selectedQuality,
        windowWidthDp = LocalConfiguration.current.screenWidthDp,
        onQualitySelected = { quality ->
            if (options.any { it.quality == quality && it.enabled }) {
                selectedQuality = quality
            }
        },
        onRetry = { retry += 1 },
        onConfirm = {
            selectedQuality?.takeIf { selected ->
                options.any { it.quality == selected && it.enabled }
            }?.let { selected -> onConfirm(candidates, selected) }
        },
        onDismiss = onDismiss,
    )
}
