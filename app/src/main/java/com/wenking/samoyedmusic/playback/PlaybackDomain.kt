package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.util.UUID

enum class PlaybackMode(val displayLabel: String) {
    Sequential("顺序播放"),
    Shuffle("列表随机"),
    SingleRepeat("单曲循环"),
}

@JvmInline
value class PlaybackQueueEntryId(val value: String) {
    init {
        require(value.isNotBlank()) { "Playback queue occurrence ID must not be blank" }
    }

    companion object {
        fun unique(): PlaybackQueueEntryId = PlaybackQueueEntryId(UUID.randomUUID().toString())
    }
}

enum class PlaybackQueueSource {
    RemoteCatalog,
    ProviderNativeRemote,
    PrivateMusicCloud,
    LocalLibrary,
    ManagedDownload,
}

sealed interface PlaybackSourceContext {
    data object RemoteResolution : PlaybackSourceContext

    data class KugouProviderNativeResolution(
        val providerAlbumAudioId: String,
        val providerAudioId: String? = null,
        val providerAlbumId: String? = null,
        val providerHash: String,
        val rankIdentityKey: String,
    ) : PlaybackSourceContext {
        init {
            require(providerAlbumAudioId.toLongOrNull()?.let { it > 0L } == true)
            require(providerHash.isNotBlank())
            require(rankIdentityKey.isNotBlank())
        }
    }

    data class PrivateMusicCloudResolution(
        val membershipId: com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId,
        val sourceRef: CloudPlaybackSourceRef,
    ) : PlaybackSourceContext

    data class LocalMediaLocation(val location: String) : PlaybackSourceContext {
        init {
            require(location.isNotBlank()) { "Local media location must not be blank" }
        }
    }

    data class DeterministicDemo(val assetKey: String) : PlaybackSourceContext {
        init {
            require(assetKey.isNotBlank()) { "Demo asset key must not be blank" }
        }
    }
}

/** Explicit collection provenance carried with one queue occurrence. */
data class AudioPlaybackPlaylistContext(
    val playlistRef: RemoteCatalogRef,
    val title: String,
    val creator: String? = null,
    val songCount: Int? = null,
    val artworkUrl: String? = null,
) {
    init {
        require(playlistRef.entityKind == RemoteCatalogEntityKind.Playlist)
        require(title.isNotBlank())
        require(songCount == null || songCount >= 0)
    }
}

data class AudioPlaybackAlbumContext(
    val albumRef: RemoteCatalogRef,
    val title: String,
    val artist: String? = null,
    val songCount: Int? = null,
    val artworkUrl: String? = null,
) {
    init {
        require(albumRef.entityKind == RemoteCatalogEntityKind.Album)
        require(title.isNotBlank())
        require(songCount == null || songCount >= 0)
    }
}

data class AudioPlaybackCollectionContext(
    val playlist: AudioPlaybackPlaylistContext? = null,
    val album: AudioPlaybackAlbumContext? = null,
) {
    init {
        require(playlist != null || album != null) { "Collection provenance must identify a Playlist and/or Album." }
    }
}

/** Runtime provenance needed to truthfully project one queue occurrence into local Recent history. */
data class PlaybackRecentContext(
    val localMediaStoreAssetKey: MediaStoreAssetKey? = null,
    val collection: AudioPlaybackCollectionContext? = null,
)

internal fun legacyPlaybackRemoteBinding(
    song: Song?,
    source: PlaybackQueueSource,
    sourceContext: PlaybackSourceContext,
): KugouRemoteBinding? = when {
    source == PlaybackQueueSource.RemoteCatalog && sourceContext == PlaybackSourceContext.RemoteResolution && song != null -> {
        val ref = RemoteCatalogRef.parseCanonicalId(song.id)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
        KugouRemoteBinding(
            provenance = KugouBackendProvenance.UnknownLegacy,
            nativeIdentity = if (ref != null) {
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, ref.nativeId)
            } else {
                KugouNativeIdentity(KugouNativeIdentityRole.SONG_ID, song.id)
            },
        )
    }
    source == PlaybackQueueSource.ProviderNativeRemote &&
        sourceContext is PlaybackSourceContext.KugouProviderNativeResolution ->
        KugouRemoteBinding(
            provenance = KugouBackendProvenance.UnknownLegacy,
            nativeIdentity = KugouNativeIdentity(
                KugouNativeIdentityRole.ALBUM_AUDIO_ID,
                sourceContext.providerAlbumAudioId,
            ),
        )
    else -> null
}

internal fun validatePlaybackRemoteBinding(
    song: Song?,
    source: PlaybackQueueSource,
    sourceContext: PlaybackSourceContext,
    remoteBinding: KugouRemoteBinding?,
) {
    val catalogRemote = source == PlaybackQueueSource.RemoteCatalog &&
        sourceContext == PlaybackSourceContext.RemoteResolution
    val providerNative = source == PlaybackQueueSource.ProviderNativeRemote &&
        sourceContext is PlaybackSourceContext.KugouProviderNativeResolution
    if (!catalogRemote && !providerNative) {
        require(remoteBinding == null) {
            "Only Kugou remote catalog/provider-native queue sources may carry Kugou playback binding."
        }
        return
    }

    val binding = requireNotNull(remoteBinding) {
        "Remote Kugou queue authority requires an explicit or LegacyUnknown binding."
    }
    if (catalogRemote) {
        val canonical = song?.let { RemoteCatalogRef.parseCanonicalId(it.id) }
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
        when {
            canonical != null -> {
                when (binding.nativeIdentity.role) {
                    KugouNativeIdentityRole.MIX_SONG_ID ->
                        require(binding.nativeIdentity.value == canonical.nativeId)
                    KugouNativeIdentityRole.ALBUM_AUDIO_ID -> {
                        val albumAudioId = song.providerAlbumAudioId
                        require(albumAudioId?.toLongOrNull()?.let { it > 0L } == true)
                        require(binding.nativeIdentity.value == albumAudioId)
                        require(canonical.nativeId == albumAudioId)
                    }
                    else -> error("Known Kugou catalog binding requires Mix Song or proven AlbumAudio identity.")
                }
            }
            binding.provenance == KugouBackendProvenance.UnknownLegacy && song != null -> {
                require(binding.nativeIdentity.role == KugouNativeIdentityRole.SONG_ID)
                require(binding.nativeIdentity.value == song.id)
            }
            else -> error("Known Kugou catalog binding requires canonical Kugou Mix Song identity.")
        }
    } else {
        val context = sourceContext as PlaybackSourceContext.KugouProviderNativeResolution
        require(binding.nativeIdentity.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID)
        require(binding.nativeIdentity.value == context.providerAlbumAudioId)
    }
}

data class PlaybackQueueEntry(
    val occurrenceId: PlaybackQueueEntryId = PlaybackQueueEntryId.unique(),
    val song: Song?,
    val source: PlaybackQueueSource,
    val sourceContext: PlaybackSourceContext = PlaybackSourceContext.RemoteResolution,
    val remoteBinding: KugouRemoteBinding? = legacyPlaybackRemoteBinding(song, source, sourceContext),
    val recentContext: PlaybackRecentContext? = null,
    val presentation: PlaybackPresentation = PlaybackPresentation.from(requireNotNull(song)),
    val rankIdentityKey: String? = null,
) {
    init {
        val cloud = sourceContext is PlaybackSourceContext.PrivateMusicCloudResolution
        val providerNative = sourceContext is PlaybackSourceContext.KugouProviderNativeResolution
        require((source == PlaybackQueueSource.PrivateMusicCloud) == cloud) {
            "Cloud queue source requires its durable Cloud resolution context"
        }
        require((source == PlaybackQueueSource.ProviderNativeRemote) == providerNative) {
            "Provider-native remote queue source requires its typed provider resolution context"
        }
        require(song != null || cloud || providerNative)
        require(!providerNative || song == null) { "Provider-native identity must not fabricate a canonical Song." }
        require(rankIdentityKey == null || rankIdentityKey.isNotBlank()) { "Rank occurrence identity must be nonblank when present." }
        validatePlaybackRemoteBinding(song, source, sourceContext, remoteBinding)
    }
    fun asNewOccurrence(): PlaybackQueueEntry = copy(occurrenceId = PlaybackQueueEntryId.unique())
}

sealed interface ResolvedPlaybackSource {
    data class LocalMedia(val location: String) : ResolvedPlaybackSource
    data class DeterministicDemo(val assetKey: String) : ResolvedPlaybackSource
}

sealed interface PlaybackSourceResolution {
    data class Resolved(val source: ResolvedPlaybackSource) : PlaybackSourceResolution
    data class Unavailable(val error: PlaybackError) : PlaybackSourceResolution
}

fun interface PlaybackSourceResolver {
    fun resolve(entry: PlaybackQueueEntry): PlaybackSourceResolution
}

object ContextPlaybackSourceResolver : PlaybackSourceResolver {
    override fun resolve(entry: PlaybackQueueEntry): PlaybackSourceResolution = when (val context = entry.sourceContext) {
        is PlaybackSourceContext.LocalMediaLocation -> PlaybackSourceResolution.Resolved(
            ResolvedPlaybackSource.LocalMedia(context.location),
        )
        is PlaybackSourceContext.DeterministicDemo -> PlaybackSourceResolution.Resolved(
            ResolvedPlaybackSource.DeterministicDemo(context.assetKey),
        )
        is PlaybackSourceContext.PrivateMusicCloudResolution,
        is PlaybackSourceContext.KugouProviderNativeResolution,
        PlaybackSourceContext.RemoteResolution -> PlaybackSourceResolution.Unavailable(
            PlaybackError.SourceUnavailable("Remote source resolution is not implemented in P1-A"),
        )
    }
}

enum class PlaybackPhase {
    Idle,
    Preparing,
    Ready,
    Buffering,
    Ended,
    Error,
}

sealed interface PlaybackError {
    val detail: String?

    data class SourceUnavailable(override val detail: String? = null) : PlaybackError
    data class UnsupportedSource(override val detail: String? = null) : PlaybackError
    data class EngineFailure(override val detail: String? = null) : PlaybackError
}

enum class PlaybackQualityAvailability {
    Current,
    Unknown,
}

data class PlaybackQualityCapability(
    val quality: AudioQuality,
    val availability: PlaybackQualityAvailability,
)

data class PlaybackQualityInfo(
    val currentQuality: AudioQuality,
    val capabilities: List<PlaybackQualityCapability>,
    val playbackAccess: PlaybackAccess,
    val manualSwitchSupported: Boolean = false,
) {
    companion object {
        fun forSong(song: Song): PlaybackQualityInfo = forCurrentQuality(song, song.quality)

        fun forResolvedPlayback(
            song: Song,
            resolvedQuality: AudioQuality?,
            manualSwitchSupported: Boolean = false,
        ): PlaybackQualityInfo =
            forCurrentQuality(song, resolvedQuality ?: AudioQuality.Unknown).copy(
                manualSwitchSupported = manualSwitchSupported,
            )

        /** Native provider occurrences have no canonical Song or catalog playback access. */
        fun forProviderNativeResolvedPlayback(
            resolvedQuality: AudioQuality?,
            manualSwitchSupported: Boolean,
        ): PlaybackQualityInfo {
            val current = resolvedQuality ?: AudioQuality.Unknown
            return PlaybackQualityInfo(
                currentQuality = current,
                capabilities = if (current == AudioQuality.Unknown) {
                    listOf(PlaybackQualityCapability(AudioQuality.Unknown, PlaybackQualityAvailability.Current))
                } else {
                    AudioQuality.providerRequestable.map { quality ->
                        PlaybackQualityCapability(
                            quality,
                            if (quality == current) PlaybackQualityAvailability.Current
                            else PlaybackQualityAvailability.Unknown,
                        )
                    }
                },
                playbackAccess = PlaybackAccess.Unresolved,
                manualSwitchSupported = manualSwitchSupported,
            )
        }

        private fun forCurrentQuality(song: Song, currentQuality: AudioQuality): PlaybackQualityInfo = PlaybackQualityInfo(
            currentQuality = currentQuality,
            capabilities = if (currentQuality == AudioQuality.Unknown) {
                listOf(
                    PlaybackQualityCapability(
                        quality = AudioQuality.Unknown,
                        availability = PlaybackQualityAvailability.Current,
                    ),
                )
            } else {
                AudioQuality.providerRequestable.map { quality ->
                    PlaybackQualityCapability(
                        quality = quality,
                        availability = if (quality == currentQuality) {
                            PlaybackQualityAvailability.Current
                        } else {
                            PlaybackQualityAvailability.Unknown
                        },
                    )
                }
            },
            playbackAccess = song.playbackAccess,
        )
    }
}

data class PlayerUiState(
    val queueEntries: List<PlaybackQueueEntry>,
    val currentQueueIndex: Int,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedPositionMs: Long,
    val playbackMode: PlaybackMode,
    val playbackPhase: PlaybackPhase,
    val playbackError: PlaybackError?,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val qualityInfo: PlaybackQualityInfo?,
    val hasCurrentResolvedRemoteSourceAuthority: Boolean = false,
    val currentFavoriteWriteMetadata: RemoteFavoriteWriteMetadata? = null,
    private val queueProjection: List<Song> = queueEntries.mapNotNull(PlaybackQueueEntry::song),
) {
    init {
        require(currentQueueIndex == -1 || currentQueueIndex in queueEntries.indices)
        require(positionMs >= 0L && durationMs >= 0L && bufferedPositionMs >= 0L)
        require(playbackPhase == PlaybackPhase.Error || playbackError == null)
        require(queueProjection == queueEntries.mapNotNull(PlaybackQueueEntry::song))
    }

    /** Compatibility projection only; queueEntries is the sole authoritative queue. */
    val queue: List<Song> get() = queueProjection
    val currentOccurrence: PlaybackQueueEntry? get() = queueEntries.getOrNull(currentQueueIndex)
    val currentSong: Song? get() = currentOccurrence?.song
    val currentPresentation: PlaybackPresentation? get() = currentOccurrence?.presentation
    val currentPlaybackQuality: AudioQuality? get() = qualityInfo?.currentQuality
    val currentPositionMs: Long get() = positionMs
    val currentQueueSource: PlaybackQueueSource
        get() = currentOccurrence?.source ?: PlaybackQueueSource.RemoteCatalog
    val progress: Float
        get() = if (durationMs > 0L) {
            (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0).toFloat()
        } else 0f
}
