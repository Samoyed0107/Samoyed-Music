package com.wenking.samoyedmusic.playback

import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

internal object PlaybackSessionContract {
    const val SCHEMA_VERSION = 6
    internal const val PREVIOUS_SCHEMA_VERSION = 5
    internal const val LEGACY_SCHEMA_VERSION = 4
    private const val PREFIX = "com.wenking.samoyedmusic.playback.v1."

    const val PLAY_QUEUE = PREFIX + "PLAY_QUEUE"
    const val ENQUEUE_NEXT = PREFIX + "ENQUEUE_NEXT"
    const val PLAY_OCCURRENCE = PREFIX + "PLAY_OCCURRENCE"
    const val REMOVE_OCCURRENCE = PREFIX + "REMOVE_OCCURRENCE"
    const val CLEAR_QUEUE = PREFIX + "CLEAR_QUEUE"
    const val SET_PLAYBACK_MODE = PREFIX + "SET_PLAYBACK_MODE"
    const val REQUEST_PLAYBACK_QUALITY = PREFIX + "REQUEST_PLAYBACK_QUALITY"

    val domainActions: Set<String> = setOf(
        PLAY_QUEUE,
        ENQUEUE_NEXT,
        PLAY_OCCURRENCE,
        REMOVE_OCCURRENCE,
        CLEAR_QUEUE,
        SET_PLAYBACK_MODE,
        REQUEST_PLAYBACK_QUALITY,
    )
}

@UnstableApi
internal object PlaybackSessionCommandPolicy {
    val safePlayerCommandIds: Set<Int> = setOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_PREPARE,
            Player.COMMAND_STOP,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_BACK,
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA,
            Player.COMMAND_GET_AUDIO_ATTRIBUTES,
            Player.COMMAND_GET_VOLUME,
            Player.COMMAND_GET_DEVICE_VOLUME,
            Player.COMMAND_SET_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_GET_TEXT,
            Player.COMMAND_GET_TRACKS,
        )

    fun safePlayerCommands(): Player.Commands = Player.Commands.Builder()
        .addAll(*safePlayerCommandIds.toIntArray())
        .build()

    fun isOwnAppController(
        controllerPackageName: String,
        controllerUid: Int,
        packageNameVerified: Boolean,
        ownPackageName: String,
        ownUid: Int,
    ): Boolean =
        controllerPackageName == ownPackageName && packageNameVerified && controllerUid == ownUid

    fun domainActionsFor(
        controllerPackageName: String,
        controllerUid: Int,
        packageNameVerified: Boolean,
        ownPackageName: String,
        ownUid: Int,
    ): Set<String> =
        if (
            isOwnAppController(
                controllerPackageName = controllerPackageName,
                controllerUid = controllerUid,
                packageNameVerified = packageNameVerified,
                ownPackageName = ownPackageName,
                ownUid = ownUid,
            )
        ) {
            PlaybackSessionContract.domainActions
        } else {
            emptySet()
        }

    fun sessionCommandsFor(
        controllerPackageName: String,
        controllerUid: Int,
        packageNameVerified: Boolean,
        ownPackageName: String,
        ownUid: Int,
    ): SessionCommands {
        val builder = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
        domainActionsFor(
            controllerPackageName = controllerPackageName,
            controllerUid = controllerUid,
            packageNameVerified = packageNameVerified,
            ownPackageName = ownPackageName,
            ownUid = ownUid,
        ).forEach { action ->
            builder.add(SessionCommand(action, Bundle.EMPTY))
        }
        return builder.build()
    }
}

internal data class PlaybackQueueSeed(
    val song: Song?,
    val source: PlaybackQueueSource,
    val sourceContext: PlaybackSourceContext,
    val remoteBinding: KugouRemoteBinding? = legacyPlaybackRemoteBinding(song, source, sourceContext),
    val recentContext: PlaybackRecentContext? = null,
    val presentation: PlaybackPresentation = PlaybackPresentation.from(requireNotNull(song)),
    val rankIdentityKey: String? = null,
) {
    init {
        require(rankIdentityKey == null || rankIdentityKey.isNotBlank())
        validatePlaybackRemoteBinding(song, source, sourceContext, remoteBinding)
    }

    fun newOccurrence(): PlaybackQueueEntry = PlaybackQueueEntry(
        song = song,
        source = source,
        sourceContext = sourceContext,
        remoteBinding = remoteBinding,
        recentContext = recentContext,
        presentation = presentation,
        rankIdentityKey = rankIdentityKey,
    )

    companion object {
        fun from(entry: PlaybackQueueEntry): PlaybackQueueSeed = PlaybackQueueSeed(
            song = entry.song,
            source = entry.source,
            sourceContext = entry.sourceContext,
            remoteBinding = entry.remoteBinding,
            recentContext = entry.recentContext,
            presentation = entry.presentation,
            rankIdentityKey = entry.rankIdentityKey,
        )
    }
}

enum class PlaybackQueueDiagnosticSource {
    NONE,
    RANK,
}

internal sealed interface PlaybackDomainCommandPayload {
    data class PlayQueue(
        val entries: List<PlaybackQueueSeed>,
        val startIndex: Int,
        val diagnosticSource: PlaybackQueueDiagnosticSource = PlaybackQueueDiagnosticSource.NONE,
    ) : PlaybackDomainCommandPayload
    data class EnqueueNext(val entries: List<PlaybackQueueSeed>) : PlaybackDomainCommandPayload
    data class Occurrence(val occurrenceId: PlaybackQueueEntryId) : PlaybackDomainCommandPayload
    data class Mode(val playbackMode: PlaybackMode) : PlaybackDomainCommandPayload
    data class PlaybackQualityRequest(
        val occurrenceId: PlaybackQueueEntryId,
        val requestedQuality: AudioQuality,
    ) : PlaybackDomainCommandPayload
    data object None : PlaybackDomainCommandPayload
}

internal class PlaybackDomainCommandDispatcher(private val coordinator: ServicePlaybackCoordinator) {
    fun dispatch(action: String, payload: PlaybackDomainCommandPayload?): Boolean = when (action) {
        PlaybackSessionContract.PLAY_QUEUE -> {
            val request = payload as? PlaybackDomainCommandPayload.PlayQueue ?: return false
            request.entries.isNotEmpty() && request.startIndex in request.entries.indices &&
                coordinator.replaceQueue(
                    entries = request.entries.map(PlaybackQueueSeed::newOccurrence),
                    startIndex = request.startIndex,
                    playWhenReady = true,
                    diagnosticSource = request.diagnosticSource,
                )
        }
        PlaybackSessionContract.ENQUEUE_NEXT -> {
            val request = payload as? PlaybackDomainCommandPayload.EnqueueNext ?: return false
            request.entries.isNotEmpty() && coordinator.enqueueNext(request.entries.map(PlaybackQueueSeed::newOccurrence))
        }
        PlaybackSessionContract.PLAY_OCCURRENCE -> {
            val request = payload as? PlaybackDomainCommandPayload.Occurrence ?: return false
            coordinator.playOccurrence(request.occurrenceId)
        }
        PlaybackSessionContract.REMOVE_OCCURRENCE -> {
            val request = payload as? PlaybackDomainCommandPayload.Occurrence ?: return false
            coordinator.removeOccurrence(request.occurrenceId)
        }
        PlaybackSessionContract.CLEAR_QUEUE ->
            if (payload == PlaybackDomainCommandPayload.None) {
                coordinator.clearQueue()
            } else false
        PlaybackSessionContract.SET_PLAYBACK_MODE -> {
            val request = payload as? PlaybackDomainCommandPayload.Mode ?: return false
            coordinator.setPlaybackMode(request.playbackMode)
        }
        PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY -> {
            val request = payload as? PlaybackDomainCommandPayload.PlaybackQualityRequest ?: return false
            coordinator.requestPlaybackQuality(request.occurrenceId, request.requestedQuality)
        }
        else -> false
    }
}

internal data class PlaybackStructuralSnapshot(
    val queueEntries: List<PlaybackQueueEntry>,
    val currentQueueIndex: Int,
    val currentOccurrenceId: PlaybackQueueEntryId?,
    val resolvedPlaybackQuality: AudioQuality? = null,
    val hasResolvedRemoteSourceAuthority: Boolean = false,
    val favoriteWriteMetadata: RemoteFavoriteWriteMetadata? = null,
    val qualitySwitchAvailable: Boolean = false,
    val playbackMode: PlaybackMode,
    val phase: PlaybackPhase,
    val error: PlaybackError?,
)

/** Central Bundle codec for the versioned MediaSession wire boundary. */
internal object PlaybackSessionBundleCodec {
    private const val KEY_VERSION = "schema_version"
    private const val KEY_ENTRIES = "entries"
    private const val KEY_START_INDEX = "start_index"
    private const val KEY_DIAGNOSTIC_SOURCE = "diagnostic_source"
    private const val KEY_OCCURRENCE_ID = "occurrence_id"
    private const val KEY_MODE = "mode"
    private const val KEY_CURRENT_INDEX = "current_index"
    private const val KEY_RESOLVED_PLAYBACK_QUALITY = "resolved_playback_quality"
    private const val KEY_RESOLVED_REMOTE_SOURCE_AUTHORITY = "resolved_remote_source_authority"
    private const val KEY_FAVORITE_OCCURRENCE_ID = "favorite_occurrence_id"
    private const val KEY_FAVORITE_HASH = "favorite_hash"
    private const val KEY_FAVORITE_TIMELEN_MS = "favorite_timelen_ms"
    private const val KEY_FAVORITE_SIZE_BYTES = "favorite_size_bytes"
    private const val KEY_FAVORITE_BITRATE = "favorite_bitrate"
    private const val KEY_QUALITY_SWITCH_AVAILABLE = "quality_switch_available"
    private const val KEY_REQUESTED_QUALITY = "requested_quality"
    private const val KEY_PHASE = "phase"
    private const val KEY_ERROR_TYPE = "error_type"
    private const val KEY_ERROR_DETAIL = "error_detail"

    private const val KEY_SONG_ID = "song_id"
    private const val KEY_HASH = "hash"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_ARTWORK_URL = "artwork_url"
    private const val KEY_DURATION_MS = "duration_ms"
    private const val KEY_QUALITY = "quality"
    private const val KEY_ACCESS_TYPE = "access_type"
    private const val KEY_ACCESS_REASON = "access_reason"
    private const val KEY_ARTIST_REF_ID = "artist_ref_id"
    private const val KEY_ARTIST_REF_NAME = "artist_ref_name"
    private const val KEY_PROVIDER_ALBUM_AUDIO_ID = "provider_album_audio_id"
    private const val KEY_PROVIDER_AUDIO_ID = "provider_audio_id"
    private const val KEY_PROVIDER_ALBUM_ID = "provider_album_id"
    private const val KEY_KUGOU_BINDING_TYPE = "kugou_binding_type"
    private const val KEY_KUGOU_BINDING_BACKEND = "kugou_binding_backend"
    private const val KEY_KUGOU_BINDING_NATIVE_ROLE = "kugou_binding_native_role"
    private const val KEY_KUGOU_BINDING_NATIVE_VALUE = "kugou_binding_native_value"
    private const val KEY_SOURCE = "source"
    private const val KEY_CONTEXT_TYPE = "context_type"
    private const val KEY_CONTEXT_VALUE = "context_value"
    private const val KEY_RANK_IDENTITY = "rank_identity"
    private const val KEY_RECENT_LOCAL_VOLUME = "recent_local_volume"
    private const val KEY_RECENT_LOCAL_ID = "recent_local_id"
    private const val KEY_RECENT_PLAYLIST_REF = "recent_playlist_ref"
    private const val KEY_RECENT_PLAYLIST_TITLE = "recent_playlist_title"
    private const val KEY_RECENT_PLAYLIST_CREATOR = "recent_playlist_creator"
    private const val KEY_RECENT_PLAYLIST_COUNT = "recent_playlist_count"
    private const val KEY_RECENT_PLAYLIST_ARTWORK = "recent_playlist_artwork"
    private const val KEY_RECENT_ALBUM_REF = "recent_album_ref"
    private const val KEY_RECENT_ALBUM_TITLE = "recent_album_title"
    private const val KEY_RECENT_ALBUM_ARTIST = "recent_album_artist"
    private const val KEY_RECENT_ALBUM_COUNT = "recent_album_count"
    private const val KEY_RECENT_ALBUM_ARTWORK = "recent_album_artwork"

    private const val ACCESS_FREE = "free"
    private const val ACCESS_VIP = "vip"
    private const val ACCESS_UNAVAILABLE = "unavailable"
    private const val ACCESS_UNRESOLVED = "unresolved"
    private const val CONTEXT_REMOTE = "remote"
    private const val CONTEXT_KUGOU_PROVIDER_NATIVE = "kugou_provider_native"
    private const val CONTEXT_LOCAL = "local"
    private const val CONTEXT_DEMO = "demo"
    private const val BINDING_TYPE_KUGOU_REMOTE = "kugou_remote"
    private const val BACKEND_STANDARD = "standard"
    private const val BACKEND_LITE = "lite"
    private const val BACKEND_LEGACY_UNKNOWN = "legacy_unknown"

    private const val KEY_PROVIDER_NATIVE_ALBUM_AUDIO_ID = "provider_native_album_audio_id"
    private const val KEY_PROVIDER_NATIVE_AUDIO_ID = "provider_native_audio_id"
    private const val KEY_PROVIDER_NATIVE_ALBUM_ID = "provider_native_album_id"
    private const val KEY_PROVIDER_NATIVE_HASH = "provider_native_hash"
    private const val KEY_PROVIDER_NATIVE_RANK_IDENTITY = "provider_native_rank_identity"

    private enum class V6RuntimeType {
        STRING,
        INT,
        LONG,
        BOOLEAN,
        BUNDLE,
        BUNDLE_LIST,
    }

    private data class V6Field(
        val key: String,
        val type: V6RuntimeType,
        val required: Boolean = false,
        val nullable: Boolean = true,
    )

    @Suppress("DEPRECATION")
    private fun Bundle.rawRuntimeValue(key: String): Any? = get(key)

    private fun Bundle.hasExactRuntimeTypes(fields: List<V6Field>): Boolean =
        fields.all { field ->
            if (!containsKey(field.key)) {
                !field.required
            } else {
                val value = rawRuntimeValue(field.key)
                if (value == null) {
                    field.nullable
                } else {
                    when (field.type) {
                        V6RuntimeType.STRING -> value is String
                        V6RuntimeType.INT -> value is Int
                        V6RuntimeType.LONG -> value is Long
                        V6RuntimeType.BOOLEAN -> value is Boolean
                        V6RuntimeType.BUNDLE -> value is Bundle
                        V6RuntimeType.BUNDLE_LIST ->
                            value is ArrayList<*> && value.all { it is Bundle }
                    }
                }
            }
        }

    private fun Bundle.strictBundleList(key: String): List<Bundle>? {
        val raw = rawRuntimeValue(key) as? ArrayList<*> ?: return null
        if (raw.any { it !is Bundle }) return null
        @Suppress("UNCHECKED_CAST")
        return raw as ArrayList<Bundle>
    }

    private fun Bundle.entriesForSchema(schemaVersion: Int): List<Bundle>? =
        if (schemaVersion == PlaybackSessionContract.SCHEMA_VERSION ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU
        ) {
            // Q-S have no typed Parcelable list getter; validate every element, not just the list.
            strictBundleList(KEY_ENTRIES)
        } else {
            getParcelableArrayList(KEY_ENTRIES, Bundle::class.java)
        }

    private fun schemaVersion(bundle: Bundle): Int? {
        if (
            !bundle.hasExactRuntimeTypes(
                listOf(V6Field(KEY_VERSION, V6RuntimeType.INT, required = true, nullable = false)),
            )
        ) return null
        return (bundle.rawRuntimeValue(KEY_VERSION) as Int).takeIf {
            it in setOf(
                PlaybackSessionContract.LEGACY_SCHEMA_VERSION,
                PlaybackSessionContract.PREVIOUS_SCHEMA_VERSION,
                PlaybackSessionContract.SCHEMA_VERSION,
            )
        }
    }

    private fun v6CommandEnvelopeTypesValid(action: String, args: Bundle): Boolean {
        val fields = when (action) {
            PlaybackSessionContract.PLAY_QUEUE -> listOf(
                V6Field(KEY_ENTRIES, V6RuntimeType.BUNDLE_LIST, required = true, nullable = false),
                V6Field(KEY_START_INDEX, V6RuntimeType.INT, required = true, nullable = false),
                V6Field(KEY_DIAGNOSTIC_SOURCE, V6RuntimeType.STRING),
            )
            PlaybackSessionContract.ENQUEUE_NEXT -> listOf(
                V6Field(KEY_ENTRIES, V6RuntimeType.BUNDLE_LIST, required = true, nullable = false),
            )
            PlaybackSessionContract.PLAY_OCCURRENCE,
            PlaybackSessionContract.REMOVE_OCCURRENCE,
            -> listOf(V6Field(KEY_OCCURRENCE_ID, V6RuntimeType.STRING, required = true, nullable = false))
            PlaybackSessionContract.CLEAR_QUEUE -> emptyList()
            PlaybackSessionContract.SET_PLAYBACK_MODE ->
                listOf(V6Field(KEY_MODE, V6RuntimeType.STRING, required = true, nullable = false))
            PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY -> listOf(
                V6Field(KEY_OCCURRENCE_ID, V6RuntimeType.STRING, required = true, nullable = false),
                V6Field(KEY_REQUESTED_QUALITY, V6RuntimeType.STRING, required = true, nullable = false),
            )
            else -> return true
        }
        return args.hasExactRuntimeTypes(fields)
    }

    private fun v6SnapshotEnvelopeTypesValid(bundle: Bundle): Boolean =
        bundle.hasExactRuntimeTypes(
            listOf(
                V6Field(KEY_ENTRIES, V6RuntimeType.BUNDLE_LIST, required = true, nullable = false),
                V6Field(KEY_CURRENT_INDEX, V6RuntimeType.INT, required = true, nullable = false),
                V6Field(KEY_OCCURRENCE_ID, V6RuntimeType.STRING),
                V6Field(KEY_RESOLVED_PLAYBACK_QUALITY, V6RuntimeType.STRING),
                V6Field(KEY_RESOLVED_REMOTE_SOURCE_AUTHORITY, V6RuntimeType.BOOLEAN, nullable = false),
                V6Field(KEY_FAVORITE_OCCURRENCE_ID, V6RuntimeType.STRING),
                V6Field(KEY_FAVORITE_HASH, V6RuntimeType.STRING),
                V6Field(KEY_FAVORITE_TIMELEN_MS, V6RuntimeType.LONG, nullable = false),
                V6Field(KEY_FAVORITE_SIZE_BYTES, V6RuntimeType.LONG, nullable = false),
                V6Field(KEY_FAVORITE_BITRATE, V6RuntimeType.INT, nullable = false),
                V6Field(KEY_QUALITY_SWITCH_AVAILABLE, V6RuntimeType.BOOLEAN, required = true, nullable = false),
                V6Field(KEY_MODE, V6RuntimeType.STRING, required = true, nullable = false),
                V6Field(KEY_PHASE, V6RuntimeType.STRING, required = true, nullable = false),
                V6Field(KEY_ERROR_TYPE, V6RuntimeType.STRING),
                V6Field(KEY_ERROR_DETAIL, V6RuntimeType.STRING),
            ),
        )

    fun encodePlayQueue(
        entries: List<PlaybackQueueSeed>,
        startIndex: Int,
        diagnosticSource: PlaybackQueueDiagnosticSource = PlaybackQueueDiagnosticSource.NONE,
    ): Bundle = versionedBundle().apply {
        putParcelableArrayList(KEY_ENTRIES, ArrayList(entries.map(::encodeSeed)))
        putInt(KEY_START_INDEX, startIndex)
        putString(KEY_DIAGNOSTIC_SOURCE, diagnosticSource.name)
    }

    fun encodeEnqueueNext(entries: List<PlaybackQueueSeed>): Bundle = versionedBundle().apply {
        putParcelableArrayList(KEY_ENTRIES, ArrayList(entries.map(::encodeSeed)))
    }

    fun encodeOccurrence(occurrenceId: PlaybackQueueEntryId): Bundle = versionedBundle().apply {
        putString(KEY_OCCURRENCE_ID, occurrenceId.value)
    }

    fun encodeMode(mode: PlaybackMode): Bundle = versionedBundle().apply {
        putString(KEY_MODE, mode.name)
    }

    fun encodePlaybackQualityRequest(
        occurrenceId: PlaybackQueueEntryId,
        requestedQuality: AudioQuality,
    ): Bundle = versionedBundle().apply {
        require(requestedQuality in AudioQuality.providerRequestable)
        putString(KEY_OCCURRENCE_ID, occurrenceId.value)
        putString(KEY_REQUESTED_QUALITY, requestedQuality.name)
    }

    fun encodeNoPayload(): Bundle = versionedBundle()

    fun decodeCommand(action: String, args: Bundle): PlaybackDomainCommandPayload? = runCatching {
        val schemaVersion = schemaVersion(args) ?: return null
        if (
            schemaVersion == PlaybackSessionContract.SCHEMA_VERSION &&
            !v6CommandEnvelopeTypesValid(action, args)
        ) return null
        when (action) {
            PlaybackSessionContract.PLAY_QUEUE -> {
                val entries = decodeSeeds(args, schemaVersion) ?: return null
                val startIndex = args.getInt(KEY_START_INDEX, -1)
                val diagnosticSource = runCatching { args.getString(KEY_DIAGNOSTIC_SOURCE) }
                    .getOrNull()
                    ?.let { name -> PlaybackQueueDiagnosticSource.entries.firstOrNull { it.name == name } }
                    ?: PlaybackQueueDiagnosticSource.NONE
                if (entries.isEmpty() || startIndex !in entries.indices) null
                else PlaybackDomainCommandPayload.PlayQueue(entries, startIndex, diagnosticSource)
            }
            PlaybackSessionContract.ENQUEUE_NEXT -> {
                val entries = decodeSeeds(args, schemaVersion) ?: return null
                if (entries.isEmpty()) null else PlaybackDomainCommandPayload.EnqueueNext(entries)
            }
            PlaybackSessionContract.PLAY_OCCURRENCE,
            PlaybackSessionContract.REMOVE_OCCURRENCE,
            -> args.getString(KEY_OCCURRENCE_ID)?.takeIf(String::isNotBlank)?.let {
                PlaybackDomainCommandPayload.Occurrence(PlaybackQueueEntryId(it))
            }
            PlaybackSessionContract.CLEAR_QUEUE -> PlaybackDomainCommandPayload.None
            PlaybackSessionContract.SET_PLAYBACK_MODE -> args.getString(KEY_MODE)
                ?.let { name -> PlaybackMode.entries.firstOrNull { it.name == name } }
                ?.let(PlaybackDomainCommandPayload::Mode)
            PlaybackSessionContract.REQUEST_PLAYBACK_QUALITY -> {
                val occurrenceId = args.getString(KEY_OCCURRENCE_ID)
                    ?.takeIf(String::isNotBlank)
                    ?.let(::PlaybackQueueEntryId)
                    ?: return null
                val quality = args.getString(KEY_REQUESTED_QUALITY)
                    ?.let { name -> AudioQuality.entries.firstOrNull { it.name == name } }
                    ?.takeIf { it in AudioQuality.providerRequestable }
                    ?: return null
                PlaybackDomainCommandPayload.PlaybackQualityRequest(occurrenceId, quality)
            }
            else -> null
        }
    }.getOrNull()

    fun encodeSnapshot(snapshot: PlaybackEngineSnapshot): Bundle = versionedBundle().apply {
        putParcelableArrayList(KEY_ENTRIES, ArrayList(snapshot.queueEntries.map(::encodeEntry)))
        putInt(KEY_CURRENT_INDEX, snapshot.currentQueueIndex)
        putString(KEY_OCCURRENCE_ID, snapshot.currentOccurrence?.occurrenceId?.value)
        snapshot.resolvedPlaybackQuality?.let { putString(KEY_RESOLVED_PLAYBACK_QUALITY, it.name) }
        putBoolean(KEY_RESOLVED_REMOTE_SOURCE_AUTHORITY, snapshot.hasResolvedRemoteSourceAuthority)
        snapshot.favoriteWriteMetadata?.let { metadata ->
            val occurrenceId = requireNotNull(snapshot.currentOccurrence?.occurrenceId) {
                "Favorite write metadata requires a current playback occurrence"
            }
            putString(KEY_FAVORITE_OCCURRENCE_ID, occurrenceId.value)
            putString(KEY_FAVORITE_HASH, metadata.providerHash)
            putLong(KEY_FAVORITE_TIMELEN_MS, metadata.timelenMs)
            putLong(KEY_FAVORITE_SIZE_BYTES, metadata.sizeBytes)
            putInt(KEY_FAVORITE_BITRATE, metadata.providerBitrate)
        }
        putBoolean(KEY_QUALITY_SWITCH_AVAILABLE, snapshot.qualitySwitchAvailable)
        putString(KEY_MODE, snapshot.playbackMode.name)
        putString(KEY_PHASE, snapshot.phase.name)
        snapshot.error?.let { error ->
            putString(KEY_ERROR_TYPE, error::class.simpleName)
            putString(KEY_ERROR_DETAIL, error.detail)
        }
    }

    fun decodeSnapshot(bundle: Bundle): PlaybackStructuralSnapshot? = runCatching {
        val schemaVersion = schemaVersion(bundle) ?: return null
        if (
            schemaVersion == PlaybackSessionContract.SCHEMA_VERSION &&
            !v6SnapshotEnvelopeTypesValid(bundle)
        ) return null
        val encoded = bundle.entriesForSchema(schemaVersion) ?: return null
        val entries = encoded.map { decodeEntry(it, schemaVersion) ?: return null }
        if (entries.map(PlaybackQueueEntry::occurrenceId).toSet().size != entries.size) return null
        val currentIndex = bundle.getInt(KEY_CURRENT_INDEX, -2)
        if (currentIndex != -1 && currentIndex !in entries.indices) return null
        val occurrence = bundle.getString(KEY_OCCURRENCE_ID)
            ?.takeIf(String::isNotBlank)
            ?.let(::PlaybackQueueEntryId)
        if (bundle.containsKey(KEY_OCCURRENCE_ID) && bundle.getString(KEY_OCCURRENCE_ID) != null && occurrence == null) {
            return null
        }
        if (occurrence != entries.getOrNull(currentIndex)?.occurrenceId) return null
        val resolvedPlaybackQuality = if (bundle.containsKey(KEY_RESOLVED_PLAYBACK_QUALITY)) {
            bundle.getString(KEY_RESOLVED_PLAYBACK_QUALITY)
                ?.let { name -> AudioQuality.entries.firstOrNull { it.name == name } }
                ?: return null
        } else null
        val favoriteKeys = listOf(
            KEY_FAVORITE_OCCURRENCE_ID,
            KEY_FAVORITE_HASH,
            KEY_FAVORITE_TIMELEN_MS,
            KEY_FAVORITE_SIZE_BYTES,
            KEY_FAVORITE_BITRATE,
        )
        val favoriteWriteMetadata = if (favoriteKeys.any(bundle::containsKey)) {
            if (!favoriteKeys.all(bundle::containsKey)) return null
            val favoriteOccurrenceId = bundle.getString(KEY_FAVORITE_OCCURRENCE_ID)
                ?.takeIf(String::isNotBlank)
                ?.let(::PlaybackQueueEntryId)
                ?: return null
            if (favoriteOccurrenceId != occurrence) return null
            val providerHash = bundle.getString(KEY_FAVORITE_HASH)?.takeIf(String::isNotBlank) ?: return null
            val timelenMs = bundle.getLong(KEY_FAVORITE_TIMELEN_MS, -1L).takeIf { it >= 0L } ?: return null
            val sizeBytes = bundle.getLong(KEY_FAVORITE_SIZE_BYTES, -1L).takeIf { it > 0L } ?: return null
            val providerBitrate = bundle.getInt(KEY_FAVORITE_BITRATE, -1).takeIf { it >= 0 } ?: return null
            RemoteFavoriteWriteMetadata(
                providerHash = providerHash,
                timelenMs = timelenMs,
                sizeBytes = sizeBytes,
                providerBitrate = providerBitrate,
            )
        } else null
        val mode = bundle.getString(KEY_MODE)?.let { name -> PlaybackMode.entries.firstOrNull { it.name == name } }
            ?: return null
        val phase = bundle.getString(KEY_PHASE)?.let { name -> PlaybackPhase.entries.firstOrNull { it.name == name } }
            ?: return null
        PlaybackStructuralSnapshot(
            queueEntries = entries,
            currentQueueIndex = currentIndex,
            currentOccurrenceId = occurrence,
            resolvedPlaybackQuality = resolvedPlaybackQuality,
            hasResolvedRemoteSourceAuthority = bundle.getBoolean(KEY_RESOLVED_REMOTE_SOURCE_AUTHORITY, false),
            favoriteWriteMetadata = favoriteWriteMetadata,
            qualitySwitchAvailable = bundle.getBoolean(KEY_QUALITY_SWITCH_AVAILABLE, false),
            playbackMode = mode,
            phase = phase,
            error = decodeError(bundle),
        )
    }.getOrNull()

    private fun versionedBundle() = Bundle().apply {
        putInt(KEY_VERSION, PlaybackSessionContract.SCHEMA_VERSION)
    }

    private fun decodeSeeds(args: Bundle, schemaVersion: Int): List<PlaybackQueueSeed>? {
        val encoded = args.entriesForSchema(schemaVersion) ?: return null
        return encoded.map { decodeSeed(it, schemaVersion) ?: return null }
    }

    private fun encodeEntry(entry: PlaybackQueueEntry): Bundle = encodeSeed(PlaybackQueueSeed.from(entry)).apply {
        putString(KEY_OCCURRENCE_ID, entry.occurrenceId.value)
    }

    private fun v6SeedRuntimeTypesValid(bundle: Bundle): Boolean =
        bundle.hasExactRuntimeTypes(
            listOf(
                V6Field(KEY_SONG_ID, V6RuntimeType.STRING),
                V6Field(KEY_HASH, V6RuntimeType.STRING),
                V6Field(KEY_TITLE, V6RuntimeType.STRING),
                V6Field(KEY_ARTIST, V6RuntimeType.STRING),
                V6Field(KEY_ALBUM, V6RuntimeType.STRING),
                V6Field(KEY_ARTWORK_URL, V6RuntimeType.STRING),
                V6Field(KEY_DURATION_MS, V6RuntimeType.LONG, nullable = false),
                V6Field(KEY_QUALITY, V6RuntimeType.STRING),
                V6Field(KEY_ACCESS_TYPE, V6RuntimeType.STRING),
                V6Field(KEY_ACCESS_REASON, V6RuntimeType.STRING),
                V6Field(KEY_ARTIST_REF_ID, V6RuntimeType.STRING),
                V6Field(KEY_ARTIST_REF_NAME, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_ALBUM_AUDIO_ID, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_AUDIO_ID, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_ALBUM_ID, V6RuntimeType.STRING),
                V6Field("presentation", V6RuntimeType.BUNDLE, required = true, nullable = false),
                V6Field(KEY_SOURCE, V6RuntimeType.STRING, required = true, nullable = false),
                V6Field(KEY_KUGOU_BINDING_TYPE, V6RuntimeType.STRING),
                V6Field(KEY_KUGOU_BINDING_BACKEND, V6RuntimeType.STRING),
                V6Field(KEY_KUGOU_BINDING_NATIVE_ROLE, V6RuntimeType.STRING),
                V6Field(KEY_KUGOU_BINDING_NATIVE_VALUE, V6RuntimeType.STRING),
                V6Field(KEY_RANK_IDENTITY, V6RuntimeType.STRING),
                V6Field(KEY_CONTEXT_TYPE, V6RuntimeType.STRING, required = true, nullable = false),
                V6Field(KEY_CONTEXT_VALUE, V6RuntimeType.STRING),
                V6Field("cloud_account_provider", V6RuntimeType.STRING),
                V6Field("cloud_account_id", V6RuntimeType.STRING),
                V6Field("cloud_membership_id", V6RuntimeType.STRING),
                V6Field("cloud_session_namespace", V6RuntimeType.STRING),
                V6Field("cloud_hash", V6RuntimeType.STRING),
                V6Field("cloud_audio_id", V6RuntimeType.STRING),
                V6Field("cloud_album_audio_id", V6RuntimeType.STRING),
                V6Field("cloud_file_name", V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_NATIVE_ALBUM_AUDIO_ID, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_NATIVE_AUDIO_ID, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_NATIVE_ALBUM_ID, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_NATIVE_HASH, V6RuntimeType.STRING),
                V6Field(KEY_PROVIDER_NATIVE_RANK_IDENTITY, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_LOCAL_VOLUME, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_LOCAL_ID, V6RuntimeType.LONG, nullable = false),
                V6Field(KEY_RECENT_PLAYLIST_REF, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_PLAYLIST_TITLE, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_PLAYLIST_CREATOR, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_PLAYLIST_COUNT, V6RuntimeType.INT, nullable = false),
                V6Field(KEY_RECENT_PLAYLIST_ARTWORK, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_ALBUM_REF, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_ALBUM_TITLE, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_ALBUM_ARTIST, V6RuntimeType.STRING),
                V6Field(KEY_RECENT_ALBUM_COUNT, V6RuntimeType.INT, nullable = false),
                V6Field(KEY_RECENT_ALBUM_ARTWORK, V6RuntimeType.STRING),
            ),
        )

    private fun v6PresentationRuntimeTypesValid(bundle: Bundle): Boolean =
        bundle.hasExactRuntimeTypes(
            listOf(
                V6Field("title", V6RuntimeType.STRING, required = true, nullable = false),
                V6Field("artist", V6RuntimeType.STRING, required = true, nullable = false),
                V6Field("album", V6RuntimeType.STRING),
                V6Field("artwork", V6RuntimeType.STRING),
                V6Field("duration", V6RuntimeType.LONG, nullable = false),
                V6Field("artist_ref_id", V6RuntimeType.STRING),
                V6Field("artist_ref_name", V6RuntimeType.STRING),
                V6Field("artwork_seed", V6RuntimeType.STRING, required = true, nullable = false),
                V6Field("access", V6RuntimeType.STRING, required = true, nullable = false),
                V6Field("access_reason", V6RuntimeType.STRING),
            ),
        )

    private fun encodeSeed(seed: PlaybackQueueSeed): Bundle = Bundle().apply {
        val song = seed.song
        if (song != null) {
        putString(KEY_SONG_ID, song.id)
        putString(KEY_HASH, song.hash)
        putString(KEY_TITLE, song.title)
        putString(KEY_ARTIST, song.artist)
        putString(KEY_ALBUM, song.album)
        putString(KEY_ARTWORK_URL, song.artworkUrl)
        song.durationMs?.let { putLong(KEY_DURATION_MS, it) }
        putString(KEY_QUALITY, song.quality.name)
        when (val access = song.playbackAccess) {
            PlaybackAccess.Free -> putString(KEY_ACCESS_TYPE, ACCESS_FREE)
            PlaybackAccess.VipRequired -> putString(KEY_ACCESS_TYPE, ACCESS_VIP)
            is PlaybackAccess.Unavailable -> {
                putString(KEY_ACCESS_TYPE, ACCESS_UNAVAILABLE)
                putString(KEY_ACCESS_REASON, access.reason)
            }
            PlaybackAccess.Unresolved -> putString(KEY_ACCESS_TYPE, ACCESS_UNRESOLVED)
        }
        song.artistRef?.let { artistRef ->
            putString(KEY_ARTIST_REF_ID, artistRef.id)
            putString(KEY_ARTIST_REF_NAME, artistRef.name)
        }
        putString(KEY_PROVIDER_ALBUM_AUDIO_ID, song.providerAlbumAudioId)
        putString(KEY_PROVIDER_AUDIO_ID, song.providerAudioId)
        putString(KEY_PROVIDER_ALBUM_ID, song.providerAlbumId)
        }
        putBundle("presentation", encodePresentation(seed.presentation))
        putString(KEY_SOURCE, seed.source.name)
        seed.remoteBinding?.let { binding -> encodeRemoteBinding(binding) }
        seed.rankIdentityKey?.let { putString(KEY_RANK_IDENTITY, it) }
        when (val context = seed.sourceContext) {
            is PlaybackSourceContext.PrivateMusicCloudResolution -> {
                putString(KEY_CONTEXT_TYPE, "private_cloud")
                putString("cloud_account_provider", context.membershipId.accountIdentity.provider.name)
                putString("cloud_account_id", context.membershipId.accountIdentity.nativeUserId)
                putString("cloud_membership_id", context.membershipId.providerKvId)
                putString("cloud_session_namespace", context.membershipId.sessionNamespace.storageToken)
                putString("cloud_hash", context.sourceRef.providerHash)
                putString("cloud_audio_id", context.sourceRef.audioId)
                putString("cloud_album_audio_id", context.sourceRef.albumAudioId)
                putString("cloud_file_name", context.sourceRef.fileName)
            }
            PlaybackSourceContext.RemoteResolution -> putString(KEY_CONTEXT_TYPE, CONTEXT_REMOTE)
            is PlaybackSourceContext.KugouProviderNativeResolution -> {
                putString(KEY_CONTEXT_TYPE, CONTEXT_KUGOU_PROVIDER_NATIVE)
                putString(KEY_PROVIDER_NATIVE_ALBUM_AUDIO_ID, context.providerAlbumAudioId)
                putString(KEY_PROVIDER_NATIVE_AUDIO_ID, context.providerAudioId)
                putString(KEY_PROVIDER_NATIVE_ALBUM_ID, context.providerAlbumId)
                putString(KEY_PROVIDER_NATIVE_HASH, context.providerHash)
                putString(KEY_PROVIDER_NATIVE_RANK_IDENTITY, context.rankIdentityKey)
            }
            is PlaybackSourceContext.LocalMediaLocation -> {
                putString(KEY_CONTEXT_TYPE, CONTEXT_LOCAL)
                putString(KEY_CONTEXT_VALUE, context.location)
            }
            is PlaybackSourceContext.DeterministicDemo -> {
                putString(KEY_CONTEXT_TYPE, CONTEXT_DEMO)
                putString(KEY_CONTEXT_VALUE, context.assetKey)
            }
        }
        seed.recentContext?.localMediaStoreAssetKey?.let { key ->
            putString(KEY_RECENT_LOCAL_VOLUME, key.volumeName)
            putLong(KEY_RECENT_LOCAL_ID, key.mediaStoreId)
        }
        seed.recentContext?.collection?.playlist?.let { playlist ->
            putString(KEY_RECENT_PLAYLIST_REF, playlist.playlistRef.canonicalId())
            putString(KEY_RECENT_PLAYLIST_TITLE, playlist.title)
            putString(KEY_RECENT_PLAYLIST_CREATOR, playlist.creator)
            playlist.songCount?.let { putInt(KEY_RECENT_PLAYLIST_COUNT, it) }
            putString(KEY_RECENT_PLAYLIST_ARTWORK, playlist.artworkUrl)
        }
        seed.recentContext?.collection?.album?.let { album ->
            putString(KEY_RECENT_ALBUM_REF, album.albumRef.canonicalId())
            putString(KEY_RECENT_ALBUM_TITLE, album.title)
            putString(KEY_RECENT_ALBUM_ARTIST, album.artist)
            album.songCount?.let { putInt(KEY_RECENT_ALBUM_COUNT, it) }
            putString(KEY_RECENT_ALBUM_ARTWORK, album.artworkUrl)
        }
    }

    private fun decodeEntry(bundle: Bundle, schemaVersion: Int): PlaybackQueueEntry? {
        if (
            schemaVersion == PlaybackSessionContract.SCHEMA_VERSION &&
            !bundle.hasExactRuntimeTypes(
                listOf(V6Field(KEY_OCCURRENCE_ID, V6RuntimeType.STRING, required = true, nullable = false)),
            )
        ) return null
        val seed = decodeSeed(bundle, schemaVersion) ?: return null
        val occurrenceId = bundle.getString(KEY_OCCURRENCE_ID)?.takeIf(String::isNotBlank) ?: return null
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrenceId),
            song = seed.song,
            source = seed.source,
            sourceContext = seed.sourceContext,
            remoteBinding = seed.remoteBinding,
            recentContext = seed.recentContext,
            presentation = seed.presentation,
            rankIdentityKey = seed.rankIdentityKey,
        )
    }

    private fun decodeSeed(bundle: Bundle, schemaVersion: Int): PlaybackQueueSeed? {
        if (!seedFieldsAllowedForSchema(bundle, schemaVersion)) return null
        if (
            schemaVersion == PlaybackSessionContract.SCHEMA_VERSION &&
            !v6SeedRuntimeTypesValid(bundle)
        ) return null
        val songId = bundle.getString(KEY_SONG_ID)
        if (songId != null && songId.isBlank()) return null
        val presentation = bundle.getBundle("presentation")
            ?.let { decodePresentation(it, strictV6Types = schemaVersion == PlaybackSessionContract.SCHEMA_VERSION) }
            ?: return null
        val isCloud = bundle.getString(KEY_SOURCE) == PlaybackQueueSource.PrivateMusicCloud.name
        val isProviderNative = bundle.getString(KEY_SOURCE) == PlaybackQueueSource.ProviderNativeRemote.name
        if ((isCloud || isProviderNative) && presentation.title.isBlank()) return null
        val title = bundle.getString(KEY_TITLE)?.takeIf { isCloud || it.isNotBlank() } ?: if (songId == null) presentation.title else return null
        val artist = bundle.getString(KEY_ARTIST) ?: if (songId == null) presentation.artist else return null
        val quality = bundle.getString(KEY_QUALITY)?.let { name -> AudioQuality.entries.firstOrNull { it.name == name } }
            ?: if (songId == null) AudioQuality.Unknown else return null
        val access = when (bundle.getString(KEY_ACCESS_TYPE)) {
            ACCESS_FREE -> PlaybackAccess.Free
            ACCESS_VIP -> PlaybackAccess.VipRequired
            ACCESS_UNAVAILABLE -> PlaybackAccess.Unavailable(bundle.getString(KEY_ACCESS_REASON))
            ACCESS_UNRESOLVED -> PlaybackAccess.Unresolved
            else -> if (songId == null) PlaybackAccess.Unresolved else return null
        }
        val artistRefId = bundle.getString(KEY_ARTIST_REF_ID)
        val artistRefName = bundle.getString(KEY_ARTIST_REF_NAME)
        if ((artistRefId == null) != (artistRefName == null)) return null
        val artistRef = if (artistRefId != null && artistRefName != null) {
            ArtistRef(artistRefId, artistRefName)
        } else null
        val durationMs = if (bundle.containsKey(KEY_DURATION_MS)) bundle.getLong(KEY_DURATION_MS) else null
        if (durationMs != null && durationMs < 0L) return null
        val source = bundle.getString(KEY_SOURCE)
            ?.let { name -> PlaybackQueueSource.entries.firstOrNull { it.name == name } } ?: return null
        val rankIdentityKey = bundle.getString(KEY_RANK_IDENTITY)?.takeIf(String::isNotBlank)
        if (bundle.containsKey(KEY_RANK_IDENTITY) && rankIdentityKey == null) return null
        val sourceContext = when (bundle.getString(KEY_CONTEXT_TYPE)) {
            "private_cloud" -> runCatching {
                val provider = com.wenking.samoyedmusic.feature.account.auth.AccountProvider.valueOf(requireNotNull(bundle.getString("cloud_account_provider")))
                val account = com.wenking.samoyedmusic.feature.account.auth.AccountIdentity(provider, requireNotNull(bundle.getString("cloud_account_id")))
                val namespace = when (bundle.getString("cloud_session_namespace")) {
                    null, "standard" -> com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.STANDARD
                    "lite" -> com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE
                    else -> error("Unsupported Cloud session namespace.")
                }
                PlaybackSourceContext.PrivateMusicCloudResolution(
                    com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId(account, requireNotNull(bundle.getString("cloud_membership_id")), namespace),
                    CloudPlaybackSourceRef(requireNotNull(bundle.getString("cloud_hash")), bundle.getString("cloud_audio_id"), bundle.getString("cloud_album_audio_id"), bundle.getString("cloud_file_name")),
                )
            }.getOrNull() ?: return null
            CONTEXT_REMOTE -> PlaybackSourceContext.RemoteResolution
            CONTEXT_KUGOU_PROVIDER_NATIVE -> runCatching {
                PlaybackSourceContext.KugouProviderNativeResolution(
                    providerAlbumAudioId = requireNotNull(bundle.getString(KEY_PROVIDER_NATIVE_ALBUM_AUDIO_ID)),
                    providerAudioId = bundle.getString(KEY_PROVIDER_NATIVE_AUDIO_ID),
                    providerAlbumId = bundle.getString(KEY_PROVIDER_NATIVE_ALBUM_ID),
                    providerHash = requireNotNull(bundle.getString(KEY_PROVIDER_NATIVE_HASH)),
                    rankIdentityKey = requireNotNull(bundle.getString(KEY_PROVIDER_NATIVE_RANK_IDENTITY)),
                )
            }.getOrNull() ?: return null
            CONTEXT_LOCAL -> bundle.getString(KEY_CONTEXT_VALUE)?.takeIf(String::isNotBlank)
                ?.let(PlaybackSourceContext::LocalMediaLocation) ?: return null
            CONTEXT_DEMO -> bundle.getString(KEY_CONTEXT_VALUE)?.takeIf(String::isNotBlank)
                ?.let(PlaybackSourceContext::DeterministicDemo) ?: return null
            else -> return null
        }
        if ((source == PlaybackQueueSource.PrivateMusicCloud) != (sourceContext is PlaybackSourceContext.PrivateMusicCloudResolution)) return null
        if ((source == PlaybackQueueSource.ProviderNativeRemote) != (sourceContext is PlaybackSourceContext.KugouProviderNativeResolution)) return null
        if (songId == null && source != PlaybackQueueSource.PrivateMusicCloud && source != PlaybackQueueSource.ProviderNativeRemote) return null
        if (source == PlaybackQueueSource.ProviderNativeRemote && songId != null) return null
        val hasLocalVolume = bundle.containsKey(KEY_RECENT_LOCAL_VOLUME)
        val hasLocalId = bundle.containsKey(KEY_RECENT_LOCAL_ID)
        if (hasLocalVolume != hasLocalId) return null
        val localAssetKey = if (hasLocalVolume) {
            val volume = bundle.getString(KEY_RECENT_LOCAL_VOLUME)?.takeIf(String::isNotBlank) ?: return null
            val id = bundle.getLong(KEY_RECENT_LOCAL_ID)
            if (id < 0L) return null
            MediaStoreAssetKey(volume, id)
        } else null
        val playlistRefValue = bundle.getString(KEY_RECENT_PLAYLIST_REF)
        val playlist = if (playlistRefValue != null) {
            val ref = RemoteCatalogRef.parseCanonicalId(playlistRefValue)
                ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Playlist }
                ?: return null
            val playlistTitle = bundle.getString(KEY_RECENT_PLAYLIST_TITLE)?.takeIf(String::isNotBlank) ?: return null
            AudioPlaybackPlaylistContext(
                playlistRef = ref,
                title = playlistTitle,
                creator = bundle.getString(KEY_RECENT_PLAYLIST_CREATOR),
                songCount = if (bundle.containsKey(KEY_RECENT_PLAYLIST_COUNT)) bundle.getInt(KEY_RECENT_PLAYLIST_COUNT) else null,
                artworkUrl = bundle.getString(KEY_RECENT_PLAYLIST_ARTWORK),
            )
        } else {
            if (bundle.containsKey(KEY_RECENT_PLAYLIST_TITLE)) return null
            null
        }
        val albumRefValue = bundle.getString(KEY_RECENT_ALBUM_REF)
        val album = if (albumRefValue != null) {
            val ref = RemoteCatalogRef.parseCanonicalId(albumRefValue)
                ?.takeIf { it.entityKind == RemoteCatalogEntityKind.Album }
                ?: return null
            val albumTitle = bundle.getString(KEY_RECENT_ALBUM_TITLE)?.takeIf(String::isNotBlank) ?: return null
            AudioPlaybackAlbumContext(
                albumRef = ref,
                title = albumTitle,
                artist = bundle.getString(KEY_RECENT_ALBUM_ARTIST),
                songCount = if (bundle.containsKey(KEY_RECENT_ALBUM_COUNT)) bundle.getInt(KEY_RECENT_ALBUM_COUNT) else null,
                artworkUrl = bundle.getString(KEY_RECENT_ALBUM_ARTWORK),
            )
        } else {
            if (bundle.containsKey(KEY_RECENT_ALBUM_TITLE)) return null
            null
        }
        val collection = if (playlist != null || album != null) {
            AudioPlaybackCollectionContext(playlist = playlist, album = album)
        } else null
        val recentContext = if (localAssetKey != null || collection != null) {
            PlaybackRecentContext(localMediaStoreAssetKey = localAssetKey, collection = collection)
        } else null
        val song = if (songId == null) null else Song(
                id = songId,
                hash = bundle.getString(KEY_HASH),
                title = title,
                artist = artist,
                album = bundle.getString(KEY_ALBUM),
                artworkUrl = bundle.getString(KEY_ARTWORK_URL),
                durationMs = durationMs,
                quality = quality,
                playbackAccess = access,
                artistRef = artistRef,
                providerAlbumAudioId = bundle.getString(KEY_PROVIDER_ALBUM_AUDIO_ID),
                providerAudioId = bundle.getString(KEY_PROVIDER_AUDIO_ID),
                providerAlbumId = bundle.getString(KEY_PROVIDER_ALBUM_ID),
            )
        val providerBound =
            (source == PlaybackQueueSource.RemoteCatalog && sourceContext == PlaybackSourceContext.RemoteResolution) ||
                (source == PlaybackQueueSource.ProviderNativeRemote &&
                    sourceContext is PlaybackSourceContext.KugouProviderNativeResolution)
        val remoteBinding = when (schemaVersion) {
            PlaybackSessionContract.SCHEMA_VERSION -> {
                if (providerBound) {
                    decodeRemoteBindingV6(bundle) ?: return null
                } else {
                    if (bindingKeys.any(bundle::containsKey)) return null
                    null
                }
            }
            PlaybackSessionContract.PREVIOUS_SCHEMA_VERSION,
            PlaybackSessionContract.LEGACY_SCHEMA_VERSION,
            -> {
                if (bindingKeys.any(bundle::containsKey)) return null
                legacyPlaybackRemoteBinding(song, source, sourceContext)
            }
            else -> return null
        }
        return runCatching {
            PlaybackQueueSeed(
            song = song,
            source = source,
            sourceContext = sourceContext,
            remoteBinding = remoteBinding,
            recentContext = recentContext,
            presentation = presentation,
            rankIdentityKey = rankIdentityKey,
            )
        }.getOrNull()
    }

    private val bindingKeys = listOf(
        KEY_KUGOU_BINDING_TYPE,
        KEY_KUGOU_BINDING_BACKEND,
        KEY_KUGOU_BINDING_NATIVE_ROLE,
        KEY_KUGOU_BINDING_NATIVE_VALUE,
    )

    private fun Bundle.encodeRemoteBinding(binding: KugouRemoteBinding) {
        putString(KEY_KUGOU_BINDING_TYPE, BINDING_TYPE_KUGOU_REMOTE)
        putString(
            KEY_KUGOU_BINDING_BACKEND,
            when (val provenance = binding.provenance) {
                is KugouBackendProvenance.Known -> when (provenance.backend) {
                    KugouBackend.STANDARD -> BACKEND_STANDARD
                    KugouBackend.LITE -> BACKEND_LITE
                }
                KugouBackendProvenance.UnknownLegacy -> BACKEND_LEGACY_UNKNOWN
            },
        )
        putString(KEY_KUGOU_BINDING_NATIVE_ROLE, binding.nativeIdentity.role.toWireValue())
        putString(KEY_KUGOU_BINDING_NATIVE_VALUE, binding.nativeIdentity.value)
    }

    private fun decodeRemoteBindingV6(bundle: Bundle): KugouRemoteBinding? {
        if (!bindingKeys.all(bundle::containsKey)) return null
        if (bundle.getString(KEY_KUGOU_BINDING_TYPE) != BINDING_TYPE_KUGOU_REMOTE) return null
        val provenance = when (bundle.getString(KEY_KUGOU_BINDING_BACKEND)) {
            BACKEND_STANDARD -> KugouBackendProvenance.Known(KugouBackend.STANDARD)
            BACKEND_LITE -> KugouBackendProvenance.Known(KugouBackend.LITE)
            BACKEND_LEGACY_UNKNOWN -> KugouBackendProvenance.UnknownLegacy
            else -> return null
        }
        val role = bundle.getString(KEY_KUGOU_BINDING_NATIVE_ROLE)
            ?.let(::kugouNativeIdentityRoleFromWireValue)
            ?: return null
        val value = bundle.getString(KEY_KUGOU_BINDING_NATIVE_VALUE)?.takeIf(String::isNotBlank) ?: return null
        return runCatching {
            KugouRemoteBinding(provenance, KugouNativeIdentity(role, value))
        }.getOrNull()
    }

    private fun KugouNativeIdentityRole.toWireValue(): String = when (this) {
        KugouNativeIdentityRole.MIX_SONG_ID -> "mix_song_id"
        KugouNativeIdentityRole.SONG_ID -> "song_id"
        KugouNativeIdentityRole.ALBUM_ID -> "album_id"
        KugouNativeIdentityRole.ALBUM_AUDIO_ID -> "album_audio_id"
        KugouNativeIdentityRole.AUDIO_ID -> "audio_id"
        KugouNativeIdentityRole.TRACK_ID -> "track_id"
        KugouNativeIdentityRole.ARTIST_ID -> "artist_id"
        KugouNativeIdentityRole.VIDEO_ID -> "video_id"
        KugouNativeIdentityRole.PLAYLIST_ID -> "playlist_id"
        KugouNativeIdentityRole.FILE_ID -> "file_id"
        KugouNativeIdentityRole.HASH -> "hash"
    }

    private fun kugouNativeIdentityRoleFromWireValue(value: String): KugouNativeIdentityRole? = when (value) {
        "mix_song_id" -> KugouNativeIdentityRole.MIX_SONG_ID
        "song_id" -> KugouNativeIdentityRole.SONG_ID
        "album_id" -> KugouNativeIdentityRole.ALBUM_ID
        "album_audio_id" -> KugouNativeIdentityRole.ALBUM_AUDIO_ID
        "audio_id" -> KugouNativeIdentityRole.AUDIO_ID
        "track_id" -> KugouNativeIdentityRole.TRACK_ID
        "artist_id" -> KugouNativeIdentityRole.ARTIST_ID
        "video_id" -> KugouNativeIdentityRole.VIDEO_ID
        "playlist_id" -> KugouNativeIdentityRole.PLAYLIST_ID
        "file_id" -> KugouNativeIdentityRole.FILE_ID
        "hash" -> KugouNativeIdentityRole.HASH
        else -> null
    }

    private fun seedFieldsAllowedForSchema(bundle: Bundle, schemaVersion: Int): Boolean = when (schemaVersion) {
        PlaybackSessionContract.LEGACY_SCHEMA_VERSION -> {
            bundle.getString(KEY_SOURCE) != PlaybackQueueSource.ProviderNativeRemote.name &&
                bundle.getString(KEY_CONTEXT_TYPE) != CONTEXT_KUGOU_PROVIDER_NATIVE &&
                listOf(
                    KEY_PROVIDER_NATIVE_ALBUM_AUDIO_ID,
                    KEY_PROVIDER_NATIVE_AUDIO_ID,
                    KEY_PROVIDER_NATIVE_ALBUM_ID,
                    KEY_PROVIDER_NATIVE_HASH,
                    KEY_PROVIDER_NATIVE_RANK_IDENTITY,
                    KEY_RANK_IDENTITY,
                ).none(bundle::containsKey)
        }
        PlaybackSessionContract.PREVIOUS_SCHEMA_VERSION -> bindingKeys.none(bundle::containsKey)
        PlaybackSessionContract.SCHEMA_VERSION -> true
        else -> false
    }

    private fun encodePresentation(value: PlaybackPresentation) = Bundle().apply {
        putString("title", value.title); putString("artist", value.artist)
        putString("album", value.album); putString("artwork", value.artworkUrl)
        value.durationMs?.let { putLong("duration", it) }
        putString("artist_ref_id", value.artistRef?.id); putString("artist_ref_name", value.artistRef?.name)
        putString("artwork_seed", value.artworkSeed)
        putString("access", when (value.playbackAccess) {
            PlaybackAccess.Free -> "free"
            PlaybackAccess.VipRequired -> "vip"
            is PlaybackAccess.Unavailable -> "unavailable"
            PlaybackAccess.Unresolved -> "unresolved"
        })
        putString("access_reason", (value.playbackAccess as? PlaybackAccess.Unavailable)?.reason)
    }

    private fun decodePresentation(
        bundle: Bundle,
        strictV6Types: Boolean,
    ): PlaybackPresentation? = runCatching {
        if (strictV6Types && !v6PresentationRuntimeTypesValid(bundle)) return null
        val id = bundle.getString("artist_ref_id")
        val name = bundle.getString("artist_ref_name")
        require((id == null) == (name == null))
        require(!bundle.containsKey("duration") || bundle.getLong("duration") >= 0L)
        PlaybackPresentation(
            title = requireNotNull(bundle.getString("title")), artist = requireNotNull(bundle.getString("artist")),
            album = bundle.getString("album"), artworkUrl = bundle.getString("artwork"),
            durationMs = if (bundle.containsKey("duration")) bundle.getLong("duration") else null,
            artistRef = if (id != null && name != null) ArtistRef(id, name) else null,
            artworkSeed = requireNotNull(bundle.getString("artwork_seed")),
            playbackAccess = when (bundle.getString("access")) {
                "free" -> PlaybackAccess.Free
                "vip" -> PlaybackAccess.VipRequired
                "unavailable" -> PlaybackAccess.Unavailable(bundle.getString("access_reason"))
                "unresolved" -> PlaybackAccess.Unresolved
                else -> error("Invalid presentation access")
            },
        )
    }.getOrNull()

    private fun decodeError(bundle: Bundle): PlaybackError? {
        return when (bundle.getString(KEY_ERROR_TYPE)) {
            PlaybackError.SourceUnavailable::class.simpleName -> PlaybackError.SourceUnavailable(bundle.getString(KEY_ERROR_DETAIL))
            PlaybackError.UnsupportedSource::class.simpleName -> PlaybackError.UnsupportedSource(bundle.getString(KEY_ERROR_DETAIL))
            PlaybackError.EngineFailure::class.simpleName -> PlaybackError.EngineFailure(bundle.getString(KEY_ERROR_DETAIL))
            else -> null
        }
    }
}
