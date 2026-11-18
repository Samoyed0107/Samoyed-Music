package com.wenking.samoyedmusic.playback.oem

import android.os.Build
import android.os.Parcel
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
) : AutoCloseable {
    private val hyperOs = HyperOsFocusPublisher(context)
    private val originOs = OriginOsSuperXPublisher(context)
    private val xiaomiDevice = isXiaomiFamily()
    private val vivoDevice = isVivoFamily()

    private var currentEntry: PlaybackQueueEntry? = null
    private var currentTimed: LyricsContent.Timed? = null
    private var lineJob: Job? = null
    private var lastWholeToken: String? = null
    private var lastColorOsPayload: String? = null
    private var lastLineToken: String? = null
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
            currentTimed = null
            lastWholeToken = null
            lastColorOsPayload = null
            lastLineToken = null
            colorOsLineObserver?.invoke(null, null)
            hyperOs.clear()
            originOs.clear()
            if (next == null) SuperLyricV4Publisher.clear()
        }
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
                if (wholeToken != lastWholeToken) {
                    lastColorOsPayload = publishWholeDocument(entry, timed, materialization.generation)
                    lastWholeToken = wholeToken
                } else if (
                    player.currentMediaItem?.mediaId == entry.occurrenceId.value &&
                    player.currentMediaItem?.mediaMetadata?.extras?.getString("lyricInfo") != lastColorOsPayload
                ) {
                    // A same-occurrence source replacement can discard the prior MediaMetadata extras.
                    applyColorOsPayload(entry, lastColorOsPayload)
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

    private fun publishWholeDocument(
        entry: PlaybackQueueEntry,
        timed: LyricsContent.Timed,
        generation: Long,
    ): String? {
        val payload = ColorOsLyricPort.encode(
            songId = entry.song?.id ?: entry.occurrenceId.value,
            title = entry.presentation.title,
            artist = entry.presentation.artist,
            album = entry.presentation.album,
            durationMs = entry.presentation.durationMs,
            generation = generation,
            sourceLines = timed.lines,
        )
        applyColorOsPayload(entry, payload)

        runCatching {
            SuperLyricV4Publisher.publish(
                mediaId = entry.occurrenceId.value,
                title = entry.presentation.title,
                artist = entry.presentation.artist,
                album = entry.presentation.album,
                durationMs = entry.presentation.durationMs,
                source = timed.lines,
            )
        }.onSuccess { result ->
            if (result == Publisher.PublishResult.PAYLOAD_TOO_LARGE) Unit
        }
        return payload
    }

    private fun applyColorOsPayload(entry: PlaybackQueueEntry, lyricInfo: String?) {
        if (lyricInfo != null &&
            lyricInfo.toByteArray(StandardCharsets.UTF_8).size > MAX_METADATA_BYTES
        ) return
        val current = player.currentMediaItem ?: return
        if (current.mediaId != entry.occurrenceId.value) return
        val patched = ColorOsMetadataPatch.attachIfCurrent(
            item = current,
            liveMediaId = player.currentMediaItem?.mediaId,
            capturedMediaId = entry.occurrenceId.value,
            lyricInfo = lyricInfo,
        ) ?: return
        if (patched === current) return
        if (estimateMetadataParcelBytes(patched.mediaMetadata) > MAX_METADATA_BYTES) return
        val index = player.currentMediaItemIndex
        if (index < 0 || player.currentMediaItem?.mediaId != entry.occurrenceId.value) return
        player.replaceMediaItem(index, patched)
    }

    private fun clearOwnedLyricOutputs() {
        lineJob?.cancel()
        lineJob = null
        lastLineToken = null
        colorOsLineObserver?.invoke(null, null)
        hyperOs.clear()
        originOs.clear()
        SuperLyricV4Publisher.clear()
        currentEntry?.let { applyColorOsPayload(it, null) }
    }

    private fun publishCurrentLineIfChanged() {
        if (!xiaomiDevice && !vivoDevice && colorOsLineObserver == null) return
        val entry = currentEntry ?: return
        val timed = currentTimed ?: return
        if (player.currentMediaItem?.mediaId != entry.occurrenceId.value) return
        val frame = resolveTimedLyricFrame(timed.lines, player.currentPosition)
        val currentLine = frame.currentLine ?: return
        val token = entry.occurrenceId.value + ":" + frame.currentIndex + ":" + currentLine
        if (token == lastLineToken) return
        lastLineToken = token
        colorOsLineObserver?.invoke(entry.occurrenceId.value, currentLine)

        if (xiaomiDevice) {
            hyperOs.publish(
                title = entry.presentation.title,
                currentLine = currentLine,
                nextLine = frame.nextLine,
            )
        }
        if (vivoDevice) {
            originOs.publish(
                trackKey = entry.occurrenceId.value,
                title = entry.presentation.title,
                artist = entry.presentation.artist,
                currentLine = currentLine,
            )
        }
    }

    private fun scheduleLineBoundary() {
        lineJob?.cancel()
        lineJob = null
        if ((!xiaomiDevice && !vivoDevice && colorOsLineObserver == null) || !player.isPlaying) return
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
        colorOsLineObserver?.invoke(null, null)
        playerLyrics.setMaterializationObserver(null)
        lineJob?.cancel()
        lineJob = null
        hyperOs.clear()
        originOs.clear()
        SuperLyricV4Publisher.clear()
    }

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
    }
}
