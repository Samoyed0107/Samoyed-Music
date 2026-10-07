package com.wenking.samoyedmusic.feature.recognition

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal const val RECOGNITION_SAMPLE_RATE_HZ = 8_000
internal const val RECOGNITION_CANONICAL_BYTES_PER_SECOND = 16_000

interface RecognitionAudioSource {
    suspend fun open(): OpenResult

    sealed interface OpenResult {
        data class Ready(val session: Session) : OpenResult
        data object PermissionDenied : OpenResult
        data object AudioUnavailable : OpenResult
    }

    interface Session : AutoCloseable {
        suspend fun readCanonicalSecond(): ReadResult
        fun cancel()
    }

    sealed interface ReadResult {
        data class Data(val pcm: ByteArray) : ReadResult
        data object End : ReadResult
        data object AudioUnavailable : ReadResult
    }
}

internal data class RecognitionCaptureCandidate(
    val audioSource: Int,
    val sampleRateHz: Int,
)

internal fun recognitionCaptureCandidates(): List<RecognitionCaptureCandidate> = listOf(
    RecognitionCaptureCandidate(MediaRecorder.AudioSource.MIC, RECOGNITION_SAMPLE_RATE_HZ),
    RecognitionCaptureCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, RECOGNITION_SAMPLE_RATE_HZ),
    RecognitionCaptureCandidate(MediaRecorder.AudioSource.MIC, 44_100),
    RecognitionCaptureCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, 44_100),
)

internal fun resamplePcm16Mono(input: ByteArray, sourceRateHz: Int, targetRateHz: Int): ByteArray {
    require(sourceRateHz > 0 && targetRateHz > 0)
    require(input.size % 2 == 0) { "PCM16 input must contain whole little-endian samples." }
    if (sourceRateHz == targetRateHz) return input.copyOf()
    val inputSamples = input.size / 2
    val outputSamples = ((inputSamples.toLong() * targetRateHz) / sourceRateHz).toInt()
    val output = ByteArray(outputSamples * 2)
    repeat(outputSamples) { outputIndex ->
        val sourceIndex = ((outputIndex.toLong() * sourceRateHz) / targetRateHz)
            .toInt()
            .coerceAtMost(inputSamples - 1)
        output[outputIndex * 2] = input[sourceIndex * 2]
        output[outputIndex * 2 + 1] = input[sourceIndex * 2 + 1]
    }
    return output
}

class AndroidRecognitionAudioSource(
    private val context: Context,
) : RecognitionAudioSource {
    @SuppressLint("MissingPermission")
    override suspend fun open(): RecognitionAudioSource.OpenResult {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return RecognitionAudioSource.OpenResult.PermissionDenied
        }
        recognitionCaptureCandidates().forEach { candidate ->
            val minBuffer = AudioRecord.getMinBufferSize(
                candidate.sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) return@forEach
            val recorder = runCatching {
                AudioRecord(
                    candidate.audioSource,
                    candidate.sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    max(minBuffer, candidate.sampleRateHz * 2),
                )
            }.getOrNull() ?: return@forEach
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return@forEach
            }
            val started = runCatching {
                recorder.startRecording()
                recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }.getOrDefault(false)
            if (!started) {
                runCatching { recorder.release() }
                return@forEach
            }
            return RecognitionAudioSource.OpenResult.Ready(
                AndroidRecognitionSession(recorder, candidate.sampleRateHz),
            )
        }
        return RecognitionAudioSource.OpenResult.AudioUnavailable
    }
}

internal fun interface RecognitionAudioReadPrimitive {
    fun read(buffer: ByteArray, offset: Int, byteCount: Int): Int
}

internal suspend fun readCanonicalRecognitionSecond(
    captureRateHz: Int,
    isClosed: () -> Boolean,
    readPrimitive: RecognitionAudioReadPrimitive,
    waitForMoreData: suspend () -> Unit = { delay(5L) },
): RecognitionAudioSource.ReadResult {
    currentCoroutineContext().ensureActive()
    if (isClosed()) return RecognitionAudioSource.ReadResult.End
    val raw = ByteArray(captureRateHz * 2)
    return try {
        var offset = 0
        while (offset < raw.size) {
            currentCoroutineContext().ensureActive()
            if (isClosed()) return RecognitionAudioSource.ReadResult.End
            val remaining = raw.size - offset
            val count = try {
                readPrimitive.read(raw, offset, remaining)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                if (isClosed()) return RecognitionAudioSource.ReadResult.End
                return RecognitionAudioSource.ReadResult.AudioUnavailable
            }
            currentCoroutineContext().ensureActive()
            when {
                count > remaining -> return RecognitionAudioSource.ReadResult.AudioUnavailable
                count > 0 -> offset += count
                count == 0 -> {
                    currentCoroutineContext().ensureActive()
                    if (isClosed()) return RecognitionAudioSource.ReadResult.End
                    waitForMoreData()
                    currentCoroutineContext().ensureActive()
                }
                isClosed() -> return RecognitionAudioSource.ReadResult.End
                else -> return RecognitionAudioSource.ReadResult.AudioUnavailable
            }
        }
        currentCoroutineContext().ensureActive()
        if (isClosed()) return RecognitionAudioSource.ReadResult.End
        val canonical = if (captureRateHz == RECOGNITION_SAMPLE_RATE_HZ) {
            raw.copyOf()
        } else {
            resamplePcm16Mono(raw, captureRateHz, RECOGNITION_SAMPLE_RATE_HZ)
        }
        if (canonical.size == RECOGNITION_CANONICAL_BYTES_PER_SECOND) {
            RecognitionAudioSource.ReadResult.Data(canonical)
        } else {
            canonical.fill(0)
            RecognitionAudioSource.ReadResult.AudioUnavailable
        }
    } finally {
        raw.fill(0)
    }
}

private class AndroidRecognitionSession(
    private val recorder: AudioRecord,
    private val captureRateHz: Int,
) : RecognitionAudioSource.Session {
    @Volatile private var closed = false

    override suspend fun readCanonicalSecond(): RecognitionAudioSource.ReadResult =
        readCanonicalRecognitionSecond(
            captureRateHz = captureRateHz,
            isClosed = { closed },
            readPrimitive = RecognitionAudioReadPrimitive { buffer, offset, byteCount ->
                recorder.read(buffer, offset, byteCount, AudioRecord.READ_NON_BLOCKING)
            },
        )

    override fun cancel() {
        if (closed) return
        closed = true
        runCatching { recorder.stop() }
        runCatching { recorder.release() }
    }

    override fun close() = cancel()
}
