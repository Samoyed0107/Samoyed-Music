package com.wenking.samoyedmusic.feature.account.purchased

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchasedDomainAndProviderReadTest {
    @Test
    fun logicalRequestsAreCredentialFreeAndBackendBound() {
        val factory = KugouPurchasedReadRequestFactory()
        val standard = factory.songs(page = 2, pageSize = 50, backend = KugouBackend.STANDARD)
        val lite = factory.albums(page = 3, pageSize = 15, backend = KugouBackend.LITE)
        assertEquals(PURCHASED_READ_PURPOSE, standard.purpose)
        assertEquals("/openapi/copyright/v1/audio/get_goods", standard.endpoint)
        assertEquals(KugouBackend.STANDARD, standard.backend)
        assertEquals("/openapi/v1/copyright/get_album_goods", lite.endpoint)
        assertEquals(KugouBackend.LITE, lite.backend)
        listOf(standard, lite).forEach { request ->
            assertTrue(request.query.isEmpty())
            assertFalse(request.body.orEmpty().contains("token", ignoreCase = true))
            assertFalse(request.body.orEmpty().contains("userid", ignoreCase = true))
        }
        assertEquals(2, JsonParser.parseString(standard.body).asJsonObject["page"].asInt)
        assertEquals(15, JsonParser.parseString(lite.body).asJsonObject["pagesize"].asInt)
    }

    @Test
    fun parserPreservesSingleIdentityAndRenditionHashes() {
        val page = KugouPurchasedResponseParser().parseSongsPage(
            response = AuthenticatedResponse(200, songPage(total = 1, hash = STD, albumAudioId = 64531904, albumId = 978031)),
            authority = authority(KugouBackend.STANDARD, "101", 7),
            expectedPage = 1,
            expectedPageSize = 50,
        ) as PurchasedReadResult.Success
        val evidence = page.value.items.single().evidence
        assertEquals(PurchasedPurchaseScope.Single, evidence.purchaseScope)
        assertEquals("64531904", evidence.trackIdentity.providerCatalogRef.nativeId)
        assertEquals(STD.lowercase(), evidence.trackIdentity.baseHash)
        assertEquals(HQ.lowercase(), evidence.trackIdentity.renditionHashes[AudioQuality.HighQuality])
        assertEquals(SQ.lowercase(), evidence.trackIdentity.renditionHashes[AudioQuality.SuperQuality])
        assertEquals(HI.lowercase(), evidence.trackIdentity.renditionHashes[AudioQuality.HiRes])
        assertEquals(978031L, evidence.trackIdentity.albumId)
    }

    @Test
    fun parserBindsStandardAndLitePurchasedRowsToExactAuthority() {
        listOf(KugouBackend.STANDARD, KugouBackend.LITE).forEachIndexed { index, backend ->
            val authority = authority(backend, "10" + (index + 1), index + 1L)
            val songPage = KugouPurchasedResponseParser().parseSongsPage(
                AuthenticatedResponse(200, songPage(1, STD, 22, 44)),
                authority,
                1,
                50,
            ) as PurchasedReadResult.Success
            val albumPage = KugouPurchasedResponseParser().parseAlbumsPage(
                AuthenticatedResponse(200, purchasedAlbumPage()),
                authority,
                1,
                15,
            ) as PurchasedReadResult.Success

            assertEquals(authority.accountIdentity, songPage.value.items.single().evidence.accountIdentity)
            assertEquals(authority.sessionGeneration, songPage.value.items.single().evidence.sessionGeneration)
            assertEquals(authority.sessionNamespace, songPage.value.items.single().evidence.backendNamespace)
            assertEquals(44L, albumPage.value.items.single().identity.albumId)
            assertEquals(authority, albumPage.value.items.single().authority())
        }
    }

    @Test
    fun albumChildScopeCannotBeConfusedWithSingleOrAnotherAlbum() {
        val identity = identity(albumAudioId = 22, albumId = 44)
        val single = evidence(identity, PurchasedPurchaseScope.Single)
        val child = evidence(identity, PurchasedPurchaseScope.AlbumChild(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "44")))
        assertFalse(single.samePurchaseAuthorityAs(child))
        assertTrue(child.samePurchaseAuthorityAs(child.copy()))
        assertThrows(IllegalArgumentException::class.java) {
            evidence(
                identity,
                PurchasedPurchaseScope.AlbumChild(
                    RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "45"),
                ),
            )
        }
    }

    @Test
    fun malformedHashAndAlbumAudioIdFailClosedAsInvalidIdentity() {
        val parser = KugouPurchasedResponseParser()
        val badHash = parser.parseSongsPage(AuthenticatedResponse(200, songPage(1, "NOT_A_HASH", 22, 44)), authority(KugouBackend.STANDARD, "101", 1), 1, 50)
        val badCatalog = parser.parseSongsPage(AuthenticatedResponse(200, songPage(1, STD, 0, 44)), authority(KugouBackend.STANDARD, "101", 1), 1, 50)
        assertEquals(PurchasedReadResult.Failure(PurchasedReadFailure.InvalidIdentity), badHash)
        assertEquals(PurchasedReadResult.Failure(PurchasedReadFailure.InvalidIdentity), badCatalog)
    }

    @Test
    fun snapshotLookupRejectsKnownIdentityConflictAndReportsNotPurchased() {
        val auth = authority(KugouBackend.STANDARD, "101", 1)
        val bought = evidence(identity(22, 44), PurchasedPurchaseScope.Single, auth)
        val snapshot = PurchasedCatalogSnapshot(
            accountIdentity = auth.accountIdentity,
            sessionGeneration = auth.sessionGeneration,
            backendNamespace = auth.sessionNamespace,
            songs = listOf(PurchasedSongRecord("g-1", bought, "Song", "Artist", null, null)),
            albums = emptyList(),
        )
        assertTrue(snapshot.evidenceFor(identity(22, 44)) is PurchasedEvidenceState.CurrentPurchased)
        assertEquals(PurchasedEvidenceState.InvalidIdentity, snapshot.evidenceFor(identity(22, 45)))
        assertEquals(PurchasedEvidenceState.NotPurchased, snapshot.evidenceFor(identity(23, 44)))
    }

    @Test
    fun repositoryRejectsPaginationTotalChangeAndDuplicateIdentity() = runBlocking {
        var calls = 0
        val context = context(KugouBackend.STANDARD, "101", 1) { request ->
            val page = JsonParser.parseString(request.body).asJsonObject["page"].asInt
            if (request.endpoint.contains("audio/get_goods")) {
                calls++
                if (page == 1) AuthenticatedResponse(200, songPage(2, STD, 22, 44))
                else AuthenticatedResponse(200, songPage(3, STD, 22, 44))
            } else AuthenticatedResponse(200, albumPage(0))
        }
        val result = KugouPurchasedReadRepository(songPageSize = 1, albumPageSize = 15).readCatalog(context)
        assertEquals(PurchasedReadResult.Failure(PurchasedReadFailure.InvalidResponse), result)
        assertEquals(2, calls)
    }

    @Test
    fun staleSessionAndBackendSwitchNeverPublishOldAccountData() = runBlocking {
        var current: AuthenticatedRequestContext? = null
        val captured = context(KugouBackend.STANDARD, "101", 1) { request ->
            if (request.endpoint.contains("audio/get_goods")) {
                current = context(KugouBackend.LITE, "202", 2) { AuthenticatedResponse(200, "{}") }
                AuthenticatedResponse(200, songPage(1, STD, 22, 44))
            } else AuthenticatedResponse(200, albumPage(0))
        }
        current = captured
        val owner = PurchasedCatalogStateOwner(currentContext = { current })
        owner.refresh()
        assertEquals(PurchasedReadState.Stale, owner.state)
        current = null
        owner.retry()
        assertEquals(PurchasedReadState.Unavailable(PurchasedReadFailure.AuthRequired), owner.state)
    }

    @Test
    fun cancellationIsNeverConvertedIntoProviderFailure() {
        val context = context(KugouBackend.STANDARD, "101", 1) { throw CancellationException("cancel") }
        var cancelled = false
        try {
            runBlocking { KugouPurchasedReadRepository().readCatalog(context) }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun unknownReadAndEvidenceStatesRemainExplicitBeforeAnySuccessfulRead() {
        val owner = PurchasedCatalogStateOwner(currentContext = { null })
        assertEquals(PurchasedReadState.Unknown, owner.state)
        assertEquals(PurchasedEvidenceState.Unknown, PurchasedEvidenceState.Unknown)
    }

    private fun authority(backend: KugouBackend, userId: String, generation: Long): PurchasedAuthority =
        PurchasedAuthority.from(context(backend, userId, generation) { AuthenticatedResponse(500, "") })

    private fun context(
        backend: KugouBackend,
        userId: String,
        generation: Long,
        execute: suspend (com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest) -> AuthenticatedResponse,
    ): AuthenticatedRequestContext {
        val namespace = if (backend == KugouBackend.STANDARD) KugouSessionNamespace.STANDARD else KugouSessionNamespace.LITE
        return AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
            sessionGeneration = SessionGeneration(generation, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            executor = AuthenticatedRequestExecutor(execute),
            sessionNamespace = namespace,
        )
    }

    private fun identity(albumAudioId: Long, albumId: Long): PurchasedTrackIdentity = PurchasedTrackIdentity(
        providerCatalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, albumAudioId.toString()),
        baseHash = STD,
        renditionHashes = mapOf(AudioQuality.Standard to STD),
        albumAudioId = albumAudioId,
        albumId = albumId,
    )

    private fun evidence(
        identity: PurchasedTrackIdentity,
        scope: PurchasedPurchaseScope,
        authority: PurchasedAuthority = authority(KugouBackend.STANDARD, "101", 1),
    ): PurchasedContentEvidence = PurchasedContentEvidence(
        accountIdentity = authority.accountIdentity,
        sessionGeneration = authority.sessionGeneration,
        backendNamespace = authority.sessionNamespace,
        trackIdentity = identity,
        purchaseScope = scope,
    )

    private fun songPage(total: Int, hash: String, albumAudioId: Long, albumId: Long): String = """
        {"status":1,"data":{"total":$total,"goods":[{
          "type":"audio","id":184659,"name":"Song","author_name":"Artist",
          "album_id":"$albumId","album_audio_id":$albumAudioId,
          "audio_info":{"hash":"$hash","hash_128":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"$HI","album_id":"$albumId"}
        }]}}
    """.trimIndent()

    private fun albumPage(total: Int): String = """{"status":1,"data":{"total":$total,"goods":[]}}"""

    private fun purchasedAlbumPage(): String = """
        {"status":1,"data":{"total":1,"goods":[{
          "id":44,"album_id":44,"album_name":"Album","singer_name":"Artist","cover":"//img/{size}.jpg"
        }]}}
    """.trimIndent()

    private companion object {
        const val STD = "0123456789ABCDEF0123456789ABCDEF"
        const val HQ = "1123456789ABCDEF0123456789ABCDEF"
        const val SQ = "2123456789ABCDEF0123456789ABCDEF"
        const val HI = "3123456789ABCDEF0123456789ABCDEF"
    }
}
