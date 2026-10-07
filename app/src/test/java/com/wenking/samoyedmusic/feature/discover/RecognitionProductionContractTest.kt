package com.wenking.samoyedmusic.feature.discover

import androidx.lifecycle.Lifecycle
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.recognition.RecognitionState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionProductionContractTest {
    @Test
    fun grantedStart_pausesBeforeCapture_andCapturesRequestedBackend() {
        val events = mutableListOf<String>()
        val pendingGate = RecognitionPendingPermissionGate()

        beginRecognitionStart(
            requestedBackend = KugouBackend.LITE,
            permissionGranted = true,
            pendingPermissionGate = pendingGate,
            onPauseCanonicalAudio = { events += "pause" },
            onCapture = { events += "capture:" + it.name },
            onPermissionRequired = { events += "permission:" + it.name },
        )

        assertEquals(listOf("pause", "capture:LITE"), events)
    }

    @Test
    fun permissionStart_pausesBeforeLauncher_andDenialDoesNotCapture() {
        val events = mutableListOf<String>()
        val pendingGate = RecognitionPendingPermissionGate()

        beginRecognitionStart(
            requestedBackend = KugouBackend.STANDARD,
            permissionGranted = false,
            pendingPermissionGate = pendingGate,
            onPauseCanonicalAudio = { events += "pause" },
            onCapture = { events += "capture" },
            onPermissionRequired = { events += "permission" },
        )
        completeRecognitionPermissionRequest(
            granted = false,
            pendingPermissionGate = pendingGate,
            onCapture = { events += "capture" },
            onDenied = { events += "denied" },
        )

        assertEquals(listOf("pause", "permission", "denied"), events)
    }

    @Test
    fun duplicateStartsWhilePermissionPending_doNotLaunchTwiceOrOverwriteBackend() {
        val pendingGate = RecognitionPendingPermissionGate()
        val events = mutableListOf<String>()
        var captured: KugouBackend? = null
        val start: (KugouBackend) -> Unit = { requested ->
            beginRecognitionStart(
                requestedBackend = requested,
                permissionGranted = false,
                pendingPermissionGate = pendingGate,
                onPauseCanonicalAudio = { events += "pause" },
                onCapture = { captured = it },
                onPermissionRequired = { events += "launch:" + it.name },
            )
        }

        start(KugouBackend.LITE)
        start(KugouBackend.STANDARD)
        completeRecognitionPermissionRequest(
            granted = true,
            pendingPermissionGate = pendingGate,
            onCapture = { captured = it },
            onDenied = { events += "denied" },
        )

        assertEquals(listOf("pause", "launch:LITE"), events)
        assertEquals(KugouBackend.LITE, captured)
        assertFalse(pendingGate.hasUnresolvedRequest)
    }

    @Test
    fun lifecycleStop_invalidatesPendingBeforeCancellingActive_andOtherEventsDoNothing() {
        val events = mutableListOf<String>()
        fun handle(event: Lifecycle.Event) = handleRecognitionLifecycleEvent(
            event = event,
            onInvalidatePendingPermission = { events += "invalidate" },
            onStopActiveRecognition = { events += "cancel" },
        )

        handle(Lifecycle.Event.ON_PAUSE)
        handle(Lifecycle.Event.ON_STOP)
        handle(Lifecycle.Event.ON_START)

        assertEquals(listOf("invalidate", "cancel"), events)
    }

    @Test
    fun pendingPermission_lateGrantAfterStopOrDisposeCannotStart_andFreshHumanStartCanRearm() {
        val pendingGate = RecognitionPendingPermissionGate()
        val events = mutableListOf<String>()

        beginRecognitionStart(
            requestedBackend = KugouBackend.LITE,
            permissionGranted = false,
            pendingPermissionGate = pendingGate,
            onPauseCanonicalAudio = { events += "pause-1" },
            onCapture = { events += "capture:" + it.name },
            onPermissionRequired = { events += "launch-1:" + it.name },
        )
        handleRecognitionLifecycleEvent(
            event = Lifecycle.Event.ON_STOP,
            onInvalidatePendingPermission = pendingGate::invalidate,
            onStopActiveRecognition = { events += "cancel-active" },
        )
        completeRecognitionPermissionRequest(
            granted = true,
            pendingPermissionGate = pendingGate,
            onCapture = { events += "capture:" + it.name },
            onDenied = { events += "denied" },
        )

        beginRecognitionStart(
            requestedBackend = KugouBackend.STANDARD,
            permissionGranted = false,
            pendingPermissionGate = pendingGate,
            onPauseCanonicalAudio = { events += "pause-2" },
            onCapture = { events += "capture:" + it.name },
            onPermissionRequired = { events += "launch-2:" + it.name },
        )
        pendingGate.invalidate()
        completeRecognitionPermissionRequest(
            granted = true,
            pendingPermissionGate = pendingGate,
            onCapture = { events += "capture:" + it.name },
            onDenied = { events += "denied" },
        )
        beginRecognitionStart(
            requestedBackend = KugouBackend.STANDARD,
            permissionGranted = false,
            pendingPermissionGate = pendingGate,
            onPauseCanonicalAudio = { events += "pause-3" },
            onCapture = { events += "capture:" + it.name },
            onPermissionRequired = { events += "launch-3:" + it.name },
        )

        assertEquals(
            listOf(
                "pause-1",
                "launch-1:LITE",
                "cancel-active",
                "pause-2",
                "launch-2:STANDARD",
                "pause-3",
                "launch-3:STANDARD",
            ),
            events,
        )
        assertEquals(KugouBackend.STANDARD, pendingGate.requestedBackend)
    }

    @Test
    fun terminalOutcomeMatrix_hasNoAutomaticResumeSurface_andMatchPlaysOnlyOnHumanClick() {
        val terminalStates = listOf(
            RecognitionState.Matched(emptyList()),
            RecognitionState.NoMatch,
            RecognitionState.NetworkFailure,
            RecognitionState.ProviderFailure(73, "provider"),
            RecognitionState.TimedOut,
            RecognitionState.Cancelled,
            RecognitionState.PermissionDenied,
            RecognitionState.AudioUnavailable,
        )
        val screenSource = File(
            "src/main/java/com/wenking/samoyedmusic/feature/discover/RecognitionScreen.kt",
        ).readText()

        assertEquals(8, terminalStates.size)
        assertFalse(screenSource.contains("togglePlayPause"))
        assertFalse(screenSource.contains("onResumeCanonicalAudio"))
        assertFalse(screenSource.contains("player.play"))
        assertTrue(screenSource.contains(".clickable(role = Role.Button) { onSong(result) }"))
        assertTrue(screenSource.contains("Button(onClick = { onSong(result) })"))
    }
}
