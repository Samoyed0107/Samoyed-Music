package com.wenking.samoyedmusic.feature.account.rank

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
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
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningRankProviderCoreTest {
    private val context = context("7", 1)

    @Test fun rankNormalizesEachRealArtworkCandidateAndKeepsMissingImagesOptional() {
        val body = success("""{"lists":[{"mixsongid":11,"SongName":"A","Image":"relative.jpg","album_sizable_cover":"http://imge.kugou.com/rank/{size}.jpg"},{"mixsongid":12,"SongName":"B"}]}""")
        val entries = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value.entries
        assertEquals("https://imge.kugou.com/rank/400.jpg", entries.first().artworkUrl)
        assertEquals(entries.first().artworkUrl, entries.first().canonicalSong?.artworkUrl)
        assertNull(entries.last().artworkUrl)
    }

    @Test fun physicalAlbumAudioIdOnlyRankShapeIsAccepted() {
        val body = success("""{"lists":[{"album_audio_id":222,"hash":"0123456789abcdef0123456789abcdef","duration":245000,"SongName":"Provider Only","SingerName":"Artist"}]}""")

        val result = KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek)

        val entry = (result as RemoteDataResult.Success).value.entries.single()
        assertEquals(1, entry.ordinal)
        assertEquals("Provider Only", entry.title)
        assertEquals("Artist", entry.artist)
        assertEquals("222", entry.providerAlbumAudioId)
        assertEquals("0123456789abcdef0123456789abcdef", entry.hash)
        assertEquals(245_000L, entry.durationMs)
        assertNull(entry.canonicalSong)
        assertNull(entry.canonicalMixSongId)
    }

    @Test fun liteOfficialShape_acceptsListenTotalNumericDateAndHash128_withoutInventingMixSongId() {
        val liteContext = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(3, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("lite-mid", "lite-uuid", "lite-dfid", "lite"),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val body = success("""{"listen_total":77,"data_date":20261027,"lists":[{"album_audio_id":222,"hash_128":"0123456789abcdef0123456789abcdef","name":"Lite Provider","singername":"Artist"}]}""")

        val snapshot = (KugouListeningRankProtocol().parse(body, liteContext, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value
        val entry = snapshot.entries.single()

        assertEquals(77L, snapshot.accountPlayTotal)
        assertEquals("20261027", snapshot.dataDate)
        assertEquals("0123456789abcdef0123456789abcdef", entry.hash)
        assertEquals("222", entry.providerAlbumAudioId)
        assertNull(entry.canonicalMixSongId)
        assertEquals(KugouBackend.LITE, entry.backend)
    }

    @Test fun mixedCanonicalProviderOnlyCanonicalRowsRetainProviderOrderAndIdentityDomains() {
        val body = success("""{"lists":[
            {"mixsongid":11,"hash":"CANONICAL-A","SongName":"A"},
            {"album_audio_id":222,"hash":"0123456789abcdef0123456789abcdef","duration":245000,"SongName":"B"},
            {"MixSongID":33,"album_audio_id":333,"hash":"CANONICAL-C","SongName":"C"}
        ]}""")

        val entries = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value.entries

        assertEquals(listOf("A", "B", "C"), entries.map { it.title })
        assertEquals(listOf(1, 2, 3), entries.map { it.ordinal })
        assertEquals("11", entries[0].canonicalMixSongId)
        assertNull(entries[1].canonicalSong)
        assertNull(entries[1].canonicalMixSongId)
        assertEquals("222", entries[1].providerAlbumAudioId)
        assertEquals("33", entries[2].canonicalMixSongId)
        assertEquals("333", entries[2].providerAlbumAudioId)
    }

    @Test fun providerOnlyIdentityFailsClosedForMalformedAlbumAudioOrMissingHashAndNeverUsesOtherIdNamespaces() {
        for (albumAudio in listOf("0", "-1", "\"bad\"", "1.5", "true", "{}")) {
            val body = success("""{"lists":[{"album_audio_id":$albumAudio,"hash":"0123456789abcdef0123456789abcdef","SongName":"Bad"}]}""")
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek))
        }
        for (row in listOf(
            """{"album_audio_id":222,"SongName":"Missing hash"}""",
            """{"audio_id":333,"hash":"0123456789abcdef0123456789abcdef","SongName":"Audio only"}""",
            """{"audio_group_id":444,"hash":"0123456789abcdef0123456789abcdef","SongName":"Group only"}""",
        )) {
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(success("""{"lists":[$row]}"""), context, ListeningRankPeriod.RecentWeek))
        }
    }

    @Test fun requestIsPeriodOnlyAndCannotTargetAnotherUser() {
        val week = KugouListeningRankProtocol.request(ListeningRankPeriod.RecentWeek)
        val all = KugouListeningRankProtocol.request(ListeningRankPeriod.Cumulative)
        assertEquals("listening-rank-read", week.purpose.value)
        assertEquals("https://listenservice.kugou.com/v3/get_list", week.endpoint)
        assertEquals("POST", week.method)
        assertEquals(mapOf("list_type" to "0"), week.query)
        assertEquals(mapOf("list_type" to "1"), all.query)
        assertNull(week.body)
        assertFalse(week.toString().contains("userid"))
        assertFalse(week.toString().contains("token"))
    }

    @Test fun providerOrderAliasesTotalsAndUnknownQuality() {
        val parser = KugouListeningRankProtocol()
        val body = success("""{"total_week":42,"total_history":800,"data_date":"2026-09-23","lists":[{"mxid":2,"SongName":"B","SingerName":"Artist B","hash":"BB"},{"mixsongid":"1","album_audio_id":"101","SongName":"A","SingerName":"Artist A"}]}""")
        val week = (parser.parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value
        val all = (parser.parse(body, context, ListeningRankPeriod.Cumulative) as RemoteDataResult.Success).value
        assertEquals(listOf(1, 2), week.entries.map { it.ordinal })
        assertEquals(listOf("2", "1"), week.entries.map { RemoteCatalogRef.parseCanonicalId(it.canonicalSong!!.id)!!.nativeId })
        assertEquals(RemoteCatalogProvider.Kugou, RemoteCatalogRef.parseCanonicalId(week.entries[0].canonicalSong!!.id)!!.provider)
        assertEquals(RemoteCatalogEntityKind.Song, RemoteCatalogRef.parseCanonicalId(week.entries[0].canonicalSong!!.id)!!.entityKind)
        assertEquals("B", week.entries[0].canonicalSong!!.title)
        assertEquals("BB", week.entries[0].canonicalSong!!.hash)
        assertNull(week.entries[0].canonicalSong!!.providerAlbumAudioId)
        assertEquals("101", week.entries[1].canonicalSong!!.providerAlbumAudioId)
        assertEquals(AudioQuality.Unknown, week.entries[0].canonicalSong!!.quality)
        assertEquals(42L, week.accountPlayTotal)
        assertEquals(800L, all.accountPlayTotal)
        assertEquals("2026-09-23", week.dataDate)
        assertEquals("B", week.entries[0].title)
        assertEquals("Artist B", week.entries[0].artist)
        assertEquals("101", week.entries[1].providerAlbumAudioId)
    }

    @Test fun accountTotalsStaySnapshotLevelAndRowListenTotalIsNotInventedAsPerSongCount() {
        val body = success(
            """{"total_week":42,"lists":[{"mixsongid":1,"SongName":"Track","SingerName":"Artist","listen_total":999}]}""",
        )

        val snapshot = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value
        val entry = snapshot.entries.single()

        assertEquals(42L, snapshot.accountPlayTotal)
        assertEquals("Track", entry.title)
        assertFalse(entry.javaClass.declaredFields.any { it.name in setOf("listenCount", "playCount", "perSongListenCount") })
    }

    @Test fun mixLocatorAliasesMapToCanonicalSongWithoutInventingAlbumAudioIdentity() {
        for (alias in listOf("mixsongid", "mix_song_id", "mxid", "MixSongID")) {
            val body = success("""{"lists":[{"$alias":"23","SongName":"Track"}]}""")
            val rank = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value
            assertEquals(alias, "23", RemoteCatalogRef.parseCanonicalId(rank.entries.single().canonicalSong!!.id)!!.nativeId)
            assertNull(alias, rank.entries.single().canonicalSong!!.providerAlbumAudioId)
        }
    }

    @Test fun mixSongAndAlbumAudioIdentitiesMayDifferAndRemainSeparate() {
        val conflict = success("""{"lists":[{"mixsongid":1,"album_audio_id":2,"SongName":"Track"}]}""")
        val separated = KugouListeningRankProtocol().parse(conflict, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(separated.value.entries.single().canonicalSong!!.id)!!.nativeId)
        assertEquals("2", separated.value.entries.single().canonicalSong!!.providerAlbumAudioId)

        val agreement = success("""{"lists":[{"mixsongid":"001","mix_song_id":1,"SongName":"Track"}]}""")
        val result = KugouListeningRankProtocol().parse(agreement, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(result.value.entries.single().canonicalSong!!.id)!!.nativeId)
    }

    @Test fun audioIdIsNeverSubstitutedForAlbumAudioId() {
        val body = success("""{"lists":[{"mixsongid":111,"audio_id":333,"SongName":"Track"}]}""")
        val result = KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        val song = result.value.entries.single().canonicalSong!!
        assertEquals("111", RemoteCatalogRef.parseCanonicalId(song.id)!!.nativeId)
        assertNull(song.providerAlbumAudioId)
        val providerAudioIdField = song.javaClass.declaredFields.singleOrNull { it.name == "providerAudioId" }
        assertTrue(providerAudioIdField != null)
        providerAudioIdField!!.isAccessible = true
        assertEquals("333", providerAudioIdField.get(song))
    }

    @Test fun rankPreservesHashAndProviderDurationWithoutRequiringDuration() {
        val richBody = success("""{"lists":[{"mixsongid":111,"FileHash":"ABCDEF","timelen":245000,"SongName":"Track"}]}""")
        val rich = KugouListeningRankProtocol().parse(richBody, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("ABCDEF", rich.value.entries.single().canonicalSong!!.hash)
        assertEquals(245_000L, rich.value.entries.single().canonicalSong!!.durationMs)

        val sparseBody = success("""{"lists":[{"mixsongid":112,"hash":"HASH-ONLY","SongName":"Sparse"}]}""")
        val sparse = KugouListeningRankProtocol().parse(sparseBody, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("HASH-ONLY", sparse.value.entries.single().canonicalSong!!.hash)
        assertNull(sparse.value.entries.single().canonicalSong!!.durationMs)
    }

    @Test fun directAndNestedAliasesMustAgreeAfterNumericNormalization() {
        val conflict = success("""{"lists":[{"mixsongid":1,"info":{"mixsongid":2,"SongName":"Track"}}]}""")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(conflict, context, ListeningRankPeriod.RecentWeek))

        val agreement = success("""{"lists":[{"mixsongid":1,"info":{"album_audio_id":"001","SongName":"Track"}}]}""")
        val result = KugouListeningRankProtocol().parse(agreement, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(result.value.entries.single().canonicalSong!!.id)!!.nativeId)
    }

    @Test fun nestedAliasesMustAgree() {
        val body = success("""{"lists":[{"info":{"mxid":1,"MixSongID":2,"SongName":"Track"}}]}""")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek))
    }

    @Test fun presentMalformedIdentityFailsEvenWithValidAlias() {
        for (invalidIdentity in listOf("null", "0", "\"abc\"", "\"9223372036854775808\"", "true", "{}")) {
            val body = success("""{"lists":[{"mixsongid":1,"mix_song_id":$invalidIdentity,"SongName":"Track"}]}""")
            assertEquals(invalidIdentity, RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek))
        }
    }

    @Test fun nonObjectInfoFailsEvenWithValidDirectIdentity() {
        val body = success("""{"lists":[{"mixsongid":1,"info":[{"mixsongid":1}],"SongName":"Track"}]}""")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek))
    }

    @Test fun liveTopLevelListsAndNestedInfoRetainProviderOrder() {
        val body = """{"status":1,"error_code":0,"lists":[{"mxid":9,"info":{"SongName":"First","SingerName":"Singer"}},{"mixsongid":3,"SongName":"Second"}],"total_week":4}"""
        val result = KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek)
        val snapshot = (result as RemoteDataResult.Success).value
        assertEquals(listOf("9", "3"), snapshot.entries.map { RemoteCatalogRef.parseCanonicalId(it.canonicalSong!!.id)!!.nativeId })
        assertEquals(listOf(1, 2), snapshot.entries.map { it.ordinal })
        assertEquals("First", snapshot.entries.first().canonicalSong!!.title)
        assertEquals(4L, snapshot.accountPlayTotal)
    }

    @Test fun emptyBoardsAreSuccessButMissingIdentityAndMalformedSchemaFailClosed() {
        for (period in ListeningRankPeriod.entries) {
            val empty = (KugouListeningRankProtocol().parse(success("""{"lists":[]}"""), context, period) as RemoteDataResult.Success).value
            assertTrue(empty.entries.isEmpty())
            assertNull(empty.accountPlayTotal)
        }
        for (data in listOf("""{"lists":[{"hash":"abc","filename":"Fake"}]}""", """{"lists":[{"mixsongid":0,"SongName":"Bad"}]}""", """{"total_week":5}""", """{"lists":{}}""")) {
            assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(success(data), context, ListeningRankPeriod.RecentWeek))
        }
    }

    @Test fun unknownBusinessErrorAndTransportFailuresRemainFailures() = runBlocking {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(88, "failure")), KugouListeningRankProtocol().parse("""{"status":0,"error_code":88,"error":"failure"}""", context, ListeningRankPeriod.RecentWeek))
        val repository = KugouListeningRankRepository()
        assertEquals(ListeningRankLoadResult.Failure(RemoteDataError.RateLimited), repository.load(contextWithResponse(429, ""), ListeningRankPeriod.RecentWeek))
        assertEquals(ListeningRankLoadResult.Failure(RemoteDataError.Network), repository.load(contextWithResponse(599, "transport"), ListeningRankPeriod.RecentWeek))
        assertEquals(ListeningRankLoadResult.Stale, repository.load(contextWithResponse(409, ""), ListeningRankPeriod.RecentWeek))
    }

    @Test fun repositoryUsesAuthenticatedExecutorAndNoStageOneFallback() = runBlocking {
        var request: AuthenticatedRequest? = null
        val bound = context.copy(executor = AuthenticatedRequestExecutor { incoming ->
            request = incoming
            AuthenticatedResponse(200, success("""{"lists":[]}"""))
        })
        val result = KugouListeningRankRepository().load(bound, ListeningRankPeriod.Cumulative)
        assertTrue(result is ListeningRankLoadResult.Success)
        assertTrue((result as ListeningRankLoadResult.Success).snapshot.entries.isEmpty())
        assertEquals(mapOf("list_type" to "1"), request!!.query)
    }

    @Test fun stateOwnerDiscardsOlderRequestPeriodAccountAndSession() = runBlocking {
        val pending = mutableListOf<CompletableDeferred<ListeningRankLoadResult>>()
        val repo = ListeningRankRepository { _, _ -> CompletableDeferred<ListeningRankLoadResult>().also(pending::add).await() }
        var current: AuthenticatedRequestContext? = context
        val owner = ListeningRankStateOwner(repo, { current }, this)
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        assertEquals(1, pending.size)
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        assertEquals(2, pending.size)
        pending[0].complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.RecentWeek)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.Cumulative), owner.state)
        current = context("8", 1)
        owner.refreshAuthBinding()
        assertEquals(ListeningRankState.Idle, owner.state)
        pending[1].complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.Cumulative)))
        yield()
        assertEquals(ListeningRankState.Idle, owner.state)
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        current = context("8", 2)
        owner.refreshAuthBinding()
        pending[2].complete(ListeningRankLoadResult.Success(snapshot(context("8", 1), ListeningRankPeriod.Cumulative)))
        yield()
        assertEquals(ListeningRankState.Idle, owner.state)
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        pending[3].complete(ListeningRankLoadResult.Success(snapshot(context("8", 2), ListeningRankPeriod.RecentWeek)))
        yield()
        assertTrue(owner.state is ListeningRankState.Empty)
        current = null
        owner.refreshAuthBinding()
        assertEquals(ListeningRankState.LoginRequired, owner.state)
    }

    @Test fun bF04_rankAuthRequiredOrAccessDeniedCannotRetainCachedPrivateRows() = runBlocking {
        for (denied in listOf(RemoteDataError.AuthRequired, RemoteDataError.AccessDenied)) {
            var calls = 0
            val owner = ListeningRankStateOwner(
                ListeningRankRepository { ctx, period ->
                    if (++calls == 1) ListeningRankLoadResult.Success(nonEmptySnapshot(ctx, period, "private"))
                    else ListeningRankLoadResult.Failure(denied)
                },
                { context },
                this,
            )
            owner.load(ListeningRankPeriod.Cumulative)
            yield()
            assertTrue(owner.state is ListeningRankState.Content)
            owner.load(ListeningRankPeriod.Cumulative)
            yield()
            assertEquals(ListeningRankState.Error(ListeningRankPeriod.Cumulative, denied), owner.state)
        }
    }

    @Test fun pagerReusesCompletedPeriodsButExplicitRefreshAndAccountChangeStillFetch() = runBlocking {
        var current = context
        var calls = 0
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { ctx, period ->
                calls++
                ListeningRankLoadResult.Success(nonEmptySnapshot(ctx, period, "attempt-$calls"))
            },
            { current },
            this,
        )
        owner.load(ListeningRankPeriod.RecentWeek, reuseCompleted = true)
        yield()
        owner.load(ListeningRankPeriod.Cumulative, reuseCompleted = true)
        yield()
        assertEquals(2, calls)
        owner.load(ListeningRankPeriod.RecentWeek, reuseCompleted = true)
        yield()
        assertEquals(2, calls)
        assertEquals("attempt-1", (owner.state as ListeningRankState.Content).snapshot.entries.single().title)

        // A normal explicit load still refreshes and remains able to surface auth rejection.
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        assertEquals(3, calls)

        current = context("8", 2)
        owner.refreshAuthBinding()
        owner.load(ListeningRankPeriod.RecentWeek, reuseCompleted = true)
        yield()
        assertEquals(4, calls)
        assertEquals(current.accountIdentity, (owner.state as ListeningRankState.Content).snapshot.accountIdentity)
    }

    @Test fun bF03_cumulativeContentSurvivesRecreationAndLateRecentWeekResult() = runBlocking {
        val pendingRecent = CompletableDeferred<ListeningRankLoadResult>()
        var calls = 0
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { ctx, period ->
                calls++
                if (period == ListeningRankPeriod.RecentWeek) pendingRecent.await()
                else ListeningRankLoadResult.Success(nonEmptySnapshot(ctx, period, "cumulative"))
            },
            { context },
            this,
        )
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        val retained = owner.state as ListeningRankState.Content
        assertEquals(ListeningRankPeriod.Cumulative, retained.snapshot.period)
        owner.refreshAuthBinding()
        owner.refreshAuthBinding()
        assertEquals(retained, owner.state)
        assertEquals(2, calls)

        pendingRecent.complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.RecentWeek)))
        yield()
        assertEquals(retained, owner.state)
    }

    @Test fun bF03_recreatedScreenOwnsPeriodSelectionRatherThanRootRecentWeekLoad() {
        val root = java.io.File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val screen = java.io.File("src/main/java/com/wenking/samoyedmusic/feature/listeningrank/ListeningRankScreen.kt").readText()
        assertFalse(root.contains("listeningRankStateOwner.load(ProviderListeningRankPeriod.RecentWeek)"))
        assertTrue(screen.contains("LaunchedEffect(sessionState, selectedPeriod)"))
        assertTrue(screen.contains("val selectedPeriod = ListeningRankPeriod.entries[pagerState.settledPage]"))
        assertTrue(screen.contains("onLoadPeriod(selectedPeriod.toProviderPeriod())"))
    }

    @Test fun b09_configurationRecreationRetainsRankContentAndSuppressesDuplicateRefresh() = runBlocking {
        val refresh = CompletableDeferred<ListeningRankLoadResult>()
        var calls = 0
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { ctx, period ->
                if (++calls == 1) ListeningRankLoadResult.Success(nonEmptySnapshot(ctx, period, "old"))
                else refresh.await()
            },
            { context },
            this,
        )

        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        assertTrue(owner.state is ListeningRankState.Content)

        owner.refreshAuthBinding()
        assertTrue(owner.state is ListeningRankState.Content)
        owner.load(ListeningRankPeriod.RecentWeek)
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        val retained = owner.state as ListeningRankState.Content
        assertEquals("old", retained.snapshot.entries.single().title)
        assertTrue(retained.isRefreshing)
        assertEquals(2, calls)

        refresh.complete(ListeningRankLoadResult.Success(nonEmptySnapshot(context, ListeningRankPeriod.RecentWeek, "new")))
        yield()
        val updated = owner.state as ListeningRankState.Content
        assertEquals("new", updated.snapshot.entries.single().title)
        assertFalse(updated.isRefreshing)
    }

    @Test fun rankRefreshFailureRetainsSameAuthorityContentButBackendSwitchHidesIt() = runBlocking {
        val standard = context("8", 2, KugouSessionNamespace.STANDARD)
        val lite = context("8", 2, KugouSessionNamespace.LITE)
        var current = standard
        var calls = 0
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { ctx, period ->
                if (++calls == 1) ListeningRankLoadResult.Success(nonEmptySnapshot(ctx, period, "old"))
                else ListeningRankLoadResult.Failure(RemoteDataError.Network)
            },
            { current },
            this,
        )
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        val retained = owner.state as ListeningRankState.Content
        assertEquals(RemoteDataError.Network, retained.refreshFailure)

        current = lite
        assertEquals(ListeningRankState.Idle, owner.stateFor(lite))
        owner.refreshAuthBinding()
        assertEquals(ListeningRankState.Idle, owner.state)
    }

    @Test fun executorStaleResponseIsDiscardedWithoutErrorOrEndlessLoading() = runBlocking {
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { _, _ -> ListeningRankLoadResult.Stale },
            { context },
            this,
        )
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        assertEquals(ListeningRankState.Idle, owner.state)
    }

    @Test fun synchronousProjectionNeverExposesOldBackendSnapshotBeforeBindingRefresh() = runBlocking {
        val standard = context("8", 2, KugouSessionNamespace.STANDARD)
        val lite = context("8", 2, KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = standard
        val owner = ListeningRankStateOwner(
            ListeningRankRepository { ctx, period -> ListeningRankLoadResult.Success(snapshot(ctx, period)) },
            { current },
            this,
        )
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        assertTrue(owner.state is ListeningRankState.Empty)
        assertTrue(owner.stateFor(standard) is ListeningRankState.Empty)

        current = lite
        // Recomposition may happen here before refreshAuthBinding/LaunchedEffect executes.
        assertEquals(ListeningRankState.Idle, owner.stateFor(lite))
        owner.refreshAuthBinding()
        assertEquals(ListeningRankState.Idle, owner.stateFor(lite))
    }

    private fun success(data: String) = """{"status":1,"error_code":0,"data":$data}"""
    private fun contextWithResponse(status: Int, body: String) = context.copy(executor = AuthenticatedRequestExecutor { AuthenticatedResponse(status, body) })
    private fun context(
        user: String,
        generation: Long,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    ) = AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, user),
        SessionGeneration(generation, namespace),
        AccountProvider.KUGOU,
        AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") },
        namespace,
    )
    private fun snapshot(context: AuthenticatedRequestContext, period: ListeningRankPeriod) = ListeningRankSnapshot(context.accountIdentity, context.sessionGeneration, period, emptyList(), null, null)
    private fun nonEmptySnapshot(
        context: AuthenticatedRequestContext,
        period: ListeningRankPeriod,
        title: String,
    ) = ListeningRankSnapshot(
        context.accountIdentity,
        context.sessionGeneration,
        period,
        listOf(
            ListeningRankEntry(
                ordinal = 1,
                title = title,
                artist = "artist",
                album = null,
                durationMs = null,
                hash = "hash",
                quality = AudioQuality.Unknown,
                artworkUrl = null,
                providerAlbumAudioId = "1",
                providerAudioId = null,
                providerAlbumId = null,
                canonicalSong = null,
                backend = context.sessionNamespace.backend,
            ),
        ),
        null,
        null,
    )
}
