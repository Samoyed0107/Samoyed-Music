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
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCheck
import com.wenking.samoyedmusic.feature.download.checkLiteAlbumStandardDownload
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
    onConfirm: (List<LiteAlbumDownloadCandidate>) -> Unit,
    onDismiss: () -> Unit,
) {
    val repository = remember { KugouDownloadQualityCapabilityRepository() }
    val request = remember(candidates) {
        PlaylistDownloadRequest(
            scope = PlaylistDownloadScope.Selection,
            trackIds = candidates.map { it.identity.stableKey },
        )
    }
    var checks by remember(candidates) { mutableStateOf<List<LiteAlbumDownloadCheck>?>(null) }
    var retry by remember(candidates) { mutableIntStateOf(0) }
    var selectedQuality by remember(candidates) { mutableStateOf<AudioQuality?>(null) }

    LaunchedEffect(candidates, retry) {
        checks = null
        selectedQuality = null
        checks = candidates.map { checkLiteAlbumStandardDownload(it, repository) }
    }

    val loadedChecks = checks
    val freeCandidates = if (loadedChecks == null) {
        emptyList()
    } else {
        candidates.filterIndexed { index, _ ->
            (loadedChecks.getOrNull(index) as? LiteAlbumDownloadCheck.Verified)?.access == DownloadAccess.Free
        }
    }
    val options = loadedChecks?.let { results ->
        val verified = results.filterIsInstance<LiteAlbumDownloadCheck.Verified>()
        val vip = verified.count { it.access == DownloadAccess.VipRequired }
        val auth = verified.count { it.access == DownloadAccess.AuthRequired }
        val unavailable = verified.count {
            it.access is DownloadAccess.Unavailable || it.access == DownloadAccess.Unresolved
        }
        val failed = results.count { it is LiteAlbumDownloadCheck.Failure }
        AudioQuality.providerRequestable.map { quality ->
            if (quality == AudioQuality.Standard) {
                val detail = buildList {
                    if (freeCandidates.isNotEmpty() && freeCandidates.size != candidates.size) {
                        add("可下载 ${freeCandidates.size} 首")
                    }
                    if (vip > 0) add("需 VIP $vip 首")
                    if (auth > 0) add("需登录 $auth 首")
                    if (unavailable > 0) add("暂不可用 $unavailable 首")
                    if (failed > 0) add("未验证 $failed 首")
                }.joinToString("；").ifBlank {
                    if (freeCandidates.isNotEmpty()) "" else "当前专辑没有已验证的免费标准音质下载"
                }
                PlaylistDownloadOption(
                    quality = quality,
                    label = playlistDownloadQualityLabel(quality),
                    estimatedBytes = null,
                    requiresPrivilege = vip > 0,
                    enabled = freeCandidates.isNotEmpty(),
                    unavailableReason = detail.takeIf(String::isNotBlank),
                )
            } else {
                PlaylistDownloadOption(
                    quality = quality,
                    label = playlistDownloadQualityLabel(quality),
                    estimatedBytes = null,
                    requiresPrivilege = false,
                    enabled = false,
                    unavailableReason = "Lite 当前仅支持标准音质下载",
                )
            }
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
            if (selectedQuality == AudioQuality.Standard && freeCandidates.isNotEmpty()) {
                onConfirm(freeCandidates)
            }
        },
        onDismiss = onDismiss,
    )
}
