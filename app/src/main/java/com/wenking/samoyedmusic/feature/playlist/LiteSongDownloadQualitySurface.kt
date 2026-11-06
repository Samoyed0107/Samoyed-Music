package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import com.wenking.samoyedmusic.feature.download.DownloadTierCapabilityResult
import com.wenking.samoyedmusic.feature.download.ProgressiveDownloadQualityCapabilityRepository
import kotlinx.coroutines.CancellationException

internal data class LiteDownloadAuthorityGeneration(
    val accountIdentity: AccountIdentity,
    val backend: KugouBackend,
    val sessionNamespace: KugouSessionNamespace,
    val sessionGeneration: SessionGeneration,
) {
    init {
        require(backend == KugouBackend.LITE)
        require(sessionNamespace == KugouSessionNamespace.LITE)
        require(sessionGeneration.namespace == KugouSessionNamespace.LITE)
    }
}

internal fun liteDownloadAuthorityGenerationOrNull(
    selectedBackend: KugouBackend,
    context: AuthenticatedRequestContext?,
): LiteDownloadAuthorityGeneration? {
    if (selectedBackend != KugouBackend.LITE ||
        context?.sessionNamespace != KugouSessionNamespace.LITE ||
        context.sessionGeneration.namespace != KugouSessionNamespace.LITE
    ) return null
    return LiteDownloadAuthorityGeneration(
        accountIdentity = context.accountIdentity,
        backend = selectedBackend,
        sessionNamespace = context.sessionNamespace,
        sessionGeneration = context.sessionGeneration,
    )
}

internal fun isCurrentLiteDownloadAuthorityGeneration(
    expected: LiteDownloadAuthorityGeneration,
    selectedBackend: KugouBackend,
    context: AuthenticatedRequestContext?,
): Boolean = selectedBackend == KugouBackend.LITE &&
    context != null &&
    context.accountIdentity == expected.accountIdentity &&
    context.sessionNamespace == expected.sessionNamespace &&
    context.sessionGeneration == expected.sessionGeneration

private data class LiteProgressivePickerAuthorityIdentity(
    val authority: LiteDownloadAuthorityGeneration,
    val songId: String,
    val providerContentHash: String,
    val operationGeneration: Int,
)

/**
 * Reuses the playlist quality picker for one canonical Lite Song.
 * The parent owns the actual admission coroutine so dismissing this surface cannot cancel submission.
 */
@Composable
internal fun LiteSongDownloadQualitySurface(
    song: Song,
    isDownloadRootReady: Boolean,
    onConfirm: (Song, AudioQuality) -> Unit,
    onDismiss: () -> Unit,
    repository: DownloadQualityCapabilityRepository,
    durableQualityState: DownloadQualityDurableState = DownloadQualityDurableState(),
    authorityGeneration: LiteDownloadAuthorityGeneration? = null,
    isAuthorityCurrent: (LiteDownloadAuthorityGeneration) -> Boolean = { false },
) {
    val request = remember(song.id) {
        PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(song.id))
    }
    val owner = remember(song.id, repository) {
        PlaylistDownloadQualityStateOwner(repository, PlaylistDownloadQualityPolicy.LiteSingleTruthful)
    }
    var retryGeneration by remember(song.id) { mutableIntStateOf(0) }
    var selectedQuality by remember(song.id) { mutableStateOf<AudioQuality?>(null) }
    var progressiveAttempt by remember(song.id) { mutableIntStateOf(0) }
    var progressiveResults by remember(song.id, repository) {
        mutableStateOf<Map<AudioQuality, DownloadTierCapabilityResult>>(emptyMap())
    }
    var progressiveTerminal by remember(song.id, repository) {
        mutableStateOf<DownloadCapabilityResult?>(null)
    }
    var progressiveIdentity by remember(song.id, repository) {
        mutableStateOf<LiteProgressivePickerAuthorityIdentity?>(null)
    }

    LaunchedEffect(owner, request, song, isDownloadRootReady, retryGeneration, authorityGeneration) {
        val attempt = ++progressiveAttempt
        progressiveResults = emptyMap()
        progressiveTerminal = null
        progressiveIdentity = null
        if (!isDownloadRootReady) {
            owner.invalidate()
            return@LaunchedEffect
        }
        val progressive = repository as? ProgressiveDownloadQualityCapabilityRepository
        val query = DownloadCapabilityQuery.fromSong(song)
        if (progressive != null && query != null) {
            owner.invalidate()
            val authority = authorityGeneration
            if (authority == null || !isAuthorityCurrent(authority)) {
                progressiveTerminal = DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
                return@LaunchedEffect
            }
            val identity = LiteProgressivePickerAuthorityIdentity(
                authority = authority,
                songId = song.id,
                providerContentHash = query.providerContentHash,
                operationGeneration = attempt,
            )
            progressiveIdentity = identity
            val terminal = try {
                progressive.queryProgressive(query) { quality, result ->
                    if (attempt == progressiveAttempt &&
                        progressiveIdentity == identity &&
                        isAuthorityCurrent(authority)
                    ) {
                        progressiveResults = progressiveResults + (quality to result)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DownloadCapabilityResult.Failure(RemoteDataError.Unknown())
            }
            if (attempt != progressiveAttempt || progressiveIdentity != identity) return@LaunchedEffect
            if (!isAuthorityCurrent(authority)) {
                progressiveResults = emptyMap()
                progressiveTerminal = DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired)
            } else {
                if (terminal is DownloadCapabilityResult.Failure &&
                    terminal.error == RemoteDataError.AuthRequired
                ) {
                    progressiveResults = emptyMap()
                }
                progressiveTerminal = terminal
            }
        } else {
            owner.load(request, listOf(song))
        }
    }

    val rawState = owner.state
    val progressiveRepository = repository is ProgressiveDownloadQualityCapabilityRepository
    val state = if (progressiveRepository && isDownloadRootReady) {
        when (progressiveTerminal) {
            is DownloadCapabilityResult.Failure -> PlaylistDownloadQualityState.Error
            else -> PlaylistDownloadQualityState.Content(
                request,
                listOf(song),
                liteProgressiveQualityOptions(
                    song = song,
                    results = progressiveResults,
                    durable = durableQualityState,
                    batchTerminalSuccess = progressiveTerminal is DownloadCapabilityResult.Success,
                ),
            )
        }
    } else if (rawState is PlaylistDownloadQualityState.Content &&
        rawState.request == request &&
        rawState.tracks == listOf(song)
    ) {
        rawState.copy(options = liteDurableQualityOptions(rawState.options, durableQualityState))
    } else if (rawState is PlaylistDownloadQualityState.Content) {
        PlaylistDownloadQualityState.Loading
    } else {
        rawState
    }

    LaunchedEffect(state) {
        if (state is PlaylistDownloadQualityState.Content &&
            state.options.none { it.quality == selectedQuality }
        ) {
            selectedQuality = state.options.firstOrNull { it.enabled }?.quality ?: state.options.firstOrNull()?.quality
        }
    }

    PlaylistDownloadQualitySurface(
        request = request,
        state = state,
        selectedQuality = selectedQuality,
        windowWidthDp = LocalConfiguration.current.screenWidthDp,
        onQualitySelected = { quality ->
            if (state is PlaylistDownloadQualityState.Content &&
                state.options.any { it.quality == quality }
            ) {
                selectedQuality = quality
            }
        },
        onRetry = {
            progressiveAttempt++
            progressiveResults = emptyMap()
            progressiveTerminal = null
            progressiveIdentity = null
            retryGeneration += 1
        },
        showContentRetry = progressiveResults.values.any { it is DownloadTierCapabilityResult.Failed },
        allowPendingSelection = true,
        onConfirm = {
            if (progressiveRepository) {
                val identity = progressiveIdentity ?: return@PlaylistDownloadQualitySurface
                val authority = authorityGeneration ?: return@PlaylistDownloadQualitySurface
                val query = DownloadCapabilityQuery.fromSong(song) ?: return@PlaylistDownloadQualitySurface
                val selected = selectedQuality ?: return@PlaylistDownloadQualitySurface
                if (progressiveTerminal !is DownloadCapabilityResult.Success ||
                    identity.authority != authority ||
                    identity.songId != song.id ||
                    identity.providerContentHash != query.providerContentHash ||
                    identity.operationGeneration != progressiveAttempt ||
                    !isAuthorityCurrent(authority) ||
                    progressiveResults[selected] !is DownloadTierCapabilityResult.Available
                ) return@PlaylistDownloadQualitySurface
            }
            val (songs, quality) = playlistDownloadConfirmation(
                request = request,
                state = state,
                chosenQuality = selectedQuality,
                tracks = listOf(song),
            ) ?: return@PlaylistDownloadQualitySurface
            owner.invalidate()
            onDismiss()
            onConfirm(songs.single(), quality)
        },
        onDismiss = {
            progressiveAttempt++
            progressiveResults = emptyMap()
            progressiveTerminal = null
            progressiveIdentity = null
            owner.invalidate()
            onDismiss()
        },
    )
}

internal fun liteProgressiveQualityOptions(
    song: Song,
    results: Map<AudioQuality, DownloadTierCapabilityResult>,
    durable: DownloadQualityDurableState,
    batchTerminalSuccess: Boolean = false,
): List<PlaylistDownloadOption> {
    val capabilities = results.values.mapNotNull {
        (it as? DownloadTierCapabilityResult.Available)?.capability
    }
    val resolved = playlistDownloadOptions(
        tracks = listOf(song),
        capabilitiesByTrackId = mapOf(song.id to capabilities),
        policy = PlaylistDownloadQualityPolicy.LiteSingleTruthful,
    ).associateBy(PlaylistDownloadOption::quality)
    val options = AudioQuality.providerRequestable.map { quality ->
        when (results[quality]) {
            is DownloadTierCapabilityResult.Available -> resolved.getValue(quality).let { option ->
                if (batchTerminalSuccess) option else option.copy(
                    enabled = false,
                    unavailableReason = "正在完成当前会话的下载授权验证…",
                )
            }
            DownloadTierCapabilityResult.Absent -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = "Provider 未提供该音质的可验证资源",
            )
            is DownloadTierCapabilityResult.Failed -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = "该音质验证失败，可重试",
            )
            null -> PlaylistDownloadOption(
                quality, playlistDownloadQualityLabel(quality), null, quality != AudioQuality.Standard,
                downloadAccess = null, enabled = false,
                unavailableReason = if (batchTerminalSuccess) {
                    "Provider 未返回该音质的可验证结果"
                } else {
                    "正在验证该音质的下载权限…"
                },
            )
        }
    }
    return liteDurableQualityOptions(options, durable)
}

internal fun liteDurableQualityOptions(
    advertised: List<PlaylistDownloadOption>,
    durable: DownloadQualityDurableState,
): List<PlaylistDownloadOption> = advertised.map { option ->
    val durableReason = when (option.quality) {
        in durable.activeRequestedQualities -> "该音质已有进行中的下载任务，请在下载管理中查看"
        in durable.completedRequestedQualities -> "该音质已下载"
        in durable.completedResolvedQualities -> "该音质已下载"
        else -> null
    }
    option.copy(
        enabled = option.enabled && durableReason == null,
        unavailableReason = durableReason ?: option.unavailableReason,
    )
}
