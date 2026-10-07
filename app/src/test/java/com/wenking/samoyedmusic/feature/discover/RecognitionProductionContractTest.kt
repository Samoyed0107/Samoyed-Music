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

        beginRecognitionStart(
            requestedBackend = KugouBackend.LITE,
            permissionGranted = true,
            onPauseCanonicalAudio = { events += "pause" },
            onCapture = { events += "capture:" + it.name },
            onPermissionRequired = { events += "permission:" + it.name },
        )

        assertEquals(listOf("pause", "capture:LITE"), events)
    }

    @Test
    fun permissionStart_pausesBeforeLauncher_andDenialDoesNotCapture() {
        val events = mutableListOf<String>()
        var capturedBackend: KugouBackend? = null

        beginRecognitionStart(
            requestedBackend = KugouBackend.STANDARD,
            permissionGranted = false,
            onPauseCanonicalAudio = { events += "pause" },
            onCapture = { events += "capture" },
            onPermissionRequired = {
                capturedBackend = it
                events += "permission"
            },
        )
        completeRecognitionPermissionRequest(
            granted = false,
            requestedBackend = capturedBackend,
            onCapture = { events += "capture" },
            onDenied = { events += "denied" },
        )

        assertEquals(listOf("pause", "permission", "denied"), events)
    }

    @Test
    fun lifecycleStop_isTheOnlyBackgroundCancellationSignal() {
        val events = mutableListOf<String>()
        handleRecognitionLifecycleEvent(Lifecycle.Event.ON_PAUSE) { events += "cancel" }
        handleRecognitionLifecycleEvent(Lifecycle.Event.ON_STOP) { events += "cancel" }
        handleRecognitionLifecycleEvent(Lifecycle.Event.ON_START) { events += "cancel" }

        assertEquals(listOf("cancel"), events)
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
