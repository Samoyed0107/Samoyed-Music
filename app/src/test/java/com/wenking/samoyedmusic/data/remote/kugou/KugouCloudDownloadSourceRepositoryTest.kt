package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectLease
import com.wenking.samoyedmusic.feature.download.DownloadSessionSideEffectResult
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import com.wenking.samoyedmusic.feature.download.ProviderNativeCloudDownloadIdentity
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRepository
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouCloudDownloadSourceRepositoryTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "cloud-download-user")

    @Test
    fun standardAndLiteResolveExactCloudMembershipThroughMatchingCurrentSession() = runBlocking {
        for (backend in KugouBackend.entries) {
            val namespace = namespaceFor(backend)
            val context = context(namespace, generation = 7)
            var playbackCalls = 0
            val repository = repository(
                currentContext = { requested -> if (requested == backend) context else null },
                playback = CloudPlaybackSourceRepository { receivedContext, source ->
                    playbackCalls++
                    assertEquals(context, receivedContext)
                    assertEquals("kv-17", source.membershipId.providerKvId)
                    CloudPlaybackSourceResult.Success(
                        RemotePlayableSource("https://media.test/provider-original.m4a", null),
                    )
                },
            )

            val result = repository.resolve(request(backend, generation = 7, fileName = "provider-original.m4a"))
                as DownloadSourceResult.Success

            assertEquals(1, playbackCalls)
            assertEquals(AudioQuality.Unknown, result.descriptor.requestedQuality)
            assertEquals(AudioQuality.Unknown, result.descriptor.resolvedQuality)
            assertEquals(DownloadContainerFamily.ProviderOriginal, result.descriptor.containerFamily)
            assertEquals("m4a", result.descriptor.extension)
            assertEquals(4096L, result.descriptor.expectedFileSize)
            assertEquals(listOf("https://media.test/provider-original.m4a"), result.descriptor.sourceCandidates)
            assertFalse(result.descriptor.providerHashIsVerifiedChecksum)
            assertTrue(result.descriptor.transferSessionCurrent?.invoke() == true)
        }
    }

    @Test
    fun sessionGenerationRolloverRejectsBeforePlaybackSourceResolution() = runBlocking {
        val current = context(KugouSessionNamespace.LITE, generation = 8)
        var playbackCalls = 0
        val repository = repository(
            currentContext = { current },
            playback = CloudPlaybackSourceRepository { _, _ ->
                playbackCalls++
                error("Stale Cloud authority must not reach playback source resolution")
            },
        )

        val result = repository.resolve(request(KugouBackend.LITE, generation = 7))
            as DownloadSourceResult.Failure

        assertEquals(0, playbackCalls)
        assertEquals(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
            result.failure,
        )
    }

    @Test
    fun standardAndLiteResolvePublicStandardPortHttpCloudCandidatesThroughBackendPlaybackParser() = runBlocking {
        for (backend in KugouBackend.entries) {
            for (httpUrl in listOf(
                "http://fsandroid.kugou.com/legacy.mp3",
                "http://cos.cdn.example/legacy.mp3",
            )) {
                val dispatched = mutableListOf<AuthenticatedRequest>()
                val result = resolveWithBackendPlayback(
                    backend = backend,
                    responseBody = """{"status":1,"error_code":0,"data":{"url":"$httpUrl"}}""",
                    onRequest = dispatched::add,
                ) as DownloadSourceResult.Success

                assertEquals(1, dispatched.size)
                assertEquals(backend, dispatched.single().backend)
                assertEquals("1", dispatched.single().query["ssl"])
                assertEquals(listOf(httpUrl), result.descriptor.sourceCandidates)
                assertEquals(DownloadContainerFamily.Mp3, result.descriptor.containerFamily)
                assertEquals("mp3", result.descriptor.extension)
                assertTrue(result.descriptor.providerFallback)
            }
        }
    }

    @Test
    fun standardAndLiteRejectUnsafeHttpUrisAsInvalidResponse() = runBlocking {
        for (backend in KugouBackend.entries) {
            for (badUrl in listOf(
                "http://127.0.0.1/legacy.mp3",
                "http://localhost/legacy.mp3",
                "http://cdn.example:8080/legacy.mp3",
                "http://user:pass@cdn.example/legacy.mp3",
            )) {
                val result = resolveWithBackendPlayback(
                    backend = backend,
                    responseBody = """{"status":1,"error_code":0,"data":{"url":"$badUrl"}}""",
                ) as DownloadSourceResult.Failure

                assertEquals("Expected InvalidResponse for $badUrl on $backend", DownloadSourceFailure.InvalidResponse, result.failure)
            }
        }
    }

    private suspend fun resolveWithBackendPlayback(
        backend: KugouBackend,
        responseBody: String,
        onRequest: (AuthenticatedRequest) -> Unit = {},
    ): DownloadSourceResult {
        val context = context(
            namespace = namespaceFor(backend),
            generation = 9,
            executor = AuthenticatedRequestExecutor { request ->
                onRequest(request)
                AuthenticatedResponse(200, responseBody)
            },
        )
        val currentContext: (KugouBackend) -> AuthenticatedRequestContext? = { requested ->
            if (requested == backend) context else null
        }
        val playbackSources = BackendCloudPlaybackSourceRepository(
            standard = KugouCloudPlaybackSourceRepository(
                expectedNamespace = KugouSessionNamespace.STANDARD,
                requestFactory = ::cloudPlaybackRequest,
                isCurrent = { currentContext(KugouBackend.STANDARD) == it },
            ),
            lite = KugouCloudPlaybackSourceRepository(
                expectedNamespace = KugouSessionNamespace.LITE,
                requestFactory = ::liteCloudPlaybackRequest,
                isCurrent = { currentContext(KugouBackend.LITE) == it },
            ),
        )
        return repository(currentContext = currentContext, playback = playbackSources)
            .resolve(request(backend, generation = 9, fileName = "legacy.mp3"))
    }

    private fun repository(
        currentContext: (KugouBackend) -> AuthenticatedRequestContext?,
        playback: CloudPlaybackSourceRepository,
    ) = KugouCloudDownloadSourceRepository(
        currentContext = currentContext,
        isCurrent = { _, expected -> currentContext(backendFor(expected.sessionNamespace)) == expected },
        leaseFor = { backend, expected ->
            object : DownloadSessionSideEffectLease {
                override fun isCurrent(): Boolean =
                    currentContext(backend) == expected

                override fun <T> runIfCurrent(action: () -> T): DownloadSessionSideEffectResult<T> =
                    if (isCurrent()) {
                        DownloadSessionSideEffectResult.Current(action())
                    } else {
                        DownloadSessionSideEffectResult.Stale
                    }
            }
        },
        playbackSources = playback,
    )

    private fun request(
        backend: KugouBackend,
        generation: Long,
        fileName: String = "provider-original.mp3",
    ): DownloadRequestIdentity {
        val namespace = namespaceFor(backend)
        val native = ProviderNativeCloudDownloadIdentity(
            backend = backend,
            accountIdentity = account,
            sessionGeneration = SessionGeneration(generation, namespace),
            providerKvId = "kv-17",
            providerHash = HASH,
            fileName = fileName,
            expectedFileSize = 4096,
            audioId = "701",
            albumAudioId = null,
            durationMs = 180_000,
            bitrate = 256_000,
        )
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = AudioQuality.Unknown,
            providerContentKey = HASH,
            nativeCloud = native,
            backendProvenance = native.provenance,
        )
    }

    private fun context(
        namespace: KugouSessionNamespace,
        generation: Long,
        executor: AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
    ) = AuthenticatedRequestContext(
        accountIdentity = account,
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = executor,
        sessionNamespace = namespace,
    )

    private fun namespaceFor(backend: KugouBackend): KugouSessionNamespace = when (backend) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
    }

    private fun backendFor(namespace: KugouSessionNamespace): KugouBackend =
        if (namespace == KugouSessionNamespace.LITE) KugouBackend.LITE else KugouBackend.STANDARD

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
