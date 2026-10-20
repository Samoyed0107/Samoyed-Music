package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.feature.download.data.persistence.*
import com.wenking.samoyedmusic.feature.video.download.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class R45AudioVideoIdentityIsolationTest {
    @Test fun equalNativeIdsAndHashesRetainFourIndependentAudioVideoBackendRecordsAfterCodecRestore() {
        val audioFile = AudioState()
        val videoFile = VideoState()
        val audio = AtomicFileManagedDownloadRepository(audioFile)
        val video = AtomicFileVideoDownloadRepository(videoFile)
        val audioAttempts = mutableListOf<ManagedDownloadAttempt>()
        val videoAttempts = mutableListOf<VideoDownloadAttempt>()
        for (backend in KugouBackend.entries) {
            val hash = "a".repeat(32)
            val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
            val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "123")
            val request = DownloadRequestIdentity(songRef, AudioQuality.Standard, hash,
                backendProvenance = KugouBackendProvenance.Known(backend))
            val audioAttempt = ManagedDownloadAttempt(
                managedDownloadId = managedDownloadIdFor(request), requestIdentity = request,
                presentation = ManagedDownloadPresentationMetadata("Audio", "Artist", null, null, null),
                partialPath = File("r45-audio-${backend.name}.part").absolutePath,
                phase = ManagedDownloadAttemptPhase.Paused, updatedAtEpochMillis = 1L,
            )
            audio.putAttempt(audioAttempt)
            audioAttempts += audioAttempt
            val rendition = VideoRendition(videoRef, videoRef.provider, providerTier = "sd",
                providerHash = hash, containerFamily = "mp4", backend = backend,
                liteSearchMvHash = hash.takeIf { backend == KugouBackend.LITE })
            val identity = VideoDownloadIdentity.from(rendition, null)
            val videoAttempt = VideoDownloadAttempt(
                operationId = VideoDownloadOperationId.new(), managedVideoDownloadId = identity.managedVideoDownloadId,
                identity = identity, presentation = VideoDownloadPresentation("Video", null),
                partialPath = VideoDownloadStorageLayout(File("r45-host-no-backup"))
                    .partialFile(identity.managedVideoDownloadId).absolutePath,
                phase = VideoDownloadAttemptPhase.Paused, updatedAtEpochMillis = 1L,
            )
            video.putAttempt(videoAttempt)
            videoAttempts += videoAttempt
        }
        val restoredAudio = AtomicFileManagedDownloadRepository(audioFile)
        val restoredVideo = AtomicFileVideoDownloadRepository(videoFile)
        assertEquals(2, restoredAudio.loadState().activeAttemptsById.size)
        assertEquals(2, restoredVideo.loadState().activeAttemptsById.size)
        for (attempt in audioAttempts) assertEquals(attempt, restoredAudio.getAttempt(attempt.managedDownloadId))
        for (attempt in videoAttempts) assertEquals(attempt, restoredVideo.getAttempt(attempt.managedVideoDownloadId))
        val allIds = audioAttempts.map { it.managedDownloadId } + videoAttempts.map { it.managedVideoDownloadId }
        assertEquals(4, allIds.toSet().size)
        videoAttempts.forEach { assertNull(restoredAudio.getAttempt(it.managedVideoDownloadId)) }
        audioAttempts.forEach { assertNull(restoredVideo.getAttempt(it.managedDownloadId)) }
        assertTrue(audioAttempts.none { a -> videoAttempts.any { it.partialPath == a.partialPath } })
    }

    private class AudioState : ManagedDownloadStateFile {
        var payload: String? = null
        override fun read() = payload
        override fun write(payload: String) { this.payload = payload }
    }
    private class VideoState : VideoDownloadStateFile {
        var payload: String? = null
        override fun read() = payload
        override fun write(payload: String) { this.payload = payload }
    }
}
