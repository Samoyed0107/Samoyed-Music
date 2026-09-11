package com.wenking.samoyedmusic.feature.discover.remote

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverPlaylistRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouDiscoverPlaylistRepositoryTest {
    private val parser = KugouDiscoverPlaylistResponseParser()

    @Test
    fun parser_mapsCanonicalIdentityRealMetadataAndProviderOrder() {
        val result = parser.parse(
            envelope(
                rows = listOf(
                    row("collection_3_509004397_35_0", "真实歌单 A", 3_250_000, "Creator A", "42"),
                    row("collection_3_2248574973_2_0", "真实歌单 B", 198_000, "Creator B", "43"),
                ),
            ),
        ) as RemoteDataResult.Success

        assertEquals(listOf("真实歌单 A", "真实歌单 B"), result.value.map { it.title })
        val first = result.value.first()
        assertEquals(
            RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Playlist,
                "collection_3_509004397_35_0",
            ).canonicalId(),
            first.id,
        )
        assertEquals("https://imge.kugou.com/stdmusic/400/cover.jpg", first.artworkUrl)
        assertEquals("简介", first.playlist.description)
        assertEquals("Creator A", first.creatorName)
        assertEquals("42", first.creatorId)
        assertEquals(3_250_000L, first.playCount)
        assertEquals(PlaylistOrigin.RemoteCatalog, first.playlist.origin)
        assertEquals(PlaylistWriteOwnership.ReadOnly, first.playlist.writeOwnership)
    }

    @Test
    fun parser_missingOptionalMetadataStaysMissingWithoutFabrication() {
        val result = parser.parse(
            envelope(rows = listOf("""{"global_collection_id":"g-1","specialname":"Bare"}""")),
        ) as RemoteDataResult.Success

        val item = result.value.single()
        assertNull(item.artworkUrl)
        assertNull(item.playlist.description)
        assertNull(item.creatorName)
        assertNull(item.creatorId)
        assertNull(item.playCount)
    }

    @Test
    fun parser_identitylessRowsAreSkipped_andZeroUsableResultRemainsSuccessfulEmpty() {
        val mixed = parser.parse(
            envelope(
                rows = listOf(
                    """{"specialname":"No identity"}""",
                    row("g-2", "Valid", 1, null, null),
                ),
            ),
        ) as RemoteDataResult.Success
        assertEquals(listOf("Valid"), mixed.value.map { it.title })

        val empty = parser.parse(envelope(rows = listOf("""{"global_collection_id":"","specialname":"Nope"}""")))
            as RemoteDataResult.Success
        assertTrue(empty.value.isEmpty())
    }

    @Test
    fun parser_providerFailureMalformedSuccessAndMalformedIdentifiedItemFailTruthfully() {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, null)),
            parser.parse("""{"status":1,"error_code":152}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse("""{"status":1,"error_code":0,"data":{"has_next":0}}"""),
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            parser.parse(envelope(rows = listOf("""{"global_collection_id":"g-1"}"""))),
        )
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse("{broken"))
    }

    @Test
    fun parser_acceptsMoreItemsThanRequestedWithoutApplyingUiCap() {
        val rows = (0 until 15).map { index -> row("g-$index", "P$index", index.toLong(), null, null) }
        val result = parser.parse(envelope(rows)) as RemoteDataResult.Success

        assertEquals(15, result.value.size)
        assertEquals((0 until 15).map { "P$it" }, result.value.map { it.title })
    }

    @Test
    fun repository_mapsTransportAndRequiredHttpErrorsWithoutFakeFallback() = runBlocking {
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Network),
            repositoryResult { RemoteDataResult.Failure(RemoteDataError.Network) },
        )
        mapOf(
            401 to RemoteDataError.AuthRequired,
            403 to RemoteDataError.AccessDenied,
            404 to RemoteDataError.NotFound,
            429 to RemoteDataError.RateLimited,
        ).forEach { (status, error) ->
            assertEquals(
                RemoteDataResult.Failure(error),
                repositoryResult { RemoteDataResult.Success(KugouHttpResponse(status, "")) },
            )
        }
    }

    private suspend fun repositoryResult(
        execute: suspend () -> RemoteDataResult<KugouHttpResponse>,
    ): RemoteDataResult<*> {
        val repository = KugouDiscoverPlaylistRepository(
            requestFactory = KugouDiscoverPlaylistRequestFactory(
                context = KugouAnonymousContext(mid = "123"),
                clockSeconds = { 1_700_000_000L },
            ),
            executeRequest = { execute() },
        )
        return repository.loadRecommendations()
    }

    private fun envelope(rows: List<String>): String =
        """{"status":1,"error_code":0,"data":{"has_next":0,"special_list":[${rows.joinToString()}]}}"""

    private fun row(
        id: String,
        title: String,
        playCount: Long,
        creator: String?,
        creatorId: String?,
    ): String = buildString {
        append("{\"global_collection_id\":\"").append(id).append("\"")
        append(",\"specialname\":\"").append(title).append("\"")
        append(",\"imgurl\":\"http://imge.kugou.com/stdmusic/{size}/cover.jpg\"")
        append(",\"intro\":\"简介\",\"play_count\":").append(playCount)
        creator?.let { append(",\"nickname\":\"").append(it).append("\"") }
        creatorId?.let { append(",\"suid\":\"").append(it).append("\"") }
        append('}')
    }
}
