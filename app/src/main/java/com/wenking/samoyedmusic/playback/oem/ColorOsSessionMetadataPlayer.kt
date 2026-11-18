package com.wenking.samoyedmusic.playback.oem

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi

/**
 * Debug-only, single-session ColorOS compatibility experiment.
 * Alters only MediaSession's presented metadata; the wrapped ExoPlayer item/queue is untouched.
 */
@UnstableApi
internal class ColorOsSessionMetadataPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {
    private data class Line(val occurrenceId: String, val text: String)
    private var currentLine: Line? = null

    fun updateLyricLine(occurrenceId: String?, text: String?) {
        val next = if (occurrenceId.isNullOrBlank() || text.isNullOrBlank()) null
            else Line(occurrenceId, text)
        if (currentLine == next) return
        currentLine = next
        invalidateState()
    }

    override fun getState(): SimpleBasePlayer.State {
        val state = super.getState()
        val line = currentLine ?: return state
        val item = getPlayer().currentMediaItem ?: return state
        if (!getPlayer().isPlaying || item.mediaId != line.occurrenceId) return state
        val presented = colorOsLyricMetadata(
            original = state.currentMetadata,
            lyricLine = line.text,
        )
        return state.buildUpon()
            .setPlaylist(state.timeline, state.currentTracks, presented)
            .build()
    }
}

internal fun colorOsLyricMetadata(original: MediaMetadata, lyricLine: String): MediaMetadata {
    val song = original.title?.toString().orEmpty()
    val artist = original.artist?.toString().orEmpty()
    val songInfo = listOf(song, artist).filter(String::isNotBlank).joinToString(" · ")
    return original.buildUpon()
        .setTitle(lyricLine)
        .setDisplayTitle(lyricLine)
        .setArtist(songInfo)
        .setSubtitle(songInfo)
        .build()
}
