package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsDownloadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsSearchRequestFactory
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import com.wenking.samoyedmusic.feature.listeningrank.providerListeningRankQueue
import com.wenking.samoyedmusic.feature.player.remote.KugouRemoteLyricsRepository
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.util.Base64
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

/** Independent R4 offline proofs; no Provider/account executor or network is invoked. */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsR4IndependentStaticProofTest {
    @Test
    fun unknownLegacyProvenanceKeepsBindingUntouchedAndQueriesAnonymousStandard() = runTest {
        val original = parsedLiteEntry()
        val unknown = original.copy(remoteBinding = requireNotNull(original.remoteBinding).copy(
            provenance = KugouBackendProvenance.UnknownLegacy,
        ))
        val evidence = requireNotNull(unknown.lyricsLookupEvidence())
        assertEquals(KugouBackend.STANDARD, evidence.backend)
        assertEquals("222", evidence.providerAlbumAudioId)
        assertEquals(HASH_A, evidence.hash)
        assertNull(evidence.canonicalSongRef)
        assertEquals(KugouBackendProvenance.UnknownLegacy, unknown.remoteBinding?.provenance)

        val requests = mutableListOf<Request>()
        val owner = PlayerLyrics(repository(requests), this)
        owner.acceptCurrentPlayback(unknown)
        runCurrent()

        assertTrue(owner.state is PlayerLyricsLoadState.Content)
        assertEquals(LyricsContent.PlainText(listOf("qualified lyrics")), owner.content)
        assertEquals(KugouBackendProvenance.UnknownLegacy, unknown.remoteBinding?.provenance)
        assertEquals(listOf("/v1/search", "/download"), requests.map { it.url.encodedPath })
        requests.forEach {
            assertEquals("1005", it.url.queryParameter("appid"))
            assertEquals("0", it.url.queryParameter("userid"))
            assertFalse("token" in it.url.queryParameterNames)
            assertNull(it.header("token"))
        }
    }

    @Test
    fun liteListeningRankParserToSharedLyricsMaterializesWithAnonymousLiteProfile() = runTest {
        val entry = parsedLiteEntry()
        assertNull(entry.song)
        assertEquals(PlaybackQueueSource.ProviderNativeRemote, entry.source)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding?.provenance)
        val evidence = requireNotNull(entry.lyricsLookupEvidence())
        assertEquals("222", evidence.providerAlbumAudioId)
        assertEquals(HASH_A, evidence.hash)
        assertNull(evidence.canonicalSongRef)
        val requests = mutableListOf<Request>()
        val owner = PlayerLyrics(repository(requests), this)
        owner.acceptCurrentPlayback(entry)
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("qualified lyrics")), owner.content)
        assertEquals(listOf("/v1/search", "/download"), requests.map { it.url.encodedPath })
        assertEquals("222", requests.first().url.queryParameter("album_audio_id"))
        assertEquals(HASH_A, requests.first().url.queryParameter("hash"))
        requests.forEach {
            assertEquals("3116", it.url.queryParameter("appid"))
            assertEquals("11520", it.url.queryParameter("clientver"))
            assertEquals("0", it.url.queryParameter("userid"))
            assertFalse("token" in it.url.queryParameterNames)
            assertNull(it.header("token"))
        }
    }

    @Test
    fun sameOccurrenceBackendChangeRejectsNonCancellableOldReply() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val owner = PlayerLyrics(PlayerLyricsRepository { suspendCoroutine { pending += it } }, this)
        val lite = parsedLiteEntry()
        owner.acceptCurrentPlayback(lite)
        runCurrent()
        val standard = lite.copy(remoteBinding = requireNotNull(lite.remoteBinding).copy(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
        ))
        owner.acceptCurrentPlayback(standard)
        runCurrent()
        assertEquals(2, pending.size)
        pending[0].resume(success("stale Lite"))
        runCurrent()
        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        pending[1].resume(success("current Standard"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current Standard")), owner.content)
    }

    @Test
    fun sameOccurrenceProviderHashChangeRejectsNonCancellableOldReply() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val owner = PlayerLyrics(PlayerLyricsRepository { suspendCoroutine { pending += it } }, this)
        val original = parsedLiteEntry()
        owner.acceptCurrentPlayback(original)
        runCurrent()
        val revised = original.copy(sourceContext =
            (original.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution).copy(providerHash = HASH_B))
        owner.acceptCurrentPlayback(revised)
        runCurrent()
        assertEquals(2, pending.size)
        pending[0].resume(success("stale hash"))
        runCurrent()
        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        pending[1].resume(success("current hash"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current hash")), owner.content)
    }

    @Test
    fun hashOnlySearchTrustsProviderIdentityConstraintRatherThanResponseHashEcho() = runTest {
        // Characterization of the current wire trust boundary, not an assertion that echo mismatch
        // is an accepted Provider guarantee. Candidate DTO does not retain hash/AAI echo fields.
        val requests = mutableListOf<Request>()
        val evidence = LyricsLookupEvidence(null, null, HASH_A, null, null, KugouBackend.LITE)
        val result = repository(requests, candidateExtra = ",\"hash\":\"$HASH_B\",\"album_audio_id\":999")
            .load(evidence)
        assertEquals(success("qualified lyrics"), result)
        assertEquals(HASH_A, requests.first().url.queryParameter("hash"))
        assertEquals("0", requests.first().url.queryParameter("album_audio_id"))
        assertEquals("", requests.first().url.queryParameter("keyword"))
        assertEquals(2, requests.size)
    }

    private fun parsedLiteEntry(): PlaybackQueueEntry {
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("rank-mid", "rank-uuid", "rank-dfid", "lite"),
            executor = AuthenticatedRequestExecutor { error("Parser proof must not execute account requests") },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val body = """{"status":1,"error_code":0,"data":{"list_type":0,"listen_total":1,"data_date":20261027,"lists":[{"album_audio_id":222,"hash_128":"$HASH_A","name":"Track","singername":"Artist"}]}}"""
        val snapshot = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek)
            as RemoteDataResult.Success).value
        return providerListeningRankQueue(snapshot.entries).single()
    }

    private fun repository(requests: MutableList<Request>, candidateExtra: String = ""): KugouRemoteLyricsRepository {
        val anonymous = KugouAnonymousContext(mid = "anonymous-proof")
        val content = Base64.getEncoder().encodeToString("qualified lyrics".toByteArray())
        return KugouRemoteLyricsRepository(
            KugouLyricsSearchRequestFactory(anonymous) { 1_789_000_000L },
            KugouLyricsDownloadRequestFactory(anonymous) { 1_789_000_000L },
            executeRequest = { request ->
                requests += request
                RemoteDataResult.Success(KugouHttpResponse(200, when (request.url.encodedPath) {
                    "/v1/search" -> """{"status":200,"errcode":200,"candidates":[{"id":"qualified","accesskey":"candidate-key"$candidateExtra}]}"""
                    "/download" -> """{"status":200,"error_code":0,"fmt":"lrc","content":"$content"}"""
                    else -> error("Unexpected URL")
                }))
            },
        )
    }

    private fun success(text: String): RemoteDataResult<LyricsContent> =
        RemoteDataResult.Success(LyricsContent.PlainText(listOf(text)))

    companion object {
        private const val HASH_A = "0123456789abcdef0123456789abcdef"
        private const val HASH_B = "abcdef0123456789abcdef0123456789"
    }
}
