package com.wenking.samoyedmusic.feature.recognition

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouter
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionCandidate
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteResult
import com.wenking.samoyedmusic.feature.search.KugouRepositoryRegistry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val RECOGNITION_DEADLINE_MS = 25_000L
private const val RECOGNITION_CAPTURE_SECONDS = 12

internal sealed interface RecognitionOperationBinding {
    data class Ready(
        val routeBinding: KugouOperationRouteBinding,
        val remote: RecognitionRemoteDataSource,
    ) : RecognitionOperationBinding
    data class Unavailable(val detail: String) : RecognitionOperationBinding
}

internal fun interface RecognitionOperationPort {
    fun bind(requestedBackend: KugouBackend): RecognitionOperationBinding
}

internal class RoutedRecognitionOperationPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) : RecognitionOperationPort {
    private val router = KugouCapabilityRouter(registry)
    override fun bind(requestedBackend: KugouBackend): RecognitionOperationBinding =
        when (val route = router.route(KugouCapability.RECOGNIZE_AUDIO, requestedBackend)) {
            is KugouRouteOutcome.Unavailable ->
                RecognitionOperationBinding.Unavailable("Recognition route unavailable: " + route.reason)
            is KugouRouteOutcome.Ready -> {
                if (route.binding.actualBackend != KugouBackend.STANDARD ||
                    route.binding.profileId != KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id
                ) {
                    RecognitionOperationBinding.Unavailable("Recognition route did not resolve to accepted Standard.")
                } else {
                    val remote = registry.recognitionRemoteDataSource(route.binding.actualBackend)
                        ?: return RecognitionOperationBinding.Unavailable("Recognition Standard adapter missing.")
                    RecognitionOperationBinding.Ready(route.binding, remote)
                }
            }
        }
}

internal data class RecognitionResolvedMatch(
    val song: Song,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
) {
    init {
        require(routeBinding.actualBackend == KugouBackend.STANDARD)
        require(routeBinding.profileId == KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id)
        require(remoteBinding.provenance == KugouBackendProvenance.Known(KugouBackend.STANDARD))
        require(remoteBinding.nativeIdentity.role == KugouNativeIdentityRole.MIX_SONG_ID)
    }
    fun toPlaybackQueueEntry() = PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = remoteBinding,
    )
}

internal class RecognitionCanonicalMapper {
    internal fun map(candidate: KugouRecognitionCandidate, routeBinding: KugouOperationRouteBinding): RecognitionResolvedMatch? {
        val nativeId = candidate.mixSongId?.trim()?.takeIf(String::isNotBlank) ?: return null
        val title = candidate.songName?.takeIf(String::isNotBlank) ?: return null
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        val song = Song(
            id = ref.canonicalId(),
            hash = candidate.hash128?.takeIf(String::isNotBlank)
                ?: candidate.hash192?.takeIf(String::isNotBlank)
                ?: candidate.hash320?.takeIf(String::isNotBlank),
            title = title,
            artist = candidate.singerName.orEmpty(),
            album = candidate.albumName,
            artworkUrl = candidate.artworkUrl,
            durationMs = candidate.duration128Ms ?: candidate.duration192Ms ?: candidate.duration320Ms,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = null,
        )
        return RecognitionResolvedMatch(
            song = song,
            routeBinding = routeBinding,
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(routeBinding.actualBackend),
                nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
            ),
        )
    }
}

internal sealed interface RecognitionResult {
    data class Matched(val matches: List<RecognitionResolvedMatch>) : RecognitionResult
    data object NoMatch : RecognitionResult
    data object PermissionDenied : RecognitionResult
    data object AudioUnavailable : RecognitionResult
    data object NetworkFailure : RecognitionResult
    data class ProviderFailure(val code: Int?, val message: String?) : RecognitionResult
    data object TimedOut : RecognitionResult
    data object Cancelled : RecognitionResult
}

internal enum class RecognitionPhase { Capturing, Matching }

internal class RecognitionRepository(
    private val audioSource: RecognitionAudioSource,
    private val operationPort: RecognitionOperationPort = RoutedRecognitionOperationPort(),
    private val mapper: RecognitionCanonicalMapper,
    private val fpidClockMillis: () -> Long = System::currentTimeMillis,
    private val timeoutMillis: Long = RECOGNITION_DEADLINE_MS,
) {
    @Volatile private var activeSession: RecognitionAudioSource.Session? = null
    @Volatile private var activeJob: Job? = null
    @Volatile internal var retainedPcmByteCount: Int = 0
        private set
    @Volatile internal var lastSessionBufferCleared: Boolean = true
        private set

    internal suspend fun recognize(
        requestedBackend: KugouBackend = KugouBackend.STANDARD,
        onPhase: (RecognitionPhase) -> Unit = {},
    ): RecognitionResult {
        activeJob = currentCoroutineContext()[Job]
        return try {
            withTimeout(timeoutMillis) { recognizeWithinDeadline(requestedBackend, onPhase) }
        } catch (_: TimeoutCancellationException) {
            RecognitionResult.TimedOut
        } catch (_: CancellationException) {
            RecognitionResult.Cancelled
        } finally {
            activeSession = null
            activeJob = null
        }
    }

    fun cancel() {
        activeSession?.cancel()
        activeJob?.cancel(CancellationException("Recognition cancelled"))
    }

    private suspend fun recognizeWithinDeadline(
        requestedBackend: KugouBackend,
        onPhase: (RecognitionPhase) -> Unit,
    ): RecognitionResult {
        val bound = when (val operation = operationPort.bind(requestedBackend)) {
            is RecognitionOperationBinding.Ready -> operation
            is RecognitionOperationBinding.Unavailable ->
                return RecognitionResult.ProviderFailure(null, operation.detail)
        }
        val fpid = fpidClockMillis().also { require(it >= 0L) }.toString()
        val buffer = ByteArray(RECOGNITION_CANONICAL_BYTES_PER_SECOND * RECOGNITION_CAPTURE_SECONDS)
        retainedPcmByteCount = 0
        lastSessionBufferCleared = false
        try {
            val opened = audioSource.open()
            val session = when (opened) {
                RecognitionAudioSource.OpenResult.PermissionDenied -> return RecognitionResult.PermissionDenied
                RecognitionAudioSource.OpenResult.AudioUnavailable -> return RecognitionResult.AudioUnavailable
                is RecognitionAudioSource.OpenResult.Ready -> opened.session
            }
            activeSession = session
            try {
                onPhase(RecognitionPhase.Capturing)
                for (second in 1..RECOGNITION_CAPTURE_SECONDS) {
                    when (val read = session.readCanonicalSecond()) {
                        RecognitionAudioSource.ReadResult.End -> return RecognitionResult.NoMatch
                        RecognitionAudioSource.ReadResult.AudioUnavailable -> return RecognitionResult.AudioUnavailable
                        is RecognitionAudioSource.ReadResult.Data -> {
                            if (read.pcm.size != RECOGNITION_CANONICAL_BYTES_PER_SECOND) {
                                read.pcm.fill(0)
                                return RecognitionResult.AudioUnavailable
                            }
                            read.pcm.copyInto(buffer, destinationOffset = retainedPcmByteCount)
                            retainedPcmByteCount += read.pcm.size
                            read.pcm.fill(0)
                        }
                    }
                }
                val requestBody = buffer.copyOf(retainedPcmByteCount)
                val remoteResult = try {
                    onPhase(RecognitionPhase.Matching)
                    bound.remote.recognize(fpid, requestBody)
                } finally {
                    requestBody.fill(0)
                }
                return when (remoteResult) {
                    RecognitionRemoteResult.NoMatch -> RecognitionResult.NoMatch
                    RecognitionRemoteResult.NetworkFailure -> RecognitionResult.NetworkFailure
                    RecognitionRemoteResult.TimedOut -> RecognitionResult.TimedOut
                    is RecognitionRemoteResult.ProviderFailure ->
                        RecognitionResult.ProviderFailure(remoteResult.code, remoteResult.message)
                    is RecognitionRemoteResult.Matched -> {
                        val matches = remoteResult.candidates.mapNotNull { mapper.map(it, bound.routeBinding) }
                        if (matches.isEmpty()) {
                            RecognitionResult.ProviderFailure(null, "Recognition response lacked canonical mixsongid")
                        } else RecognitionResult.Matched(matches)
                    }
                }
            } finally {
                session.close()
                activeSession = null
            }
        } finally {
            buffer.fill(0)
            retainedPcmByteCount = 0
            lastSessionBufferCleared = buffer.all { it == 0.toByte() }
        }
    }
}

internal sealed interface RecognitionState {
    data object Idle : RecognitionState
    data object Capturing : RecognitionState
    data object Matching : RecognitionState
    data class Matched(val matches: List<RecognitionResolvedMatch>) : RecognitionState
    data object NoMatch : RecognitionState
    data object PermissionDenied : RecognitionState
    data object AudioUnavailable : RecognitionState
    data object NetworkFailure : RecognitionState
    data class ProviderFailure(val code: Int?, val message: String?) : RecognitionState
    data object TimedOut : RecognitionState
    data object Cancelled : RecognitionState
}

internal class RecognitionStateOwner(
    private val repository: RecognitionRepository,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow<RecognitionState>(RecognitionState.Idle)
    val states: StateFlow<RecognitionState> = mutableState.asStateFlow()
    val state: RecognitionState
        get() = mutableState.value
    private var job: Job? = null
    private var generation: Long = 0L

    fun start(requestedBackend: KugouBackend = KugouBackend.STANDARD) {
        if (job?.isActive == true) return
        generation += 1L
        val commandGeneration = generation
        mutableState.value = RecognitionState.Capturing
        job = scope.launch {
            val result = repository.recognize(requestedBackend) { phase ->
                if (generation == commandGeneration) {
                    mutableState.value = when (phase) {
                        RecognitionPhase.Capturing -> RecognitionState.Capturing
                        RecognitionPhase.Matching -> RecognitionState.Matching
                    }
                }
            }
            if (generation == commandGeneration && state != RecognitionState.Cancelled) {
                mutableState.value = result.toState()
            }
            if (generation == commandGeneration) job = null
        }
    }

    fun cancel() {
        generation += 1L
        repository.cancel()
        job?.cancel()
        job = null
        mutableState.value = RecognitionState.Cancelled
    }

    fun cancelActive(): Boolean {
        if (job?.isActive != true) return false
        cancel()
        return true
    }

    fun permissionDenied() {
        generation += 1L
        if (job?.isActive == true) repository.cancel()
        job?.cancel()
        job = null
        mutableState.value = RecognitionState.PermissionDenied
    }

    fun reset() {
        generation += 1L
        if (job?.isActive == true) repository.cancel()
        job?.cancel()
        job = null
        mutableState.value = RecognitionState.Idle
    }
}

private fun RecognitionResult.toState(): RecognitionState = when (this) {
    is RecognitionResult.Matched -> RecognitionState.Matched(matches)
    RecognitionResult.NoMatch -> RecognitionState.NoMatch
    RecognitionResult.PermissionDenied -> RecognitionState.PermissionDenied
    RecognitionResult.AudioUnavailable -> RecognitionState.AudioUnavailable
    RecognitionResult.NetworkFailure -> RecognitionState.NetworkFailure
    is RecognitionResult.ProviderFailure -> RecognitionState.ProviderFailure(code, message)
    RecognitionResult.TimedOut -> RecognitionState.TimedOut
    RecognitionResult.Cancelled -> RecognitionState.Cancelled
}
