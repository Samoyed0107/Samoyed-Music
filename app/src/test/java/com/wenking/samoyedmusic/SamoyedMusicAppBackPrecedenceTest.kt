package com.wenking.samoyedmusic

import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.download.ManagedLocalPlaybackPreparation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SamoyedMusicAppBackPrecedenceTest {
    @Test
    fun queueOverlayPriorityBeatsDestinationHandlerEvenWhenDestinationRegistersLater() {
        val dispatcher = NavigationEventDispatcher()
        val input = DirectNavigationEventInput()
        dispatcher.addInput(input)
        var dismissCount = 0
        var destinationBackCount = 0

        val queueHandler = QueueModalBackHandler { dismissCount++ }
        queueHandler.update(enabled = true, onDismissQueue = { dismissCount++ })
        dispatcher.addHandler(queueHandler, NavigationEventDispatcher.PRIORITY_OVERLAY)

        val destinationHandler = destinationHandler { destinationBackCount++ }
        dispatcher.addHandler(destinationHandler, NavigationEventDispatcher.PRIORITY_DEFAULT)

        input.backCompleted()

        assertEquals(1, dismissCount)
        assertEquals(0, destinationBackCount)

        queueHandler.update(enabled = false, onDismissQueue = { dismissCount++ })
        input.backCompleted()

        assertEquals(1, dismissCount)
        assertEquals(1, destinationBackCount)
    }

    @Test
    fun repeatedQueueOpenCloseCyclesHaveOneEffectPerBackAndRestoreUnderlyingBack() {
        val dispatcher = NavigationEventDispatcher()
        val input = DirectNavigationEventInput()
        dispatcher.addInput(input)
        var dismissCount = 0
        var destinationBackCount = 0

        val queueHandler = QueueModalBackHandler { dismissCount++ }
        dispatcher.addHandler(queueHandler, NavigationEventDispatcher.PRIORITY_OVERLAY)
        dispatcher.addHandler(
            destinationHandler { destinationBackCount++ },
            NavigationEventDispatcher.PRIORITY_DEFAULT,
        )

        repeat(4) { cycle ->
            queueHandler.update(enabled = true, onDismissQueue = { dismissCount++ })
            input.backCompleted()
            assertEquals(cycle + 1, dismissCount)
            assertEquals(cycle, destinationBackCount)

            queueHandler.update(enabled = false, onDismissQueue = { dismissCount++ })
            input.backCompleted()
            assertEquals(cycle + 1, dismissCount)
            assertEquals(cycle + 1, destinationBackCount)
        }
    }

    @Test
    fun missingManagedLocalPlaybackDoesNotStartAndEmitsConciseFeedback() = runBlocking {
        val entries = listOf(
            PlaybackQueueEntry(
                song = FakeMusicData.songs.first(),
                source = PlaybackQueueSource.ManagedDownload,
            ),
        )
        var prepareCalls = 0
        var playCalls = 0
        var feedback: String? = null

        dispatchLocalPlaybackWithManagedTruth(
            entries = entries,
            startIndex = 0,
            prepare = { _, _ ->
                prepareCalls += 1
                ManagedLocalPlaybackPreparation.MissingSelectedAsset
            },
            onPlay = { _, _ -> playCalls += 1 },
            onMissing = { feedback = it },
        )

        assertEquals(1, prepareCalls)
        assertEquals(0, playCalls)
        assertEquals(MISSING_MANAGED_LOCAL_PLAYBACK_MESSAGE, feedback)
    }

    private fun destinationHandler(onBack: () -> Unit) =
        object : NavigationEventHandler<NavigationEventInfo.None>(
            initialInfo = NavigationEventInfo.None,
            isBackEnabled = true,
        ) {
            override fun onBackCompleted() {
                onBack()
            }
        }
}
