package com.wenking.samoyedmusic.feature.cloud.provider

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_READ_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudReadRequestFactory
import java.lang.reflect.Modifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudReadProviderCoreTest {
    @Test
    fun logicalRequest_isExactCloudReadContract_andContainsNoOuterAuthMaterial() {
        val request = KugouCloudReadRequestFactory().page(page = 2, pageSize = 30)
        assertEquals("cloud-read", CLOUD_READ_PURPOSE.value)
        assertEquals(CLOUD_READ_PURPOSE, request.purpose)
        assertEquals("https://mcloudservice.kugou.com/v1/get_list", request.endpoint)
        assertEquals("POST", request.method)
        assertTrue(request.query.isEmpty())
        val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        assertEquals(setOf("page", "pagesize", "getkmr"), body.keySet())
        assertEquals(2, body["page"].asInt)
        assertEquals(30, body["pagesize"].asInt)
        assertEquals(1, body["getkmr"].asInt)
        for (forbidden in listOf("token", "userid", "mid", "uuid", "dfid", "signature", "clienttime", "appid", "clientver", "key", "p")) {
            assertFalse(forbidden, request.body!!.contains("\"$forbidden\"", ignoreCase = true))
            assertFalse(forbidden, request.query.keys.any { it.equals(forbidden, ignoreCase = true) })
        }
    }

    @Test
    fun success_preservesProviderOrderOpaqueMembershipEvidenceAndConservativeSongProjection() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val ctx = context(
            responses = ArrayDeque(
                listOf(
                    AuthenticatedResponse(
                        200,
                        envelope(
                            total = 2,
                            rows = listOf(
                                """{"kv_id":"00042","album_audio_id":"001","audio_id":"900","hash":"HASH-A","hash_std":"STD-A","flag":7,"size":123,"songname":"Track A","singername":"Singer A","filename":"a.mp3"}""",
                                """{"kv_id":"member-b","audio_id":"777","hash":"NOT-AN-ID","flag":"raw-x","songname":"Identityless"}""",
                            ),
                        ),
                    ),
                ),
            ),
            requests = requests,
        )
        val result = KugouCloudReadRepository().load(ctx) as CloudReadResult.Success
        assertEquals(1, requests.size)
        assertEquals(2L, result.snapshot.providerTotal)
        assertEquals(listOf("00042", "member-b"), result.snapshot.orderedItems.map { it.membershipId.providerKvId })
        assertTrue(result.snapshot.orderedItems.all { it.membershipId.accountIdentity == ctx.accountIdentity })

        val first = result.snapshot.orderedItems[0]
        val firstSong = requireNotNull(first.canonicalSong)
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(firstSong.id)!!.nativeId)
        assertEquals("HASH-A", first.providerHash)
        assertEquals("STD-A", first.providerStandardHash)
        assertEquals("900", first.audioId)
        assertEquals("001", first.albumAudioId)
        assertEquals("7", first.rawFlag)
        assertEquals(123L, first.sizeBytes)
        assertEquals(AudioQuality.Unknown, firstSong.quality)
        assertEquals(PlaybackAccess.Unresolved, firstSong.playbackAccess)

        val second = result.snapshot.orderedItems[1]
        assertNull(second.canonicalSong)
        assertEquals("777", second.audioId)
        assertEquals("NOT-AN-ID", second.providerHash)
        assertEquals("raw-x", second.rawFlag)
    }

    @Test
    fun identitylessRowPreservesProviderPresentationWithoutInventingCanonicalSong() = runBlocking {
        val result = loadOne(
            """{"kv_id":"member-b","album_audio_id":0,"audio_id":"777","hash":"HASH","hash_std":"STD","name":"Provider title","author_name":"Provider artist","album_name":"Provider album","filename":"provider-file.mp3","timelen":215000,"bitrate":4}""",
        ) as CloudReadResult.Success

        val item = result.snapshot.orderedItems.single()
        assertEquals("member-b", item.membershipId.providerKvId)
        assertNull(item.canonicalSong)
        assertEquals("Provider title", item.providerTitle)
        assertEquals("Provider artist", item.providerArtist)
        assertEquals("Provider album", item.providerAlbum)
        assertEquals(215_000L, item.providerDurationMs)
        assertEquals("4", item.providerBitrateRaw)
        assertEquals("provider-file.mp3", item.fileName)
        assertEquals("HASH", item.providerHash)
        assertEquals("STD", item.providerStandardHash)
        assertEquals("777", item.audioId)
    }

    @Test
    fun providerPresentationAliasesHaveClosedPrecedence() = runBlocking {
        val result = loadOne(
            """{"kv_id":"aliases","album_audio_id":23,"songname":"Title primary","song_name":"Title secondary","name":"Title tertiary","author_name":"Artist primary","singername":"Artist second","singer_name":"Artist third","singer":"Artist fourth","artist":"Artist fifth","album_name":"Album primary","albumname":"Album secondary"}""",
        ) as CloudReadResult.Success

        val item = result.snapshot.orderedItems.single()
        assertEquals("Title primary", item.providerTitle)
        assertEquals("Artist primary", item.providerArtist)
        assertEquals("Album primary", item.providerAlbum)
    }

    @Test
    fun filenameRemainsSeparateFallbackFromProviderTitle() = runBlocking {
        val result = loadOne(
            """{"kv_id":"separate","name":"Provider title","filename":"provider-file.mp3"}""",
        ) as CloudReadResult.Success

        val item = result.snapshot.orderedItems.single()
        assertEquals("Provider title", item.providerTitle)
        assertEquals("provider-file.mp3", item.fileName)
        assertNull(item.canonicalSong)
    }

    @Test
    fun timelenNumericAndNumericStringMapDirectlyToMilliseconds() = runBlocking {
        for ((kv, timelen) in listOf("numeric" to "215000", "string" to "\"215000\"")) {
            val result = loadOne("""{"kv_id":"$kv","timelen":$timelen}""") as CloudReadResult.Success
            assertEquals(kv, 215_000L, result.snapshot.orderedItems.single().providerDurationMs)
        }
    }

    @Test
    fun zeroMissingMalformedAndNegativeTimelenRemainUnknownWithoutDroppingMembership() = runBlocking {
        val cases = listOf(
            "missing" to "",
            "zero" to ",\"timelen\":0",
            "negative" to ",\"timelen\":-1",
            "text" to ",\"timelen\":\"not-a-number\"",
            "object" to ",\"timelen\":{}",
            "array" to ",\"timelen\":[]",
            "overflow" to ",\"timelen\":\"9223372036854775808\"",
        )
        for ((kv, suffix) in cases) {
            val result = loadOne("""{"kv_id":"$kv"$suffix}""") as CloudReadResult.Success
            val item = result.snapshot.orderedItems.single()
            assertEquals(kv, item.membershipId.providerKvId)
            assertNull(kv, item.providerDurationMs)
        }
    }

    @Test
    fun durationAliasDoesNotBecomeCloudDurationWithoutContractEvidence() = runBlocking {
        val result = loadOne("""{"kv_id":"duration-alias","duration":215000}""") as CloudReadResult.Success
        assertNull(result.snapshot.orderedItems.single().providerDurationMs)
    }

    @Test
    fun providerBitrateIsPreservedOpaqueWithoutInventingAudioQuality() = runBlocking {
        val result = loadOne("""{"kv_id":"bitrate","album_audio_id":23,"bitrate":4}""") as CloudReadResult.Success
        val item = result.snapshot.orderedItems.single()
        assertEquals("4", item.providerBitrateRaw)
        assertEquals(AudioQuality.Unknown, requireNotNull(item.canonicalSong).quality)
    }

    @Test
    fun canonicalSongUsesPresentationMetadataButIdentityStillComesOnlyFromAlbumAudioId() = runBlocking {
        val result = loadOne(
            """{"kv_id":"canonical","album_audio_id":"00023","audio_id":"999","hash":"HASH","hash_std":"STD","name":"Provider title","author_name":"Provider artist","album_name":"Provider album","filename":"fallback.mp3","timelen":"215000"}""",
        ) as CloudReadResult.Success

        val item = result.snapshot.orderedItems.single()
        val song = requireNotNull(item.canonicalSong)
        assertEquals("23", RemoteCatalogRef.parseCanonicalId(song.id)!!.nativeId)
        assertEquals("Provider title", song.title)
        assertEquals("Provider artist", song.artist)
        assertEquals("Provider album", song.album)
        assertEquals(215_000L, song.durationMs)
        assertEquals(AudioQuality.Unknown, song.quality)
    }

    @Test
    fun malformedMixsongidIsIgnoredForCloudSongIdentity() = runBlocking {
        val result = loadOne("""{"kv_id":"k-malformed","mixsongid":"abc","songname":"Track"}""") as CloudReadResult.Success

        assertEquals("k-malformed", result.snapshot.orderedItems.single().membershipId.providerKvId)
        assertNull(result.snapshot.orderedItems.single().canonicalSong)
    }

    @Test
    fun conflictingMixSongIdIsIgnoredWhenAlbumAudioIdIsUsable() = runBlocking {
        val result = loadOne("""{"kv_id":"k-conflict","mix_song_id":999,"album_audio_id":"00023","songname":"Track"}""") as CloudReadResult.Success

        val item = result.snapshot.orderedItems.single()
        assertEquals("23", RemoteCatalogRef.parseCanonicalId(requireNotNull(item.canonicalSong).id)!!.nativeId)
        assertEquals("00023", item.albumAudioId)
    }

    @Test
    fun unusableAlbumAudioIdPreservesMembershipWithoutCanonicalSong() = runBlocking {
        for ((index, albumAudioId) in listOf("0", "-1", "\"abc\"", "null", "\"9223372036854775808\"").withIndex()) {
            val result = loadOne("""{"kv_id":"k-$index","album_audio_id":$albumAudioId,"songname":"Track"}""") as CloudReadResult.Success

            assertNull(albumAudioId, result.snapshot.orderedItems.single().canonicalSong)
        }
    }

    @Test
    fun missingAlbumAudioIdPreservesMembershipWithoutCanonicalSong() = runBlocking {
        val result = loadOne("""{"kv_id":"k-missing","songname":"Track"}""") as CloudReadResult.Success

        assertEquals("k-missing", result.snapshot.orderedItems.single().membershipId.providerKvId)
        assertNull(result.snapshot.orderedItems.single().canonicalSong)
    }

    @Test
    fun positiveAlbumAudioIdCreatesCanonicalSong() = runBlocking {
        val result = loadOne("""{"kv_id":"k-positive","album_audio_id":"00023","songname":"Track"}""") as CloudReadResult.Success

        assertEquals("23", RemoteCatalogRef.parseCanonicalId(requireNotNull(result.snapshot.orderedItems.single().canonicalSong).id)!!.nativeId)
    }

    @Test
    fun invalidOrMissingKvIdStillFailsClosed() = runBlocking {
        assertInvalid("""{"kv_id":"","album_audio_id":23,"songname":"Blank"}""")
        assertInvalid("""{"album_audio_id":23,"songname":"Missing"}""")
    }

    @Test
    fun titleHashAndAudioIdNeverBecomeSongIdentity_andIdentitylessRowsStillCount() = runBlocking {
        val result = loadOne("""{"kv_id":"opaque","audio_id":"123","hash":"ABC","hash_std":"STD","songname":"Title","filename":"file.mp3"}""") as CloudReadResult.Success
        assertEquals(1L, result.snapshot.providerTotal)
        assertEquals(1, result.snapshot.orderedItems.size)
        assertNull(result.snapshot.orderedItems.single().canonicalSong)
    }

    @Test
    fun emptyIsOnlySuccessfulZeroTotalEmptyList_andSnapshotInventsNoQuotaAuthority() = runBlocking {
        val result = repositoryWith(listOf(AuthenticatedResponse(200, envelope(0, emptyList())))).load(baseContext())
        assertTrue(result is CloudReadResult.Success)
        val snapshot = (result as CloudReadResult.Success).snapshot
        assertEquals(0L, snapshot.providerTotal)
        assertTrue(snapshot.orderedItems.isEmpty())
        val fields = CloudReadSnapshot::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name }.toSet()
        assertEquals(
            setOf("accountIdentity", "sessionGeneration", "providerTotal", "orderedItems", "providerListVersion"),
            fields,
        )
        assertTrue(fields.none { it.contains("capacity", true) || it.contains("quota", true) || it.contains("used", true) })
    }

    @Test
    fun multiPageCompletenessCountsAllRowsIncludingRowsWithoutSongIdentity() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val repo = KugouCloudReadRepository(pageSize = 2, maxPages = 4)
        val ctx = context(
            ArrayDeque(
                listOf(
                    AuthenticatedResponse(200, envelope(3, listOf(
                        """{"kv_id":"a","album_audio_id":1,"songname":"A"}""",
                        """{"kv_id":"b","audio_id":9,"songname":"No identity"}""",
                    ))),
                    AuthenticatedResponse(200, envelope(3, listOf(
                        """{"kv_id":"c","mixsongid":3,"songname":"C"}""",
                    ))),
                ),
            ),
            requests,
        )
        val result = repo.load(ctx) as CloudReadResult.Success
        assertEquals(listOf(1, 2), requests.map(::requestPage))
        assertEquals(3L, result.snapshot.providerTotal)
        assertEquals(listOf("a", "b", "c"), result.snapshot.orderedItems.map { it.membershipId.providerKvId })
        assertNull(result.snapshot.orderedItems[1].canonicalSong)
    }

    @Test
    fun liveListCount43_withThirtyThenThirteenRows_completesInTwoPages() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val firstPage = (1..30).map { row("member-$it", it) }
        val secondPage = (31..43).map { row("member-$it", it) }
        val ctx = context(
            ArrayDeque(listOf(
                AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"list_count":43,"list":[${firstPage.joinToString()}]}}"""),
                AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"list_count":43,"list":[${secondPage.joinToString()}]}}"""),
            )),
            requests,
        )

        val result = KugouCloudReadRepository(pageSize = 30, maxPages = 2).load(ctx)

        assertEquals(listOf(1, 2), requests.map(::requestPage))
        val snapshot = (result as CloudReadResult.Success).snapshot
        assertEquals(43L, snapshot.providerTotal)
        assertEquals(43, snapshot.orderedItems.size)
        assertEquals((1..43).map { "member-$it" }, snapshot.orderedItems.map { it.membershipId.providerKvId })
    }

    @Test
    fun exactRepeatedThirtyRowPageFailsClosedInsteadOfCompletingListCount60() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val page = (1..30).map { row("member-$it", it) }
        val response = AuthenticatedResponse(200, envelope(60, page))
        val ctx = context(ArrayDeque(listOf(response, response)), requests)

        val result = KugouCloudReadRepository(pageSize = 30, maxPages = 2).load(ctx)

        assertEquals(listOf(1, 2), requests.map(::requestPage))
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), result)
    }

    @Test
    fun identicalMembershipOnSecondPageFailsClosed() = runBlocking {
        val repeatedRow = row("same", 1)
        val result = KugouCloudReadRepository(pageSize = 1, maxPages = 2).load(
            context(ArrayDeque(listOf(
                AuthenticatedResponse(200, envelope(2, listOf(repeatedRow))),
                AuthenticatedResponse(200, envelope(2, listOf(repeatedRow))),
            ))),
        )

        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), result)
    }

    @Test
    fun invalidListCountAndMalformedListFailClosed() = runBlocking {
        for (data in listOf(
            """{"list":[${row("a", 1)}]}""",
            """{"total":1,"list":[${row("a", 1)}]}""",
            """{"list_count":"not-a-number","list":[${row("a", 1)}]}""",
            """{"list_count":-1,"list":[]}""",
            """{"list_count":1,"list":{}}""",
        )) {
            val response = AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":$data}""")
            assertEquals(
                data,
                CloudReadResult.Failure(CloudReadFailure.InvalidResponse),
                repositoryWith(listOf(response)).load(baseContext()),
            )
        }
    }

    @Test
    fun emptyPageBeforeTotal_shortPrematurePage_andRawRowsOverTotalFailClosed() = runBlocking {
        val emptyBeforeTotal = KugouCloudReadRepository(pageSize = 2, maxPages = 3).load(
            context(ArrayDeque(listOf(
                AuthenticatedResponse(200, envelope(3, listOf(row("a", 1), row("b", 2)))),
                AuthenticatedResponse(200, envelope(3, emptyList())),
            ))),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), emptyBeforeTotal)

        val shortPremature = KugouCloudReadRepository(pageSize = 3, maxPages = 2).load(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, envelope(4, listOf(row("a", 1), row("b", 2))))))),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), shortPremature)

        val overTotal = KugouCloudReadRepository(pageSize = 30, maxPages = 2).load(
            context(ArrayDeque(listOf(AuthenticatedResponse(200, envelope(1, listOf(row("a", 1), row("b", 2))))))),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), overTotal)
    }

    @Test
    fun incompatibleTotalAndInconsistentDuplicateMembershipFailClosed() = runBlocking {
        val changingTotal = KugouCloudReadRepository(pageSize = 1, maxPages = 3).load(
            context(ArrayDeque(listOf(
                AuthenticatedResponse(200, envelope(2, listOf(row("a", 1)))),
                AuthenticatedResponse(200, envelope(3, listOf(row("b", 2)))),
            ))),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), changingTotal)

        val duplicate = KugouCloudReadRepository(pageSize = 1, maxPages = 3).load(
            context(ArrayDeque(listOf(
                AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"same","album_audio_id":1,"hash":"A","songname":"One"}"""))),
                AuthenticatedResponse(200, envelope(2, listOf("""{"kv_id":"same","album_audio_id":1,"hash":"B","songname":"One"}"""))),
            ))),
        )
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), duplicate)
    }

    @Test
    fun malformedMembershipAndProviderBusinessFailuresNeverBecomeEmpty() = runBlocking {
        assertInvalid("""{"kv_id":"","album_audio_id":1}""")
        assertInvalid("""{"album_audio_id":1}""")
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.ProviderFailure(88, "failure")),
            repositoryWith(listOf(AuthenticatedResponse(200, """{"status":0,"error_code":88,"error_msg":"failure"}"""))).load(baseContext()),
        )
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.SessionExpired),
            repositoryWith(listOf(AuthenticatedResponse(200, """{"status":0,"error_code":20017,"error_msg":"expired"}"""))).load(baseContext()),
        )
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.RiskVerificationRequired("risk-event")),
            repositoryWith(listOf(AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk","ssaCode":"risk-event"}"""))).load(baseContext()),
        )
        assertEquals(
            CloudReadResult.Failure(CloudReadFailure.ProviderFailure(20028, "risk")),
            repositoryWith(listOf(AuthenticatedResponse(200, """{"status":0,"error_code":20028,"error_msg":"risk"}"""))).load(baseContext()),
        )
    }

    @Test
    fun transportRateLimitAndStaleRemainDistinctFailures() = runBlocking {
        assertEquals(CloudReadResult.Failure(CloudReadFailure.RateLimited), repositoryWith(listOf(AuthenticatedResponse(429, ""))).load(baseContext()))
        assertEquals(CloudReadResult.Failure(CloudReadFailure.Network), repositoryWith(listOf(AuthenticatedResponse(599, ""))).load(baseContext()))
        assertEquals(CloudReadResult.Failure(CloudReadFailure.Stale), repositoryWith(listOf(AuthenticatedResponse(409, ""))).load(baseContext()))
    }

    @Test
    fun stateOwnerDiscardsOlderRequestAccountSwitchAndSessionChange() = runBlocking {
        val pending = mutableListOf<CompletableDeferred<CloudReadResult>>()
        val repository = CloudReadRepository { CompletableDeferred<CloudReadResult>().also(pending::add).await() }
        var current: AuthenticatedRequestContext? = context(user = "user-a", generation = 1)
        val owner = CloudReadStateOwner(repository, { current }, this)

        owner.refresh()
        yield()
        owner.refresh()
        yield()
        pending[0].complete(successSnapshot(context(user = "user-a", generation = 1), emptyList()))
        yield()
        assertEquals(
            CloudReadState.Loading(
                AccountIdentity(AccountProvider.KUGOU, "user-a"),
                context(user = "user-a", generation = 1).sessionGeneration,
            ),
            owner.state,
        )

        current = context(user = "user-b", generation = 1)
        pending[1].complete(successSnapshot(context(user = "user-a", generation = 1), emptyList()))
        yield()
        assertTrue(owner.state is CloudReadState.Loading)

        owner.refreshAuthBinding()
        assertEquals(CloudReadState.Idle, owner.state)
        owner.refresh()
        yield()
        current = context(user = "user-b", generation = 2)
        pending[2].complete(successSnapshot(context(user = "user-b", generation = 1), emptyList()))
        yield()
        assertTrue(owner.state is CloudReadState.Loading)

        owner.refresh()
        yield()
        pending[3].complete(successSnapshot(context(user = "user-b", generation = 2), listOf(item(context(user = "user-b", generation = 2), "final"))))
        yield()
        assertTrue(owner.state is CloudReadState.Content)
        current = null
        owner.refreshAuthBinding()
        assertEquals(CloudReadState.LoginRequired, owner.state)
    }

    @Test
    fun staleExecutorCompletionDoesNotBecomeErrorOrContent() = runBlocking {
        val context = baseContext()
        val owner = CloudReadStateOwner(
            repository = CloudReadRepository { CloudReadResult.Failure(CloudReadFailure.Stale) },
            currentContext = { context },
            requestScope = this,
        )
        owner.refresh()
        yield()
        assertEquals(CloudReadState.Idle, owner.state)
    }

    @Test
    fun stateOwnerSeparatesRiskReauthEmptyAndGenericFailure() = runBlocking {
        val context = baseContext()
        suspend fun stateFor(result: CloudReadResult): CloudReadState {
            val owner = CloudReadStateOwner(CloudReadRepository { result }, { context }, this)
            owner.refresh()
            yield()
            return owner.state
        }
        assertTrue(stateFor(CloudReadResult.Failure(CloudReadFailure.RiskVerificationRequired("e"))) is CloudReadState.RiskVerificationRequired)
        assertTrue(stateFor(CloudReadResult.Failure(CloudReadFailure.SessionExpired)) is CloudReadState.ReAuthRequired)
        assertTrue(stateFor(successSnapshot(context, emptyList())) is CloudReadState.Empty)
        assertTrue(stateFor(CloudReadResult.Failure(CloudReadFailure.RateLimited)) is CloudReadState.Error)
    }

    private suspend fun loadOne(row: String): CloudReadResult =
        repositoryWith(listOf(AuthenticatedResponse(200, envelope(1, listOf(row))))).load(baseContext())

    private suspend fun assertInvalid(row: String) {
        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), loadOne(row))
    }

    private fun repositoryWith(responses: List<AuthenticatedResponse>): KugouCloudReadRepository =
        KugouCloudReadRepository(pageSize = 30, maxPages = 4, requestFactory = KugouCloudReadRequestFactory()).also {
            queuedResponses = ArrayDeque(responses)
        }

    private var queuedResponses = ArrayDeque<AuthenticatedResponse>()

    private fun baseContext(): AuthenticatedRequestContext = context(queuedResponses)

    private fun context(
        responses: ArrayDeque<AuthenticatedResponse>,
        requests: MutableList<AuthenticatedRequest> = mutableListOf(),
        user: String = "provider-user-42",
        generation: Long = 7,
    ): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid-secret", "uuid-secret", "dfid-secret", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirst()
        },
    )

    private fun context(user: String, generation: Long): AuthenticatedRequestContext =
        context(ArrayDeque(), user = user, generation = generation)

    private fun requestPage(request: AuthenticatedRequest): Int =
        JsonParser.parseString(requireNotNull(request.body)).asJsonObject["page"].asInt

    private fun envelope(total: Int, rows: List<String>): String =
        """{"status":1,"error_code":0,"data":{"list_count":$total,"list":[${rows.joinToString()}]}}"""

    private fun row(kvId: String, songId: Int): String =
        """{"kv_id":"$kvId","album_audio_id":$songId,"songname":"Song $songId"}"""

    private fun successSnapshot(context: AuthenticatedRequestContext, items: List<CloudProviderItem>): CloudReadResult.Success =
        CloudReadResult.Success(CloudReadSnapshot(context.accountIdentity, context.sessionGeneration, items.size.toLong(), items))

    private fun item(context: AuthenticatedRequestContext, kvId: String): CloudProviderItem =
        CloudProviderItem(CloudMembershipId(context.accountIdentity, kvId), null, null, null, null, null, null, null, null)
}
