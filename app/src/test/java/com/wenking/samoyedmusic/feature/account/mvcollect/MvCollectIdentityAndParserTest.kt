package com.wenking.samoyedmusic.feature.account.mvcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.feature.search.RoutedSearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchResultCategory
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.qualifiedSearchRowKey
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MvCollectIdentityAndParserTest {
    @Test
    fun providerVideoAlreadyCarriesExactMvIdWithoutMetadataSearch() {
        val video = Video(videoRef("3520"), "An arbitrary display title", 1000)
        assertEquals(3520L, MvCollectIdentity.fromProviderVideo(video)?.providerMvId)
        assertNull(MvCollectIdentity.fromProviderVideo(video.copy(remoteRef = videoRef("not-an-id"))))
        assertEquals(MvCollectAck.Unknown, parseMvCollectAck("""{"status":1,"error_code":"bad"}"""))
        assertEquals(MvCollectAck.Rejected, parseMvCollectAck("""{"status":1,"error_code":9}"""))
    }

    @Test
    fun qualification_bindsProviderBatchSongRelationToExactProviderMvId() = runBlocking {
        val song = songRef("7")
        val video = videoRef("3520")
        val identity = MvCollectTrustedTestFixtures.fromProviderRelation(song, video)
        assertNotNull(identity)
        assertEquals(3520L, identity?.providerMvId)
        assertEquals(videoRef("3520"), identity?.videoRef)
    }

    @Test
    fun qualification_rejectsWrongProviderOrInvalidProviderIds() = runBlocking {
        val validSong = songRef("7")
        val validVideo = videoRef("3520")
        assertNull(
            MvCollectTrustedTestFixtures.fromProviderRelation(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "not-an-id"),
                validVideo,
            ),
        )
        assertNull(
            MvCollectTrustedTestFixtures.fromProviderRelation(validSong, videoRef("0")),
        )
    }

    @Test
    fun callerDeclaredSongRelationCannotSelfUpgradeWithoutProviderBatchEvidence() = runBlocking {
        val song = songRef("7")
        val video = videoRef("3520")
        val callerDeclared = SongVideoRelation(song, video)
        val emptyProvider = VideoRelationRepository {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(song to emptyList()),
                    renditionsByVideo = emptyMap(),
                ),
            )
        }
        assertNull(
            MvCollectIdentity.fromProviderSongRelation(
                repository = emptyProvider,
                songRef = callerDeclared.songRef,
                expectedVideoRef = callerDeclared.videoRef,
            ),
        )

        assertNull(
            MvCollectIdentity.fromProviderSongRelation(
                repository = providerRelationRepository(song, video),
                songRef = song,
                expectedVideoRef = video,
            ),
        )
    }

    @Test
    fun routedSearchQualificationRequiresExactBackendProfileAndQualifiedRowBinding() = runBlocking {
        val standard = routedSearch("3520", KugouBackend.STANDARD)
        val standardIdentity = requireNotNull(MvCollectTrustedTestFixtures.fromRoutedSearch(standard))
        assertEquals(3520L, standardIdentity.providerMvId)
        val song = songRef("7")
        val video = videoRef("3520")
        val relationIdentity = requireNotNull(
            MvCollectTrustedTestFixtures.fromProviderRelation(song, video),
        )
        assertEquals(relationIdentity, standardIdentity)
        assertEquals(relationIdentity.hashCode(), standardIdentity.hashCode())

        val lite = routedSearch("3521", KugouBackend.LITE)
        assertEquals(3521L, MvCollectTrustedTestFixtures.fromRoutedSearch(lite)?.providerMvId)
        assertNull(MvCollectIdentity.fromRoutedSearch(standard))
        assertNull(MvCollectIdentity.fromRoutedSearch(lite))

        assertNull(
            MvCollectIdentity.fromRoutedSearch(
                standard.copy(qualifiedRowKey = "caller-declared-untrusted-key"),
            ),
        )
        assertNull(
            MvCollectIdentity.fromRoutedSearch(
                standard.copy(
                    routeBinding = standard.routeBinding.copy(
                        profileId = KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id,
                    ),
                ),
            ),
        )
    }

    @Test
    fun parser_preservesRelationIdentityAndSubtype() {
        val parsed = MvCollectPageParser.parse(
            """{"status":1,"error_code":0,"data":{"ver":8,"ctotal":2,"info":[{"video_id":3520,"collect_time":10,"is_short":0,"provider":"A","video_name":"MV"},{"video_id":99,"collect_time":11,"is_short":1,"provider":"B","video_name":"Short"}]}}""",
        )
        assertTrue(parsed is MvCollectPageResult.Accepted)
        val page = (parsed as MvCollectPageResult.Accepted).page
        assertEquals(8L, page.version)
        assertEquals(2, page.total)
        assertEquals(2, page.rawRowCount)
        assertEquals(0, page.unresolvedRowCount)
        assertEquals(MvCollectRowSubtype.Mv, page.rows[0].subtype)
        assertEquals(3520L, page.rows[0].providerMvId)
        assertEquals(MvCollectRowSubtype.Short, page.rows[1].subtype)
    }

    @Test
    fun malformedSubtypeOrIdentity_isUnresolvedNotMv() {
        listOf(
            """{"status":1,"error_code":0,"data":{"ver":8,"ctotal":1,"info":[{"video_id":"3520","is_short":0,"provider":"A","video_name":"MV"}]}}""",
            """{"status":1,"error_code":0,"data":{"ver":8,"ctotal":1,"info":[{"video_id":3520,"provider":"A","video_name":"MV"}]}}""",
            """{"status":1,"error_code":0,"data":{"ver":8,"ctotal":1,"info":[{"video_id":3520,"is_short":2,"provider":"A","video_name":"MV"}]}}""",
        ).forEach { json ->
            val result = MvCollectPageParser.parse(json) as MvCollectPageResult.Accepted
            assertEquals(1, result.page.rawRowCount)
            assertEquals(1, result.page.unresolvedRowCount)
            assertTrue(result.page.rows.isEmpty())
        }
    }

    @Test
    fun exactMvIdentityDoesNotRequireOptionalDisplayMetadata() {
        val result = MvCollectPageParser.parse(
            """{"status":1,"data":{"ver":8,"ctotal":1,"info":[{"video_id":3520,"is_short":0}]}}"""
        ) as MvCollectPageResult.Accepted
        assertEquals(0, result.page.unresolvedRowCount)
        assertEquals(3520L, result.page.rows.single().providerMvId)
        assertEquals(MvCollectRowSubtype.Mv, result.page.rows.single().subtype)
    }

    @Test
    fun businessFailure_orMalformedEnvelope_isRejected() {
        listOf(
            """{"status":0,"error_code":0}""",
            """{"status":1,"error_code":9,"data":{"ver":1,"ctotal":0,"info":[]}}""",
            """{"status":1,"error_code":0,"data":{"ver":"1","ctotal":0,"info":[]}}""",
            """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":0}}""",
        ).forEach {
            assertTrue(MvCollectPageParser.parse(it) is MvCollectPageResult.Rejected)
        }
    }

    private fun videoRef(id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, id)

    private fun songRef(id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id)

    private fun providerRelationRepository(
        songRef: RemoteCatalogRef,
        videoRef: RemoteCatalogRef,
    ) = VideoRelationRepository { requested ->
        if (requested != listOf(songRef)) {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = emptyMap(),
                    renditionsByVideo = emptyMap(),
                ),
            )
        } else {
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(songRef to listOf(SongVideoRelation(songRef, videoRef))),
                    renditionsByVideo = emptyMap(),
                ),
            )
        }
    }

    private fun routedSearch(id: String, backend: KugouBackend): RoutedSearchVideoResult {
        val ref = videoRef(id)
        val profile = when (backend) {
            KugouBackend.STANDARD -> KugouRequestProfiles.STANDARD_SEARCH_VIDEOS_1005_20489.id
            KugouBackend.LITE -> KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
        }
        val binding = KugouOperationRouteBinding(
            capability = KugouCapability.SEARCH_VIDEOS,
            requestedBackend = backend,
            actualBackend = backend,
            profileId = profile,
            routingPolicy = KugouRoutingPolicy.FixedBackend(backend),
        )
        val remote = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(backend),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.VIDEO_ID, id),
        )
        return RoutedSearchVideoResult(
            result = SearchVideoResult(
                video = Video(ref, title = "MV-$id", durationMs = 1_000L),
            ),
            routeBinding = binding,
            remoteBinding = remote,
            qualifiedRowKey = qualifiedSearchRowKey(SearchResultCategory.Videos, binding, remote),
        )
    }
}
