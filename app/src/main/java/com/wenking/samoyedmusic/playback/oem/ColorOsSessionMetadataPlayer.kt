package com.wenking.samoyedmusic.playback.oem

import android.os.Bundle
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.wenking.samoyedmusic.playback.PlaybackTraversalCommand

/** Single-session lyrics presentation. Never mutates the wrapped ExoPlayer playlist or sources. */
@UnstableApi
internal class ColorOsSessionMetadataPlayer(
    player: Player,
    private val deferPrepare: () -> Boolean = { false },
    private val onPauseRequested: () -> Unit = {},
    private val pauseBeforeStop: () -> Boolean = { false },
    private val onStopRequested: () -> Unit = {},
    private val manualNavigation: ((PlaybackTraversalCommand) -> Boolean)? = null,
) : ForwardingSimpleBasePlayer(player) {
    private data class Line(val occurrenceId: String, val text: String)
    private data class Document(val occurrenceId: String, val lyricInfo: String)
    private var currentLine: Line? = null
    private var currentDocument: Document? = null
    private var recoveringRemoteOccurrenceId: String? = null
    private var remoteRecoveryInProgress = false

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val command = when (seekCommand) {
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ->
                PlaybackTraversalCommand.ExplicitPrevious
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ->
                PlaybackTraversalCommand.ExplicitNext
            else -> null
        }
        val navigate = manualNavigation
        if (command == null || navigate == null) return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        // BasePlayer also calls handleSeek with INDEX_UNSET at a native boundary.
        // Resolve by occurrence in the coordinator; never also forward the native seek.
        return if (navigate(command)) Futures.immediateVoidFuture()
            else Futures.immediateFailedFuture<Any>(IllegalStateException("Manual navigation rejected"))
    }

    // The session's Play callback will prepare the current deferred generation when needed.
    override fun handlePrepare(): ListenableFuture<*> =
        if (deferPrepare()) Futures.immediateVoidFuture() else super.handlePrepare()

    fun updateRecoveringRemoteOccurrence(occurrenceId: String?, inProgress: Boolean) {
        if (recoveringRemoteOccurrenceId == occurrenceId && remoteRecoveryInProgress == inProgress) return
        recoveringRemoteOccurrenceId = occurrenceId
        remoteRecoveryInProgress = inProgress
        invalidateState()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (!playWhenReady) onPauseRequested()
        return super.handleSetPlayWhenReady(playWhenReady)
    }

    override fun handleStop(): ListenableFuture<*> {
        // Native stop can retain both playWhenReady and the previous terminal error.
        if (pauseBeforeStop()) {
            onPauseRequested()
            onStopRequested()
            getPlayer().pause()
        }
        return super.handleStop()
    }

    fun updateLyricDocument(occurrenceId: String?, lyricInfo: String?) {
        val next = if (occurrenceId.isNullOrBlank() || lyricInfo.isNullOrBlank()) null
            else Document(occurrenceId, lyricInfo)
        if (currentDocument == next) return
        currentDocument = next
        invalidateState()
    }

    fun updateLyricLine(occurrenceId: String?, text: String?) {
        val next = if (occurrenceId.isNullOrBlank() || text.isNullOrBlank()) null
            else Line(occurrenceId, text)
        if (currentLine == next) return
        currentLine = next
        invalidateState()
    }

    override fun getState(): SimpleBasePlayer.State {
        val forwarded = super.getState()
        val native = if (manualNavigation != null) {
            val commands = forwarded.availableCommands.buildUpon()
            val hasCurrent = getPlayer().currentMediaItem != null && !forwarded.timeline.isEmpty
            for (command in intArrayOf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT)) {
                if (hasCurrent) commands.add(command) else commands.remove(command)
            }
            forwarded.buildUpon().setAvailableCommands(commands.build()).build()
        } else forwarded
        val item = getPlayer().currentMediaItem ?: return native
        val recoveringCurrentItem = recoveringRemoteOccurrenceId == item.mediaId
        val faultEnded = native.playbackState == Player.STATE_ENDED && deferPrepare()
        val state = if (recoveringCurrentItem || faultEnded) {
            val recovery = native.buildUpon().setAvailableCommands(
                native.availableCommands.buildUpon().add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM).build(),
            )
            if (recoveringCurrentItem && remoteRecoveryInProgress) {
                recovery.setPlaybackState(Player.STATE_BUFFERING).setPlayerError(null)
            } else if (faultEnded) {
                // MediaSession Play prepares IDLE instead of seeking to the default position.
                recovery.setPlaybackState(Player.STATE_IDLE)
            }
            recovery.build()
        } else {
            native
        }
        val document = currentDocument?.takeIf { it.occurrenceId == item.mediaId }
        val line = currentLine?.takeIf { it.occurrenceId == item.mediaId && getPlayer().isPlaying }
        if (document == null && line == null) return state
        var presented = state.currentMetadata
        if (document != null) presented = colorOsDocumentMetadata(presented, document.lyricInfo)
        if (line != null) presented = colorOsLyricMetadata(presented, line.text)
        return state.buildUpon()
            .setPlaylist(state.timeline, state.currentTracks, presented)
            .build()
    }
}

/** Add only a presentation extra, preserving unrelated metadata and extras. */
internal fun colorOsDocumentMetadata(original: MediaMetadata, lyricInfo: String): MediaMetadata {
    val extras = Bundle(original.extras ?: Bundle()).apply { putString("lyricInfo", lyricInfo) }
    return original.buildUpon().setExtras(extras).build()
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
