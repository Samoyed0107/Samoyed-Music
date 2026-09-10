package com.wenking.samoyedmusic.playback

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackMediaSessionCallbackTest {
    @Test
    fun `Play false to true notifies retry exactly once`() {
        val harness = CallbackHarness(initialPlayWhenReady = false)

        harness.play()

        assertEquals(1, harness.playRequests)
    }

    @Test
    fun `Play true to true notifies retry exactly once`() {
        val harness = CallbackHarness(initialPlayWhenReady = true)

        harness.play()

        assertEquals(1, harness.playRequests)
    }

    @Test
    fun `Pause true to false does not notify retry`() {
        val harness = CallbackHarness(initialPlayWhenReady = true)

        harness.pause()

        assertEquals(0, harness.playRequests)
    }

    @Test
    fun `redundant Pause false to false does not notify retry`() {
        val harness = CallbackHarness(initialPlayWhenReady = false)

        harness.pause()

        assertEquals(0, harness.playRequests)
    }

    @Test
    fun `unrelated command with final playWhenReady true does not notify retry`() {
        val harness = CallbackHarness()

        harness.finishInteraction(unrelatedCommands, finalPlayWhenReady = true)

        assertEquals(0, harness.playRequests)
    }

    @Test
    fun `batched interaction uses final playWhenReady and not intermediate command order`() {
        val harness = CallbackHarness()
        val batchedCommands = setOf(
            Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_BACK,
        )

        harness.finishInteraction(batchedCommands, finalPlayWhenReady = true)

        assertEquals(1, harness.playRequests)
    }

    private class CallbackHarness(initialPlayWhenReady: Boolean = false) {
        var playRequests: Int = 0
            private set
        private var playWhenReady: Boolean = initialPlayWhenReady

        private val callback = PlaybackMediaSessionCallback(
            ownPackageName = "com.wenking.samoyedmusic.test",
            ownUid = 1,
            dispatcher = PlaybackDomainCommandDispatcher(ServicePlaybackCoordinator(TestPlaybackEngine())),
            snapshotProvider = { PlaybackEngineSnapshot() },
            playRequestHandler = { playRequests += 1 },
        )

        fun finishInteraction(commands: Set<Int>, finalPlayWhenReady: Boolean) {
            callback.onPlayerInteractionFinished(commands, finalPlayWhenReady)
        }

        fun play() {
            playWhenReady = true
            finishInteraction(playPauseCommands, playWhenReady)
        }

        fun pause() {
            playWhenReady = false
            finishInteraction(playPauseCommands, playWhenReady)
        }
    }

    private companion object {
        val playPauseCommands: Set<Int> = setOf(Player.COMMAND_PLAY_PAUSE)
        val unrelatedCommands: Set<Int> = setOf(Player.COMMAND_SEEK_FORWARD)
    }
}

internal class TestPlaybackEngine : PlaybackEngine {
    private val items = mutableListOf<MediaItemDescriptor>()
    private var currentIndex = -1
    private var playing = false
    private var observer: (() -> Unit)? = null
    var playlistMutationCount = 0
        private set
    var timelinePolicyApplicationCount = 0
        private set

    override val currentMediaItemIndex: Int get() = currentIndex
    override val currentMediaId: String? get() = items.getOrNull(currentIndex)?.occurrenceId?.value
    override val isPlaying: Boolean get() = playing
    override val positionMs: Long = 0L
    override val durationMs: Long = 0L
    override val bufferedPositionMs: Long = 0L
    override val phase: PlaybackPhase get() = if (items.isEmpty()) PlaybackPhase.Idle else PlaybackPhase.Ready
    override val error: PlaybackError.EngineFailure? = null

    override fun setObserver(observer: (() -> Unit)?) {
        this.observer = observer
    }

    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit

    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        playlistMutationCount += 1
        this.items.clear()
        this.items.addAll(items)
        currentIndex = startIndex
        observer?.invoke()
    }

    override fun addItems(index: Int, items: List<MediaItemDescriptor>) {
        playlistMutationCount += 1
        this.items.addAll(index, items)
        if (index <= currentIndex) currentIndex += items.size
        observer?.invoke()
    }

    override fun removeItem(index: Int) {
        playlistMutationCount += 1
        items.removeAt(index)
        currentIndex = when {
            items.isEmpty() -> -1
            index < currentIndex -> currentIndex - 1
            currentIndex > items.lastIndex -> items.lastIndex
            else -> currentIndex
        }
        observer?.invoke()
    }

    override fun clearItems() {
        playlistMutationCount += 1
        items.clear()
        currentIndex = -1
        playing = false
        observer?.invoke()
    }

    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) {
        timelinePolicyApplicationCount += 1
    }

    override fun prepare(playWhenReady: Boolean) {
        playing = playWhenReady
        observer?.invoke()
    }

    override fun seekToItem(index: Int, playWhenReady: Boolean) {
        currentIndex = index
        playing = playWhenReady
        observer?.invoke()
    }
}
