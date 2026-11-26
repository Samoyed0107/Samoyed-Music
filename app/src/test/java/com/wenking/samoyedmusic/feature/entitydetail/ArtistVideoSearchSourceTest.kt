package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.SongVideoRelation
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchVideoRepository
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoResults
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistVideoSearchSourceTest {
    private val artistId = ref(RemoteCatalogEntityKind.Artist, "42").canonicalId()
    private val differentId = ref(RemoteCatalogEntityKind.Artist, "43").canonicalId()

    @Test
    fun singerIdentityFiltersSearchCandidatesWithoutGatingOnRenditions() {
        val confirmed = video("101", refs = listOf(ArtistRef(artistId, "周杰伦")))
        val wrong = video("102", refs = listOf(ArtistRef(differentId, "周杰伦")))
        val nameOnly = video("103", names = listOf("周杰伦"))
        val unrelated = video("104", names = listOf("其他歌手"))
        val results = SearchVideoResults(4, listOf(confirmed, wrong, nameOnly, unrelated))

        val rows = matchingArtistVideoSearchRows(artistId, "周杰伦", results)

        assertEquals(listOf("101", "103"), rows.map { it.video.providerVideoId })
        assertTrue(matchingArtistVideoSearchRows("invalid-artist", "周杰伦", results).isEmpty())
        assertTrue(matchingArtistVideoSearchRows(artistId, " ", results).isEmpty())
    }

    @Test
    fun firstSearchPageIsReadyWithoutRequestingAnyRenditionOrRelatedSong() = runBlocking {
        var calls = 0
        var requestedQuery = ""
        val source = object : SearchVideoRepository {
            override suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults> =
                searchVideos(query, 1)

            override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> {
                calls++
                requestedQuery = query
                assertEquals(1, page)
                return RemoteDataResult.Success(
                    SearchVideoResults(500, listOf(video("101", refs = listOf(ArtistRef(artistId, "周杰伦"))))),
                )
            }
        }
        val page = loadArtistVideoSearchPage(artistId, "周杰伦", 1, source)
        assertEquals(1, calls)
        assertEquals("周杰伦", requestedQuery)
        assertTrue(page is RemoteDataResult.Success)
        val result = (page as RemoteDataResult.Success).value
        assertEquals(1, result.items.size)
        assertTrue(result.hasMorePages)
        assertEquals(500, result.totalSearchResults)
    }

    @Test
    fun paginationUsesActualSourcePageAndSafelyDeduplicatesExactVideoIds() = runBlocking {
        val seen = mutableListOf<Int>()
        val source = object : SearchVideoRepository {
            override suspend fun searchVideos(query: String) = searchVideos(query, 1)
            override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> {
                seen += page
                return RemoteDataResult.Success(
                    SearchVideoResults(
                        60,
                        listOf(video("111", refs = listOf(ArtistRef(artistId, "周杰伦")))),
                    ),
                )
            }
        }
        val one = (loadArtistVideoSearchPage(artistId, "周杰伦", 1, source)
            as RemoteDataResult.Success).value
        val two = (loadArtistVideoSearchPage(artistId, "周杰伦", 2, source)
            as RemoteDataResult.Success).value
        val merged = mergeArtistVideoSearchRows(one.items, two.items)
        assertEquals(listOf(1, 2), seen)
        assertEquals(1, merged.size)
        assertFalse(two.hasMorePages)
    }

    @Test
    fun artworkEnrichmentIsOptionalAndPreservesTheOriginalRealResults() = runBlocking {
        val source = video("901", refs = listOf(ArtistRef(artistId, "周杰伦")))
            .copy(relatedSongRef = ref(RemoteCatalogEntityKind.Song, "77"))
        val relation = SongVideoRelation(source.relatedSongRef!!, source.video.remoteRef)
        val repo = VideoRelationRepository { refs ->
            assertEquals(listOf(source.relatedSongRef), refs)
            RemoteDataResult.Success(
                VideoRelationBatch(
                    relationsBySong = mapOf(source.relatedSongRef to listOf(relation)),
                    renditionsByVideo = emptyMap(),
                    videosByRef = mapOf(source.video.remoteRef to source.video),
                    rawArtworkByRelation = mapOf(relation.identity to "https://imge.kugou.com/cover.jpg"),
                ),
            )
        }
        val enriched = enrichArtistVideoSearchArtwork(listOf(source), repo)
        assertEquals("https://imge.kugou.com/cover.jpg", enriched.single().relationArtworkUrl)
        assertEquals(source.video.id, enriched.single().video.id)
        val merged = mergeArtistVideoSearchRows(enriched, listOf(source))
        assertEquals(enriched.single().relationArtworkUrl, merged.single().relationArtworkUrl)
    }

    private fun video(
        id: String,
        refs: List<ArtistRef> = emptyList(),
        names: List<String> = emptyList(),
    ): SearchVideoResult {
        val video = Video(ref(RemoteCatalogEntityKind.Video, id), "真实 MV " + id, 125_000L, refs, names)
        return SearchVideoResult(video)
    }

    private fun ref(kind: RemoteCatalogEntityKind, id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, id)
}
