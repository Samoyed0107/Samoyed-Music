package com.wenking.samoyedmusic

import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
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
