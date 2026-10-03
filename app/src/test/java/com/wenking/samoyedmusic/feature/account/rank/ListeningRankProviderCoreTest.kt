package com.wenking.samoyedmusic.feature.account.rank

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningRankProviderCoreTest {
    private val context = context("7", 1)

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
        assertEquals(listOf("2", "1"), week.entries.map { RemoteCatalogRef.parseCanonicalId(it.song.id)!!.nativeId })
        assertEquals(RemoteCatalogProvider.Kugou, RemoteCatalogRef.parseCanonicalId(week.entries[0].song.id)!!.provider)
        assertEquals(RemoteCatalogEntityKind.Song, RemoteCatalogRef.parseCanonicalId(week.entries[0].song.id)!!.entityKind)
        assertEquals("B", week.entries[0].song.title)
        assertEquals("BB", week.entries[0].song.hash)
        assertNull(week.entries[0].song.providerAlbumAudioId)
        assertEquals("101", week.entries[1].song.providerAlbumAudioId)
        assertEquals(AudioQuality.Unknown, week.entries[0].song.quality)
        assertEquals(42L, week.accountPlayTotal)
        assertEquals(800L, all.accountPlayTotal)
        assertEquals("2026-09-23", week.dataDate)
        val entryFields = ListeningRankEntry::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name }.toSet()
        assertEquals(setOf("ordinal", "song"), entryFields)
    }

    @Test fun mixLocatorAliasesMapToCanonicalSongWithoutInventingAlbumAudioIdentity() {
        for (alias in listOf("mixsongid", "mix_song_id", "mxid", "MixSongID")) {
            val body = success("""{"lists":[{"$alias":"23","SongName":"Track"}]}""")
            val rank = (KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success).value
            assertEquals(alias, "23", RemoteCatalogRef.parseCanonicalId(rank.entries.single().song.id)!!.nativeId)
            assertNull(alias, rank.entries.single().song.providerAlbumAudioId)
        }
    }

    @Test fun mixSongAndAlbumAudioIdentitiesMayDifferAndRemainSeparate() {
        val conflict = success("""{"lists":[{"mixsongid":1,"album_audio_id":2,"SongName":"Track"}]}""")
        val separated = KugouListeningRankProtocol().parse(conflict, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(separated.value.entries.single().song.id)!!.nativeId)
        assertEquals("2", separated.value.entries.single().song.providerAlbumAudioId)

        val agreement = success("""{"lists":[{"mixsongid":"001","mix_song_id":1,"SongName":"Track"}]}""")
        val result = KugouListeningRankProtocol().parse(agreement, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(result.value.entries.single().song.id)!!.nativeId)
    }

    @Test fun audioIdIsNeverSubstitutedForAlbumAudioId() {
        val body = success("""{"lists":[{"mixsongid":111,"audio_id":333,"SongName":"Track"}]}""")
        val result = KugouListeningRankProtocol().parse(body, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        val song = result.value.entries.single().song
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
        assertEquals("ABCDEF", rich.value.entries.single().song.hash)
        assertEquals(245_000L, rich.value.entries.single().song.durationMs)

        val sparseBody = success("""{"lists":[{"mixsongid":112,"hash":"HASH-ONLY","SongName":"Sparse"}]}""")
        val sparse = KugouListeningRankProtocol().parse(sparseBody, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("HASH-ONLY", sparse.value.entries.single().song.hash)
        assertNull(sparse.value.entries.single().song.durationMs)
    }

    @Test fun directAndNestedAliasesMustAgreeAfterNumericNormalization() {
        val conflict = success("""{"lists":[{"mixsongid":1,"info":{"mixsongid":2,"SongName":"Track"}}]}""")
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), KugouListeningRankProtocol().parse(conflict, context, ListeningRankPeriod.RecentWeek))

        val agreement = success("""{"lists":[{"mixsongid":1,"info":{"album_audio_id":"001","SongName":"Track"}}]}""")
        val result = KugouListeningRankProtocol().parse(agreement, context, ListeningRankPeriod.RecentWeek) as RemoteDataResult.Success
        assertEquals("1", RemoteCatalogRef.parseCanonicalId(result.value.entries.single().song.id)!!.nativeId)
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
        assertEquals(listOf("9", "3"), snapshot.entries.map { RemoteCatalogRef.parseCanonicalId(it.song.id)!!.nativeId })
        assertEquals(listOf(1, 2), snapshot.entries.map { it.ordinal })
        assertEquals("First", snapshot.entries.first().song.title)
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
        pending[0].complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.RecentWeek)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.RecentWeek), owner.state)
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        pending[1].complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.RecentWeek)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.Cumulative), owner.state)
        current = context("8", 1)
        pending[2].complete(ListeningRankLoadResult.Success(snapshot(context, ListeningRankPeriod.Cumulative)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.Cumulative), owner.state)
        owner.load(ListeningRankPeriod.Cumulative)
        yield()
        current = context("8", 2)
        pending[3].complete(ListeningRankLoadResult.Success(snapshot(context("8", 1), ListeningRankPeriod.Cumulative)))
        yield()
        assertEquals(ListeningRankState.Loading(ListeningRankPeriod.Cumulative), owner.state)
        owner.load(ListeningRankPeriod.RecentWeek)
        yield()
        pending[4].complete(ListeningRankLoadResult.Success(snapshot(context("8", 2), ListeningRankPeriod.RecentWeek)))
        yield()
        assertTrue(owner.state is ListeningRankState.Empty)
        current = null
        owner.refreshAuthBinding()
        assertEquals(ListeningRankState.LoginRequired, owner.state)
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

    private fun success(data: String) = """{"status":1,"error_code":0,"data":$data}"""
    private fun contextWithResponse(status: Int, body: String) = context.copy(executor = AuthenticatedRequestExecutor { AuthenticatedResponse(status, body) })
    private fun context(user: String, generation: Long) = AuthenticatedRequestContext(AccountIdentity(AccountProvider.KUGOU, user), SessionGeneration(generation), AccountProvider.KUGOU, AuthenticatedDeviceContext("mid", "uuid", null, "android"), AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") })
    private fun snapshot(context: AuthenticatedRequestContext, period: ListeningRankPeriod) = ListeningRankSnapshot(context.accountIdentity, context.sessionGeneration, period, emptyList(), null, null)
}
