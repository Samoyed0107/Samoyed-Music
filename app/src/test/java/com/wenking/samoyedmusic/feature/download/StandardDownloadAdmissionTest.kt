package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardDownloadAdmissionTest {
    @Test
    fun exactProviderFilesizeIsProjectedButFallbackDoesNotPretendRequestedQualityIsAuthorized() = runBlocking {
        val song = song()
        val hqRequest = requireNotNull(downloadRequestFor(song, AudioQuality.HighQuality))
        val exactRepository = DownloadSourceStandardAdmissionRepository(
            DownloadSourceRepository {
                DownloadSourceResult.Success(
                    descriptor(
                        request = hqRequest,
                        resolvedQuality = AudioQuality.HighQuality,
                        expectedFileSize = 123_456L,
                        fallback = false,
                    ),
                )
            },
        )

        val exact = exactRepository.verify(song, AudioQuality.HighQuality)
        assertEquals(
            StandardDownloadQualityAdmission.Authorized(AudioQuality.HighQuality, 123_456L),
            exact,
        )

        val fallbackRepository = DownloadSourceStandardAdmissionRepository(
            DownloadSourceRepository {
                DownloadSourceResult.Success(
                    descriptor(
                        request = hqRequest,
                        resolvedQuality = AudioQuality.Standard,
                        expectedFileSize = 55_555L,
                        fallback = true,
                    ),
                )
            },
        )
        val fallback = fallbackRepository.verify(song, AudioQuality.HighQuality)
        assertEquals(StandardDownloadQualityAdmission.Fallback(AudioQuality.Standard), fallback)
        assertFalse(fallback is StandardDownloadQualityAdmission.Authorized)
    }

    @Test
    fun missingProviderFilesizeStaysUnknownInsteadOfBeingEstimated() = runBlocking {
        val song = song()
        val request = requireNotNull(downloadRequestFor(song, AudioQuality.Standard))
        val repository = DownloadSourceStandardAdmissionRepository(
            DownloadSourceRepository {
                DownloadSourceResult.Success(
                    descriptor(
                        request = request,
                        resolvedQuality = AudioQuality.Standard,
                        expectedFileSize = null,
                        fallback = false,
                    ),
                )
            },
        )

        val result = repository.verify(song, AudioQuality.Standard)
            as StandardDownloadQualityAdmission.Authorized
        assertNull(result.exactFileSizeBytes)
    }

    @Test
    fun invalidSourceAndInvalidResponseRemainUnresolvedWithoutFilesize() = runBlocking {
        val song = song()
        listOf(
            DownloadSourceFailure.InvalidSource("rejected candidate"),
            DownloadSourceFailure.InvalidResponse,
        ).forEach { failure ->
            val repository = DownloadSourceStandardAdmissionRepository(
                DownloadSourceRepository { DownloadSourceResult.Failure(failure) },
            )

            val result = repository.verify(song, AudioQuality.Standard)

            assertEquals(StandardDownloadQualityAdmission.Unresolved, result)
            assertFalse(result is StandardDownloadQualityAdmission.SourceMissing)
            assertFalse(result is StandardDownloadQualityAdmission.Authorized)
        }
    }

    @Test
    fun affirmativeProviderMissingRemainsConfirmedMissing() = runBlocking {
        val repository = DownloadSourceStandardAdmissionRepository(
            DownloadSourceRepository {
                DownloadSourceResult.Failure(DownloadSourceFailure.SourceMissing)
            },
        )

        assertEquals(
            StandardDownloadQualityAdmission.SourceMissing,
            repository.verify(song(), AudioQuality.Standard),
        )
    }

    @Test
    fun authRequiredFailureRemainsRestrictedNotResourceAbsent() = runBlocking {
        val repository = DownloadSourceStandardAdmissionRepository(
            DownloadSourceRepository {
                DownloadSourceResult.Failure(
                    DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
                )
            },
        )

        val result = repository.verify(song(), AudioQuality.HighQuality)

        assertEquals(
            StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired),
            result,
        )
        assertFalse(result is StandardDownloadQualityAdmission.SourceMissing)
    }

    @Test
    fun pickerAuthorizationIsRecheckedAtSubmissionAndRevocationFailsClosed() = runBlocking {
        val song = song()
        var checks = 0
        val repository = StandardDownloadAdmissionRepository { _, quality ->
            checks += 1
            if (checks == 1) {
                StandardDownloadQualityAdmission.Authorized(quality, 100L)
            } else {
                StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unavailable("revoked"))
            }
        }
        val pickerAdmission = repository.verify(song, AudioQuality.HighQuality)
        assertTrue(pickerAdmission is StandardDownloadQualityAdmission.Authorized)

        var transferAdmissionCalled = false
        val result = admitVerifiedStandardDownloads(
            songs = listOf(song),
            quality = AudioQuality.HighQuality,
            admissionRepository = repository,
            admit = { _, _ ->
                transferAdmissionCalled = true
                ManagedDownloadBatchResult(1, 1, 0, 0, 0, 0)
            },
        )

        assertEquals(2, checks)
        assertFalse(transferAdmissionCalled)
        assertEquals(1, result.requestedCount)
        assertEquals(1, result.admissionFailedCount)
        assertEquals(0, result.newlyAdmittedCount)
    }

    private fun song(): Song {
        val ref = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "855700298",
        )
        return Song(
            id = ref.canonicalId(),
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = "Song",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = 240_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
    }

    private fun descriptor(
        request: DownloadRequestIdentity,
        resolvedQuality: AudioQuality,
        expectedFileSize: Long?,
        fallback: Boolean,
    ) = DownloadSourceDescriptor(
        requestIdentity = request,
        requestedQuality = request.requestedQuality,
        resolvedQuality = resolvedQuality,
        providerRenditionHash = if (resolvedQuality == AudioQuality.Standard) {
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        } else {
            "cccccccccccccccccccccccccccccccc"
        },
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = if (resolvedQuality == AudioQuality.Standard) 128_000 else 320_000,
        expectedFileSize = expectedFileSize,
        durationMs = 240_000L,
        sourceCandidates = listOf("https://example.invalid/audio.mp3"),
        providerFallback = fallback,
        providerHashIsVerifiedChecksum = false,
    )
}
