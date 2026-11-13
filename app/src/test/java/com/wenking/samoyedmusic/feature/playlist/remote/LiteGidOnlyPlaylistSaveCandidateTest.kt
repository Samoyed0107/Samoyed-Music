package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveCandidate
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteGidOnlyPlaylistSaveCandidateTest {
    private val gid = "collection_3_2248574973_2_0"

    private fun row() = SearchPlaylistResult(
        playlist = PlaylistSummary(
            id = "lite-public-search-gid:$gid",
            title = "公开收藏歌单",
            songCount = 26,
            description = null,
            origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        creator = "示例作者",
        playCount = 100,
        creatorId = "2248574973",
        sourceGlobalId = gid,
        detailActionEnabled = false,
    )

    @Test
    fun gidOnlyQualifiedRow_mapsToExactOriginalSourceAndNeverSpecialid() {
        val selected = requireNotNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row(), "search:row:qualified", "示例",
        ))
        assertEquals("2248574973", selected.source.creatorUserId)
        assertEquals("2", selected.source.sourceListId)
        assertEquals(gid, selected.source.sourceGlobalId)
        assertEquals("gid:$gid", selected.canonicalPlaylist.nativeId)
        assertEquals("公开收藏歌单", selected.name)
        assertEquals("示例", selected.operationQuery)
        assertEquals("search:row:qualified", selected.qualifiedRowKey)
    }

    @Test
    fun gidOnlyRequiresExactSelectedSearchRowNotGidOrSpecialidGuess() {
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(sourceGlobalId = "collection_3_2248574973_3_0"), "row", "query",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(creatorId = "2248574974"), "row", "query",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(detailActionEnabled = true), "row", "query",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(playlist = row().playlist.copy(id = "lite-public-search-specialid:1")), "row", "query",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row(), "", "query",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row(), "row", "",
        ))
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(sourceGlobalId = "not-a-gid"), "row", "query",
        ))
    }

    @Test
    fun gidOnlyRecoversMissingOptionalCreatorFromExactQualifiedRowGid() {
        val selected = requireNotNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(
            row().copy(creatorId = null), "row", "query"))
        assertEquals("2248574973", selected.source.creatorUserId)
        assertEquals("2", selected.source.sourceListId)
        assertEquals(gid, selected.source.sourceGlobalId)
    }

    @Test
    fun browseSpecialidStillCannotReuseItAsOriginalListid() {
        val result = row().copy(
            playlist = row().playlist.copy(id = "lite-public-search-specialid:6409645"),
            detailActionEnabled = true,
        )
        assertNull(LiteGidOnlyPlaylistSaveCandidate.fromQualifiedSearchRow(result, "row", "query"))
        assertTrue(gid.endsWith("_2_0"))
        assertNotNull(result.sourceGlobalId)
    }
}
