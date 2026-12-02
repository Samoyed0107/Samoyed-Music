package com.wenking.samoyedmusic.playback.oem

import android.os.Build
import android.os.Parcel
import android.os.SystemClock
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import com.hchen.superlyricapi.Publisher
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import java.nio.charset.StandardCharsets
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class TimedLyricFrame(
    val currentIndex: Int?,
    val currentLine: String?,
    val nextLine: String?,
    val nextBoundaryMs: Long?,
)

internal fun resolveTimedLyricFrame(lines: List<TimedLyricLine>, positionMs: Long): TimedLyricFrame {
    if (lines.isEmpty()) return TimedLyricFrame(null, null, null, null)
    val position = positionMs.coerceAtLeast(0L)
    val currentIndex = lines.indexOfLast { it.startPositionMs <= position }.takeIf { it >= 0 }
    if (currentIndex == null) {
        return TimedLyricFrame(null, null, lines.first().text, lines.first().startPositionMs)
    }
    val next = lines.getOrNull(currentIndex + 1)
    return TimedLyricFrame(
        currentIndex = currentIndex,
        currentLine = lines[currentIndex].text,
        nextLine = next?.text,
        nextBoundaryMs = next?.startPositionMs,
    )
}

internal fun isXiaomiFamily(manufacturer: String = Build.MANUFACTURER): Boolean {
    val value = manufacturer.lowercase()
    return value.contains("xiaomi") || value.contains("redmi") || value.contains("poco")
}

internal fun isVivoFamily(manufacturer: String = Build.MANUFACTURER): Boolean {
    val value = manufacturer.lowercase()
    return value.contains("vivo") || value.contains("iqoo")
}

internal class MultiOemLyricsPublisher(
    context: android.content.Context,
    private val player: ExoPlayer,
    private val playerLyrics: PlayerLyrics,
    private val scope: CoroutineScope,
    private val colorOsLineObserver: ((String?, String?) -> Unit)? = null,
    private val colorOsDocumentObserver: ((String?, String?) -> Unit)? = null,
    private val descriptionLineObserver: ((String?, String?) -> Unit)? = null,
    private val colorOsDocumentReapplyObserver: ((String?) -> Unit)? = null,
    private val superLyricPublish: (
        mediaId: String,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long?,
        source: List<TimedLyricLine>,
        includeWords: Boolean,
        includeTranslation: Boolean,
        includePhonetic: Boolean,
    ) -> Publisher.PublishResult = { mediaId, title, artist, album, durationMs, source, includeWords, includeTranslation, includePhonetic ->
        SuperLyricV4Publisher.publish(
            mediaId = mediaId,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            source = source,
            includeWords = includeWords,
            includeTranslation = includeTranslation,
            includePhonetic = includePhonetic,
        )
    },
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val maxMetadataBytes: Int = MAX_METADATA_BYTES,
    private val colorOsReapplyDelayMs: Long = COLOR_OS_REAPPLY_DELAY_MS,
) : AutoCloseable {
    private val hyperOs = HyperOsFocusPublisher(context)
    private val originOs = OriginOsSuperXPublisher(context)
    private val xiaomiDevice = isXiaomiFamily()
    private val vivoDevice = isVivoFamily()

    private var currentEntry: PlaybackQueueEntry? = null
    private var currentTimed: LyricsContent.Timed? = null
    private var lineJob: Job? = null
    private var colorOsReapplyJob: Job? = null
    private var lastColorOsWholeToken: String? = null
    private var lastSuperLyricWholeToken: String? = null
    private var superLyricRetryToken: String? = null
    private var superLyricRetryAttempts: Int = 0
    private var lastSuperLyricAttemptMs: Long = 0L
    private var lastLineToken: String? = null
    private var lastSnapshotIsPlaying: Boolean = false
    private var closed = false

    init {
        playerLyrics.setMaterializationObserver {
            if (!closed) refreshMaterializedLyrics()
        }
    }

    fun onPlaybackSnapshot(snapshot: PlaybackEngineSnapshot) {
        if (closed) return
        val next = snapshot.currentOccurrence
        val occurrenceChanged = currentEntry?.occurrenceId != next?.occurrenceId
        if (occurrenceChanged) {
            lineJob?.cancel()
            lineJob = null
            colorOsReapplyJob?.cancel()
            colorOsReapplyJob = null
            currentTimed = null
            lastColorOsWholeToken = null
            lastSuperLyricWholeToken = null
            resetSuperLyricRetryState()
            lastLineToken = null
            lastSnapshotIsPlaying = false
            runCatching { colorOsLineObserver?.invoke(null, null) }
            runCatching { descriptionLineObserver?.invoke(null, null) }
            runCatching { colorOsDocumentObserver?.invoke(null, null) }
            runCatching { hyperOs.clear() }
            runCatching { originOs.clear() }
            runCatching { if (next == null) SuperLyricV4Publisher.clear() }
        }
        val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
        if (!occurrenceChanged && !lastSnapshotIsPlaying && isPlaying && lastSuperLyricWholeToken == null) {
            resetSuperLyricRetryState()
        }
        lastSnapshotIsPlaying = isPlaying
        currentEntry = next
        playerLyrics.acceptCurrentPlayback(next)
        refreshMaterializedLyrics()
        if (!occurrenceChanged) scheduleLineBoundary()
    }

    private fun refreshMaterializedLyrics() {
        val entry = currentEntry ?: run {
            clearOwnedLyricOutputs()
            return
        }
        val materialization = playerLyrics.materializationSnapshot()
        if (materialization.identity?.occurrenceId != entry.occurrenceId) return

        when (val state = materialization.state) {
            is PlayerLyricsLoadState.Content -> {
                val timed = state.lyrics as? LyricsContent.Timed
                if (timed == null) {
                    currentTimed = null
                    clearOwnedLyricOutputs()
                    return
                }
                currentTimed = timed
                val wholeToken = entry.occurrenceId.value + ":" +
                    materialization.generation + ":" + timed.hashCode()
                if (wholeToken != lastColorOsWholeToken) {
                    publishColorOsWholeDocument(entry, timed, materialization.generation, wholeToken)
                }
                if (wholeToken != lastSuperLyricWholeToken) {
                    publishSuperLyricWholeDocument(entry, timed, wholeToken)
                }
                publishCurrentLineIfChanged()
                scheduleLineBoundary()
            }

            is PlayerLyricsLoadState.Loading,
            is PlayerLyricsLoadState.Error,
            is PlayerLyricsLoadState.Unavailable,
            PlayerLyricsLoadState.Idle -> {
                currentTimed = null
                clearOwnedLyricOutputs()
            }
        }
    }

    private fun publishColorOsWholeDocument(
        entry: PlaybackQueueEntry,
        timed: LyricsContent.Timed,
        generation: Long,
        wholeToken: String,
    ) {
        val initialItem = player.currentMediaItem ?: return
        if (initialItem.mediaId != entry.occurrenceId.value) return

        for ((includeWords, includeTranslation) in COLOR_OS_TIERS) {
            val payload = ColorOsLyricPort.encode(
                songId = entry.song?.id ?: entry.occurrenceId.value,
                title = entry.presentation.title,
                artist = entry.presentation.artist,
                album = entry.presentation.album,
                durationMs = entry.presentation.durationMs,
                generation = generation,
                sourceLines = timed.lines,
                includeWords = includeWords,
                includeTranslation = includeTranslation,
            ) ?: continue
            if (payload.toByteArray(StandardCharsets.UTF_8).size > maxMetadataBytes) continue
            val current = player.currentMediaItem ?: return
            if (current.mediaId != entry.occurrenceId.value) return
            val patched = ColorOsMetadataPatch.attachIfCurrent(
                item = current,
                liveMediaId = player.currentMediaItem?.mediaId,
                capturedMediaId = entry.occurrenceId.value,
                lyricInfo = payload,
            ) ?: return
            if (estimateMetadataParcelBytes(patched.mediaMetadata) > maxMetadataBytes) continue

            // Payload belongs to MediaSession presentation only. A real ExoPlayer replaceMediaItem
            // recreates DeferredRemoteMediaSource, can retire its guard, and can advance a pending
            // nonzero queue selection before its audio source is materialized.
            val published = runCatching { colorOsDocumentObserver?.invoke(entry.occurrenceId.value, payload) }.isSuccess
            if (!published) return
            lastColorOsWholeToken = wholeToken
            scheduleColorOsDocumentReapply(entry, wholeToken)
            return
        }

        if (player.currentMediaItem?.mediaId == entry.occurrenceId.value) {
            lastColorOsWholeToken = wholeToken
        }
    }

    private fun scheduleColorOsDocumentReapply(
        entry: PlaybackQueueEntry,
        wholeToken: String,
    ) {
        colorOsReapplyJob?.cancel()
        colorOsReapplyJob = null
        val reapplyObserver = colorOsDocumentReapplyObserver ?: return
        colorOsReapplyJob = scope.launch {
            delay(colorOsReapplyDelayMs.coerceAtLeast(0L))
            if (
                !closed &&
                currentEntry?.occurrenceId == entry.occurrenceId &&
                lastColorOsWholeToken == wholeToken &&
                player.currentMediaItem?.mediaId == entry.occurrenceId.value
            ) {
                runCatching { reapplyObserver.invoke(entry.occurrenceId.value) }
            }
        }
    }

    private fun publishSuperLyricWholeDocument(
        entry: PlaybackQueueEntry,
        timed: LyricsContent.Timed,
        wholeToken: String,
    ) {
        if (wholeToken == lastSuperLyricWholeToken) return
        val nowMs = clockMs()
        if (
            wholeToken == superLyricRetryToken &&
            (superLyricRetryAttempts >= MAX_SUPER_LYRIC_RETRY_ATTEMPTS ||
                nowMs - lastSuperLyricAttemptMs < SUPER_LYRIC_RETRY_COOLDOWN_MS)
        ) {
            return
        }

        for ((index, tier) in SUPER_LYRIC_TIERS.withIndex()) {
            val result = runCatching {
                superLyricPublish(
                    entry.occurrenceId.value,
                    entry.presentation.title,
                    entry.presentation.artist,
                    entry.presentation.album,
                    entry.presentation.durationMs,
                    timed.lines,
                    tier.includeWords,
                    tier.includeTranslation,
                    tier.includePhonetic,
                )
            }.getOrElse { Publisher.PublishResult.SERVICE_UNAVAILABLE }

            when (result) {
                Publisher.PublishResult.OK -> {
                    lastSuperLyricWholeToken = wholeToken
                    resetSuperLyricRetryState()
                    return
                }

                Publisher.PublishResult.PAYLOAD_TOO_LARGE -> {
                    if (index == SUPER_LYRIC_TIERS.lastIndex) {
                        lastSuperLyricWholeToken = wholeToken
                        resetSuperLyricRetryState()
                        return
                    }
                }

                Publisher.PublishResult.SERVICE_UNAVAILABLE,
                Publisher.PublishResult.REJECTED_TRACK_MISMATCH -> {
                    superLyricRetryAttempts =
                        if (superLyricRetryToken == wholeToken) superLyricRetryAttempts + 1 else 1
                    superLyricRetryToken = wholeToken
                    lastSuperLyricAttemptMs = nowMs
                    return
                }

                Publisher.PublishResult.REJECTED,
                Publisher.PublishResult.REJECTED_NOT_REGISTERED,
                Publisher.PublishResult.REJECTED_QUOTA,
                Publisher.PublishResult.REJECTED_MALFORMED -> {
                    lastSuperLyricWholeToken = wholeToken
                    resetSuperLyricRetryState()
                    return
                }
            }
        }
    }

    private fun resetSuperLyricRetryState() {
        superLyricRetryToken = null
        superLyricRetryAttempts = 0
        lastSuperLyricAttemptMs = 0L
    }

    private fun clearOwnedLyricOutputs() {
        lineJob?.cancel()
        lineJob = null
        colorOsReapplyJob?.cancel()
        colorOsReapplyJob = null
        lastColorOsWholeToken = null
        lastSuperLyricWholeToken = null
        resetSuperLyricRetryState()
        lastLineToken = null
        runCatching { colorOsLineObserver?.invoke(null, null) }
        runCatching { descriptionLineObserver?.invoke(null, null) }
        runCatching { hyperOs.clear() }
        runCatching { originOs.clear() }
        runCatching { SuperLyricV4Publisher.clear() }
        val entry = currentEntry
        if (entry == null) {
            runCatching { colorOsDocumentObserver?.invoke(null, null) }
        } else if (player.currentMediaItem?.mediaId == entry.occurrenceId.value) {
            runCatching { colorOsDocumentObserver?.invoke(entry.occurrenceId.value, null) }
        }
    }

    private fun publishCurrentLineIfChanged() {
        if (!xiaomiDevice && !vivoDevice && colorOsLineObserver == null && descriptionLineObserver == null) return
        val entry = currentEntry ?: return
        val timed = currentTimed ?: return
        if (player.currentMediaItem?.mediaId != entry.occurrenceId.value) return
        val frame = resolveTimedLyricFrame(timed.lines, player.currentPosition)
        val currentLine = frame.currentLine ?: run {
            if (lastLineToken != null) {
                lastLineToken = null
                runCatching { colorOsLineObserver?.invoke(null, null) }
                runCatching { descriptionLineObserver?.invoke(null, null) }
                if (xiaomiDevice) runCatching { hyperOs.clear() }
                if (vivoDevice) runCatching { originOs.clear() }
            }
            return
        }
        val token = entry.occurrenceId.value + ":" + frame.currentIndex + ":" + currentLine
        if (token == lastLineToken) return
        lastLineToken = token
        runCatching { colorOsLineObserver?.invoke(entry.occurrenceId.value, currentLine) }
        runCatching { descriptionLineObserver?.invoke(entry.occurrenceId.value, currentLine) }

        if (xiaomiDevice) {
            runCatching {
                hyperOs.publish(
                    title = entry.presentation.title,
                    currentLine = currentLine,
                    nextLine = frame.nextLine,
                )
            }
        }
        if (vivoDevice) {
            runCatching {
                originOs.publish(
                    trackKey = entry.occurrenceId.value,
                    title = entry.presentation.title,
                    artist = entry.presentation.artist,
                    currentLine = currentLine,
                )
            }
        }
    }

    private fun scheduleLineBoundary() {
        lineJob?.cancel()
        lineJob = null
        if ((!xiaomiDevice && !vivoDevice && colorOsLineObserver == null && descriptionLineObserver == null) || !player.isPlaying) return
        val entry = currentEntry ?: return
        val timed = currentTimed ?: return
        if (player.currentMediaItem?.mediaId != entry.occurrenceId.value) return
        val positionMs = player.currentPosition
        val frame = resolveTimedLyricFrame(timed.lines, positionMs)
        val boundary = frame.nextBoundaryMs ?: return
        // Lyric boundaries use media time; coroutine delay uses wall time.
        val remainingMs = ceil(
            (boundary - positionMs).coerceAtLeast(0L).toDouble() / player.playbackParameters.speed,
        ).toLong().coerceAtLeast(MIN_BOUNDARY_DELAY_MS)
        val occurrenceId = entry.occurrenceId
        lineJob = scope.launch {
            delay(remainingMs)
            if (
                closed ||
                currentEntry?.occurrenceId != occurrenceId ||
                player.currentMediaItem?.mediaId != occurrenceId.value
            ) return@launch
            publishCurrentLineIfChanged()
            scheduleLineBoundary()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        lastSnapshotIsPlaying = false
        runCatching { colorOsLineObserver?.invoke(null, null) }
        runCatching { descriptionLineObserver?.invoke(null, null) }
        runCatching { colorOsDocumentObserver?.invoke(null, null) }
        playerLyrics.setMaterializationObserver(null)
        lineJob?.cancel()
        lineJob = null
        colorOsReapplyJob?.cancel()
        colorOsReapplyJob = null
        runCatching { hyperOs.clear() }
        runCatching { originOs.clear() }
        runCatching { SuperLyricV4Publisher.clear() }
    }

    @Suppress("DEPRECATION")
    private fun estimateMetadataParcelBytes(metadata: MediaMetadata): Int = runCatching {
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(metadata.toBundle())
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }.getOrDefault(Int.MAX_VALUE)

    private companion object {
        const val MAX_METADATA_BYTES = 512 * 1024
        const val MIN_BOUNDARY_DELAY_MS = 40L
        const val COLOR_OS_REAPPLY_DELAY_MS = 800L
        const val MAX_SUPER_LYRIC_RETRY_ATTEMPTS = 5
        const val SUPER_LYRIC_RETRY_COOLDOWN_MS = 2_000L

        val COLOR_OS_TIERS = listOf(
            true to true,
            false to true,
            false to false,
        )

        data class SuperLyricTier(
            val includeWords: Boolean,
            val includeTranslation: Boolean,
            val includePhonetic: Boolean,
        )

        val SUPER_LYRIC_TIERS = listOf(
            SuperLyricTier(includeWords = true, includeTranslation = true, includePhonetic = true),
            SuperLyricTier(includeWords = false, includeTranslation = true, includePhonetic = true),
            SuperLyricTier(includeWords = false, includeTranslation = true, includePhonetic = false),
            SuperLyricTier(includeWords = false, includeTranslation = false, includePhonetic = false),
        )
    }
}
