package com.wenking.samoyedmusic.playback.oem

import android.os.Bundle
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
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
    private var currentDescriptionLine: Line? = null
    private var currentDocument: Document? = null
    private var titleProjectionEnabled: Boolean = false
    private var recoveringRemoteOccurrenceId: String? = null
    private var remoteRecoveryInProgress = false
    private var platformMetadataSyncListener: ((Boolean) -> Unit)? = null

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

    fun setPlatformMetadataSyncListener(listener: ((Boolean) -> Unit)?) {
        platformMetadataSyncListener = listener
    }

    fun setTitleProjectionEnabled(enabled: Boolean) {
        if (titleProjectionEnabled == enabled) return
        titleProjectionEnabled = enabled
        invalidateState()
        platformMetadataSyncListener?.invoke(false)
    }

    fun updateLyricDocument(occurrenceId: String?, lyricInfo: String?) {
        val next = if (occurrenceId.isNullOrBlank() || lyricInfo.isNullOrBlank()) null
            else Document(occurrenceId, lyricInfo)
        if (currentDocument == next) return
        currentDocument = next
        invalidateState()
        platformMetadataSyncListener?.invoke(false)
    }

    fun republishCurrentLyricDocument(occurrenceId: String?) {
        val current = currentDocument ?: return
        if (occurrenceId.isNullOrBlank() || current.occurrenceId != occurrenceId) return
        invalidateState()
        platformMetadataSyncListener?.invoke(true)
    }

    fun updateDescriptionLyricLine(occurrenceId: String?, text: String?) {
        val next = if (occurrenceId.isNullOrBlank() || text.isNullOrBlank()) null
            else Line(occurrenceId, text)
        if (currentDescriptionLine == next) return
        currentDescriptionLine = next
        invalidateState()
        platformMetadataSyncListener?.invoke(false)
    }

    fun updateLyricLine(occurrenceId: String?, text: String?) {
        val next = if (occurrenceId.isNullOrBlank() || text.isNullOrBlank()) null
            else Line(occurrenceId, text)
        if (currentLine == next) return
        currentLine = next
        if (titleProjectionEnabled) {
            invalidateState()
            platformMetadataSyncListener?.invoke(false)
        }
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
        val presented = applyPresentationMetadata(
            base = state.currentMetadata,
            mediaId = item.mediaId,
            isPlaying = getPlayer().isPlaying,
        )
        if (presented === state.currentMetadata) return state
        return state.buildUpon()
            .setPlaylist(state.timeline, state.currentTracks, presented)
            .build()
    }

    internal fun currentPresentedItemAndMetadata(): Pair<MediaItem, MediaMetadata>? {
        val wrapped = getPlayer()
        val item = wrapped.currentMediaItem ?: return null
        val presented = applyPresentationMetadata(
            base = wrapped.mediaMetadata,
            mediaId = item.mediaId,
            isPlaying = wrapped.isPlaying,
        )
        return item to presented
    }

    private fun applyPresentationMetadata(
        base: MediaMetadata,
        mediaId: String,
        isPlaying: Boolean,
    ): MediaMetadata {
        val document = currentDocument?.takeIf { !titleProjectionEnabled && it.occurrenceId == mediaId }
        val stripBaseLyricInfo = titleProjectionEnabled && base.extras?.containsKey("lyricInfo") == true
        val descriptionLine = currentDescriptionLine?.takeIf {
            it.occurrenceId == mediaId && isPlaying
        }
        val line = currentLine?.takeIf {
            titleProjectionEnabled && it.occurrenceId == mediaId && isPlaying
        }
        if (document == null && !stripBaseLyricInfo && descriptionLine == null && line == null) return base
        var presented = base
        if (document != null) {
            presented = colorOsDocumentMetadata(presented, document.lyricInfo)
        } else if (stripBaseLyricInfo) {
            presented = colorOsStripLyricDocumentMetadata(presented)
        }
        if (descriptionLine != null) presented = colorOsDescriptionMetadata(presented, descriptionLine.text)
        if (line != null) presented = colorOsLyricMetadata(presented, line.text)
        return presented
    }
}

/** Add only a presentation extra, preserving unrelated metadata and extras. */
internal fun colorOsDocumentMetadata(original: MediaMetadata, lyricInfo: String): MediaMetadata {
    val extras = Bundle(original.extras ?: Bundle()).apply { putString("lyricInfo", lyricInfo) }
    return original.buildUpon().setExtras(extras).build()
}

/** Remove only lyricInfo from extras when title projection is active, preserving unrelated extras. */
internal fun colorOsStripLyricDocumentMetadata(original: MediaMetadata): MediaMetadata {
    val originalExtras = original.extras ?: return original
    if (!originalExtras.containsKey("lyricInfo")) return original
    val extras = Bundle(originalExtras).apply { remove("lyricInfo") }
    return original.buildUpon().setExtras(if (extras.isEmpty) null else extras).build()
}

/** Non-invasive single-line lyric via standard DISPLAY_DESCRIPTION without mutating song identity. */
internal fun colorOsDescriptionMetadata(original: MediaMetadata, lyricLine: String): MediaMetadata =
    original.buildUpon().setDescription(lyricLine).build()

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
