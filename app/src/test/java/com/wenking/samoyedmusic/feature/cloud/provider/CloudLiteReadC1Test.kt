package com.wenking.samoyedmusic.feature.cloud.provider

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.BackendCloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudReadRequestFactory
import java.util.ArrayDeque
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLiteReadC1Test {
    @Test
    fun liteRequestFactoryUsesCloudPurposeLiteBackendAndFrozenLogicalBody() {
        val request = KugouLiteCloudReadRequestFactory().page(2, 30)
        assertEquals(KugouBackend.LITE, request.backend)
        assertEquals("cloud-read", request.purpose.value)
        assertEquals("https://mcloudservice.kugou.com/v1/get_list", request.endpoint)
        assertEquals("POST", request.method)
        assertTrue(request.query.isEmpty())
        val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        assertEquals(setOf("page", "pagesize", "getkmr"), body.keySet())
        assertEquals(2, body["page"].asInt)
        assertEquals(30, body["pagesize"].asInt)
        assertEquals(1, body["getkmr"].asInt)
    }

    @Test
    fun liteRepositoryPaginatesAndRetainsRawAndCatalogCloudIdentity() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val responses = ArrayDeque(listOf(
            AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"raw-kv","name":"voice-note.m4a","ext":"m4a","hash":"RAW","hash_std":"STD","audio_id":"77","size":1234,"author_name":"Recorder","timelen":61000}"""))),
            AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"song-kv","name":"Song.mp3","album_audio_id":991,"audio_id":992,"hash":"CAT","songname":"Catalog Song","author_name":"Artist"}"""))),
        ))
        val context = context(KugouSessionNamespace.LITE, requests, responses)
        val result = KugouLiteCloudReadRepository(pageSize = 1, maxPages = 3).load(context)
        assertTrue(result is CloudReadResult.Success)
        val snapshot = (result as CloudReadResult.Success).snapshot
        assertEquals(2L, snapshot.providerTotal)
        assertEquals(listOf("raw-kv", "song-kv"), snapshot.orderedItems.map { it.membershipId.providerKvId })
        val raw = snapshot.orderedItems[0]
        assertNull(raw.canonicalSong)
        assertEquals("voice-note.m4a", raw.fileName)
        assertEquals("RAW", raw.providerHash)
        assertEquals("77", raw.audioId)
        assertEquals(1234L, raw.sizeBytes)
        val catalog = snapshot.orderedItems[1]
        assertEquals("991", catalog.albumAudioId)
        assertEquals("992", catalog.audioId)
        assertEquals("Catalog Song", catalog.canonicalSong?.title)
        assertEquals(listOf(1, 2), requests.map { JsonParser.parseString(requireNotNull(it.body)).asJsonObject["page"].asInt })
        assertTrue(requests.all { it.backend == KugouBackend.LITE })
    }

    @Test
    fun liteRepositoryRejectsStandardNamespaceAndDuplicateMembership() = runBlocking {
        val standard = context(KugouSessionNamespace.STANDARD, mutableListOf(), ArrayDeque(listOf(AuthenticatedResponse(200, envelope(0, emptyList())))))
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), KugouLiteCloudReadRepository().load(standard))
        val duplicateResponses = ArrayDeque(listOf(
            AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"same","name":"A"}"""))),
            AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"same","name":"B"}"""))),
        ))
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.InvalidResponse),
            KugouLiteCloudReadRepository(pageSize = 1, maxPages = 3).load(context(KugouSessionNamespace.LITE, mutableListOf(), duplicateResponses)),
        )
    }

    @Test
    fun liteRepositoryAcceptsMissingOptionalMetadataButRejectsMissingMembershipIdentity() = runBlocking {
        val sparse = KugouLiteCloudReadRepository().load(
            context(
                KugouSessionNamespace.LITE,
                mutableListOf(),
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            envelope(1, listOf("""{"kv_id":"raw-only","name":"untagged.wma"}""")),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(sparse is CloudReadResult.Success)
        val item = (sparse as CloudReadResult.Success).snapshot.orderedItems.single()
        assertNull(item.canonicalSong)
        assertEquals("untagged.wma", item.fileName)
        assertNull(item.providerHash)
        assertNull(item.albumAudioId)

        val missingMembership = KugouLiteCloudReadRepository().load(
            context(
                KugouSessionNamespace.LITE,
                mutableListOf(),
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(
                            200,
                            envelope(1, listOf("""{"name":"no-membership-id.mp3","hash":"H"}""")),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.InvalidResponse),
            missingMembership,
        )
    }

    @Test
    fun liteRepositoryRejectsListCountDriftAndMapsEmptyAndTransportFailure() = runBlocking {
        val drift = KugouLiteCloudReadRepository(pageSize = 1, maxPages = 3).load(
            context(
                KugouSessionNamespace.LITE,
                mutableListOf(),
                ArrayDeque(
                    listOf(
                        AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"a","name":"A"}"""))),
                        AuthenticatedResponse(200, envelope(3, listOf("""{"kv_id":"b","name":"B"}"""))),
                    ),
                ),
            ),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), drift)

        val empty = KugouLiteCloudReadRepository().load(
            context(
                KugouSessionNamespace.LITE,
                mutableListOf(),
                ArrayDeque(listOf(AuthenticatedResponse(200, envelope(0, emptyList())))),
            ),
        )
        assertTrue(empty is CloudReadResult.Success)
        assertEquals(0L, (empty as CloudReadResult.Success).snapshot.providerTotal)

        val unavailable = KugouLiteCloudReadRepository().load(
            context(
                KugouSessionNamespace.LITE,
                mutableListOf(),
                ArrayDeque(listOf(AuthenticatedResponse(503, "{}"))),
            ),
        )
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.ProviderFailure(503, "HTTP 503")),
            unavailable,
        )
    }

    @Test
    fun backendRouterUsesNamespaceAndRejectsGenerationNamespaceContradiction() = runBlocking {
        val calls = mutableListOf<String>()
        val standard = CloudReadRepository {
            calls += "standard"
            CloudReadResult.Success(CloudReadSnapshot(it.accountIdentity, it.sessionGeneration, 0, emptyList()))
        }
        val lite = CloudReadRepository {
            calls += "lite"
            CloudReadResult.Success(CloudReadSnapshot(it.accountIdentity, it.sessionGeneration, 0, emptyList()))
        }
        val router = BackendCloudReadRepository(standard, lite)
        router.load(context(KugouSessionNamespace.STANDARD, mutableListOf(), ArrayDeque()))
        router.load(context(KugouSessionNamespace.LITE, mutableListOf(), ArrayDeque()))
        assertEquals(listOf("standard", "lite"), calls)
        val contradicted = context(KugouSessionNamespace.LITE, mutableListOf(), ArrayDeque()).copy(
            sessionGeneration = SessionGeneration(9, KugouSessionNamespace.STANDARD),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), router.load(contradicted))
    }

    @Test
    fun sameUidBackendSwitchMakesLateStandardResultUnpublishable() = runBlocking {
        val standard = context(KugouSessionNamespace.STANDARD, mutableListOf(), ArrayDeque())
        val lite = context(KugouSessionNamespace.LITE, mutableListOf(), ArrayDeque())
        var current: AuthenticatedRequestContext? = standard
        val pending = mutableListOf<CompletableDeferred<CloudReadResult>>()
        val owner = CloudReadStateOwner(
            repository = CloudReadRepository { CompletableDeferred<CloudReadResult>().also(pending::add).await() },
            currentContext = { current },
            requestScope = this,
        )
        owner.refresh()
        yield()
        current = lite
        owner.refreshAuthBinding()
        owner.refresh()
        yield()
        pending[0].complete(CloudReadResult.Success(CloudReadSnapshot(standard.accountIdentity, standard.sessionGeneration, 0, emptyList())))
        yield()
        assertEquals(CloudReadState.Loading(lite.accountIdentity, lite.sessionGeneration), owner.state)
        pending[1].complete(CloudReadResult.Success(CloudReadSnapshot(lite.accountIdentity, lite.sessionGeneration, 0, emptyList())))
        yield()
        assertTrue(owner.state is CloudReadState.Empty)
    }

    private fun context(namespace: KugouSessionNamespace, requests: MutableList<AuthenticatedRequest>, responses: ArrayDeque<AuthenticatedResponse>) =
        AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(9, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("lite-mid", "lite-uuid", "lite-dfid", "android"),
            executor = AuthenticatedRequestExecutor { request ->
                requests += request
                responses.removeFirst()
            },
            sessionNamespace = namespace,
        )

    private fun envelope(total: Int, rows: List<String>): String =
        """{"status":1,"error_code":0,"data":{"list_count":$total,"list":[${rows.joinToString()}]}}"""
}
