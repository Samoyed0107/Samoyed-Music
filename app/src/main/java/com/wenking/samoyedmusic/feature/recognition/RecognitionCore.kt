package com.wenking.samoyedmusic.feature.recognition

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionCandidate
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteResult
import java.util.UUID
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
private const val RECOGNITION_MAX_SECONDS = 15
private val RECOGNITION_REQUEST_SECONDS = setOf(3, 6, 9, 12, 15)

internal class RecognitionCanonicalMapper {
    internal fun map(candidate: KugouRecognitionCandidate): Song? {
        val nativeId = candidate.mixSongId?.trim()?.takeIf(String::isNotBlank) ?: return null
        val title = candidate.songName?.takeIf(String::isNotBlank) ?: return null
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return Song(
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
    }
}

sealed interface RecognitionResult {
    data class Matched(val songs: List<Song>) : RecognitionResult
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
    private val remote: RecognitionRemoteDataSource,
    private val mapper: RecognitionCanonicalMapper,
    private val fpidProvider: () -> String = { UUID.randomUUID().toString() },
    private val timeoutMillis: Long = RECOGNITION_DEADLINE_MS,
) {
    @Volatile private var activeSession: RecognitionAudioSource.Session? = null
    @Volatile private var activeJob: Job? = null
    @Volatile internal var retainedPcmByteCount: Int = 0
        private set
    @Volatile internal var lastSessionBufferCleared: Boolean = true
        private set

    internal suspend fun recognize(onPhase: (RecognitionPhase) -> Unit = {}): RecognitionResult {
        activeJob = currentCoroutineContext()[Job]
        return try {
            withTimeout(timeoutMillis) { recognizeWithinDeadline(onPhase) }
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

    private suspend fun recognizeWithinDeadline(onPhase: (RecognitionPhase) -> Unit): RecognitionResult {
        val buffer = ByteArray(RECOGNITION_CANONICAL_BYTES_PER_SECOND * RECOGNITION_MAX_SECONDS)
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
                val fpid = fpidProvider().takeIf(String::isNotBlank)
                    ?: return RecognitionResult.ProviderFailure(null, "Recognition session identity unavailable")
                onPhase(RecognitionPhase.Capturing)
                for (second in 1..RECOGNITION_MAX_SECONDS) {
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
                    if (second !in RECOGNITION_REQUEST_SECONDS) continue
                    val prefix = buffer.copyOf(retainedPcmByteCount)
                    val remoteResult = try {
                        onPhase(RecognitionPhase.Matching)
                        remote.recognize(fpid, prefix)
                    } finally {
                        prefix.fill(0)
                    }
                    when (remoteResult) {
                        RecognitionRemoteResult.NoMatch -> if (second < RECOGNITION_MAX_SECONDS) {
                            onPhase(RecognitionPhase.Capturing)
                        }
                        RecognitionRemoteResult.NetworkFailure -> return RecognitionResult.NetworkFailure
                        RecognitionRemoteResult.TimedOut -> return RecognitionResult.TimedOut
                        is RecognitionRemoteResult.ProviderFailure -> return RecognitionResult.ProviderFailure(
                            remoteResult.code,
                            remoteResult.message,
                        )
                        is RecognitionRemoteResult.Matched -> {
                            val songs = remoteResult.candidates.mapNotNull(mapper::map)
                            if (songs.isEmpty()) {
                                return RecognitionResult.ProviderFailure(null, "Recognition response lacked canonical mixsongid")
                            }
                            return RecognitionResult.Matched(songs)
                        }
                    }
                }
                return RecognitionResult.NoMatch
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

sealed interface RecognitionState {
    data object Idle : RecognitionState
    data object Capturing : RecognitionState
    data object Matching : RecognitionState
    data class Matched(val songs: List<Song>) : RecognitionState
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

    fun start() {
        if (job?.isActive == true) return
        generation += 1L
        val commandGeneration = generation
        mutableState.value = RecognitionState.Capturing
        job = scope.launch {
            val result = repository.recognize { phase ->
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

    fun reset() {
        generation += 1L
        if (job?.isActive == true) repository.cancel()
        job?.cancel()
        job = null
        mutableState.value = RecognitionState.Idle
    }
}

private fun RecognitionResult.toState(): RecognitionState = when (this) {
    is RecognitionResult.Matched -> RecognitionState.Matched(songs)
    RecognitionResult.NoMatch -> RecognitionState.NoMatch
    RecognitionResult.PermissionDenied -> RecognitionState.PermissionDenied
    RecognitionResult.AudioUnavailable -> RecognitionState.AudioUnavailable
    RecognitionResult.NetworkFailure -> RecognitionState.NetworkFailure
    is RecognitionResult.ProviderFailure -> RecognitionState.ProviderFailure(code, message)
    RecognitionResult.TimedOut -> RecognitionState.TimedOut
    RecognitionResult.Cancelled -> RecognitionState.Cancelled
}
