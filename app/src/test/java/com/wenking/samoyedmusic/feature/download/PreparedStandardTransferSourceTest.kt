package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreparedStandardTransferSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val request = DownloadRequestIdentity(RemoteCatalogRef.parseCanonicalId("remote_kugou_song_MTIz")!!,
        AudioQuality.HighQuality, "c".repeat(32))
    private val authority = VipPreparationAuthority("a".repeat(64), "b".repeat(64))
    private val source = DownloadSourceDescriptor(request, request.requestedQuality, request.requestedQuality,
        "d".repeat(32), DownloadContainerFamily.Mp3, "mp3", 320000, 1234, null,
        listOf("https://fixture.invalid/audio"), false, DownloadSourceAuthorityScope.CurrentAccountSession)
    private fun wrapper(
        resolve: suspend (DownloadRequestIdentity) -> DownloadSourceResult,
        current: () -> VipPreparationAuthority? = { authority },
        hash: String = source.providerRenditionHash,
        access: DownloadAccess = DownloadAccess.VipRequired,
    ) = PreparedStandardTransferSource(DownloadSourceRepository(resolve),
        DownloadQualityCapabilityRepository { DownloadCapabilityResult.Success(listOf(
            DownloadQualityCapability(request.requestedQuality, hash, access))) }, current)

    @Test fun freshExactSourceCanBeAuthorizedAtConfirmationWithoutAlbumMetadata() = runBlocking {
        val repository = wrapper({ DownloadSourceResult.Success(source) })
        assertTrue(repository.authorizeExisting(request, authority))
        assertTrue(repository.resolve(request) is DownloadSourceResult.Success)
    }

    @Test fun exactSourceCandidateCanBeAuthorizedAtTaskAdmissionWithoutPreparation() = runBlocking {
        val repository = wrapper(
            resolve = { DownloadSourceResult.Success(source) },
            access = DownloadAccess.ExactSourceCandidate,
        )
        assertTrue(repository.authorizeExisting(request, authority))
        assertTrue(repository.resolve(request) is DownloadSourceResult.Success)
    }

    @Test fun unavailableCandidateStillCannotEnterTaskAdmission() = runBlocking {
        val repository = wrapper(
            resolve = { error("Restricted capability must fail before source resolution") },
            access = DownloadAccess.Unavailable("denied"),
        )
        assertFalse(repository.authorizeExisting(request, authority))
    }

    @Test fun processRecreationDoesNotRestoreAccountTransferPermission() = runBlocking {
        val first = wrapper({ DownloadSourceResult.Success(source) })
        assertTrue(first.authorizeExisting(request, authority))
        val restarted = wrapper({ DownloadSourceResult.Success(source) })
        assertTrue(restarted.resolve(request) is DownloadSourceResult.Failure)
    }

    @Test fun changedHashFormatQualitySizeOrSessionCannotOpenTransferTransport() = runBlocking {
        val changed = listOf(
            source.copy(providerRenditionHash = "e".repeat(32)),
            source.copy(extension = "ogg", containerFamily = DownloadContainerFamily.Unknown),
            source.copy(resolvedQuality = AudioQuality.Standard, providerFallback = true),
            source.copy(expectedFileSize = 1235),
            source,
        )
        for ((index, next) in changed.withIndex()) {
            var current = authority
            val repository = wrapper({ DownloadSourceResult.Success(next) }, { current })
            assertTrue(repository.authorizeConfirmed(source, authority))
            if (index == changed.lastIndex) current = authority.copy(sessionFence = "f".repeat(64))
            var opens = 0
            val runtime = DownloadTransferRuntime(repository, DownloadTransferEngine(DownloadTransferTransport { _, _ ->
                opens++; error("changed prepared source must not transfer")
            }))
            val result = runtime.executeAttempt(request, temporary.newFile("partial-$index"))
            assertTrue("case $index: $result", result is DownloadTransferAttemptResult.SourceFailure)
            assertEquals(0, opens)
        }
    }

    @Test fun changedCapabilityHashCannotReplaceConfirmedHash() = runBlocking {
        val changed = source.copy(providerRenditionHash = "e".repeat(32))
        val repository = wrapper({ DownloadSourceResult.Success(changed) }, hash = changed.providerRenditionHash)
        assertTrue(repository.authorizeConfirmed(source, authority))
        assertTrue(repository.resolve(request) is DownloadSourceResult.Failure)
    }

    @Test fun sessionSwitchDuringSourceLookupCannotAuthorizeExisting() = runBlocking {
        var current = authority
        val repository = wrapper({ current = authority.copy(sessionFence = "e".repeat(64))
            DownloadSourceResult.Success(source) }, { current })
        assertFalse(repository.authorizeExisting(request, authority))
    }

    @Test fun publicExactSourceDoesNotNeedAccountOrPreparationPermit() = runBlocking {
        val repository = wrapper({ DownloadSourceResult.Success(source.copy(
            authorityScope = DownloadSourceAuthorityScope.PublicSource)) }, { null })
        assertTrue(repository.resolve(request) is DownloadSourceResult.Success)
    }
}
