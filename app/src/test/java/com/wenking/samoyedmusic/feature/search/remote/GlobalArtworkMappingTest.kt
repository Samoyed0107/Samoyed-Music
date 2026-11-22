package com.wenking.samoyedmusic.feature.search.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.remote.normalizeKugouPlaylistArtwork
import org.junit.Assert.*
import org.junit.Test

class GlobalArtworkMappingTest {
    private fun songBody(artwork: String) = """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":30,"total":1,"lists":[{"MixSongID":"123","SongID":"456","FileHash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","OriSongName":"Song","SongName":"Song","FileName":"Artist - Song","SingerName":"Artist","Duration":90,$artwork}]}}"""

    @Test fun fullSearchVideoPicIsUsableWithoutSongRelationWhileFilenameStaysOptional() {
        val body = """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":30,"total":2,"lists":[{"MvID":"101","MvName":"MV","Pic":"https://imge.kugou.com/video.jpg"},{"MvID":"102","MvName":"Relative","Pic":"filename.jpg"}]}}"""
        val standard = (KugouSearchVideoResponseParser().parse(body) as RemoteDataResult.Success).value.videos
        assertEquals("https://imge.kugou.com/video.jpg", standard.first().relationArtworkUrl)
        assertNull(standard.first().relatedSongRef)
        assertNull(standard.last().relationArtworkUrl)
        assertEquals("filename.jpg", standard.last().artworkToken)
        val lite = (KugouLiteVideoSearchAdapter().map(KugouLiteVideoSearchPageDto(2, listOf(
            KugouLiteVideoSearchRowDto("101", "MV", null, null, "https://imge.kugou.com/video.jpg", null),
            KugouLiteVideoSearchRowDto("102", "Relative", null, null, "filename.jpg", null),
        ))) as RemoteDataResult.Success).value.videos
        assertEquals(standard.map { it.relationArtworkUrl }, lite.map { it.relationArtworkUrl })
        assertEquals(listOf("101", "102"), lite.map { it.video.remoteRef.nativeId })
    }

    @Test fun bothSongParsersSkipInvalidLeadingArtworkCandidate() {
        val body = songBody(""""AlbumImage":"relative.jpg","Image":"https://cdn.example/real.jpg","trans_param":{"union_cover":"https://cdn.example/third.jpg"}""")
        val standard = (KugouSearchResponseParser().parse(body) as RemoteDataResult.Success).value
        val lite = (KugouLiteSearchAdapter().map((KugouLiteSearchResponseParser().parse(body) as RemoteDataResult.Success).value) as RemoteDataResult.Success).value
        assertEquals("https://cdn.example/real.jpg", standard.songs.single().song.artworkUrl)
        assertEquals("https://cdn.example/real.jpg", lite.songs.single().song.artworkUrl)
    }

    @Test fun absentOrInvalidArtworkNeverInvalidatesSong() {
        for (art in listOf("", "\"AlbumImage\":\"bad{other}.jpg\"")) {
            val body = songBody(art).replace(",}]", "}]")
            assertEquals(1, (KugouSearchResponseParser().parse(body) as RemoteDataResult.Success).value.songs.size)
            assertEquals(1, (KugouLiteSearchResponseParser().parse(body) as RemoteDataResult.Success).value.songs.size)
        }
    }

    @Test fun optionalNetworkArtworkRejectsUnsafeModelsAndExpandsKnownTemplate() {
        for (raw in listOf("relative.jpg", "https://user:secret@img.example/a.jpg", "https://img.example/{unknown}.jpg", "https://img.example/a b.jpg", "http://unknown.example/a.jpg", "https://img.example/%GG.jpg")) {
            assertNull(raw, normalizeKugouArtwork(raw))
            assertNull(raw, normalizeKugouPlaylistArtwork(raw))
        }
        assertEquals("https://imge.kugou.com/a/400.jpg", normalizeKugouArtwork("http://imge.kugou.com/a/{size}.jpg"))
        assertEquals("https://img.example/a.jpg", normalizeKugouArtwork("https://img.example/a.jpg"))
        assertEquals("https://img.kgimg.com/400/a.jpg?v=1&x=%2F", normalizeKugouArtwork("//img.kgimg.com/{size}/a.jpg?v=1&x=%2F"))
        assertEquals("https://img.kgimg.com/a.jpg", normalizeKugouArtwork("http://img.kgimg.com/a.jpg"))
        assertNull(normalizeKugouArtwork("//other.example/a.jpg"))
        assertNull(normalizeKugouArtwork("//kgimg.com.other.example/a.jpg"))
    }
}
