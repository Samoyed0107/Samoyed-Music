package com.kugouconcept.pad.feature.entitydetail

import com.kugouconcept.pad.core.model.ArtistRef
import com.kugouconcept.pad.core.model.VideoEntity
import com.kugouconcept.pad.core.model.VideoQuality
import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.feature.favorite.FakeFavoritesData
import com.kugouconcept.pad.feature.search.FakeSearchData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistDetailClosureTest {
    @Test
    fun allFourSharedArtistTabsRemainAvailable() {
        assertEquals(
            listOf("歌曲", "专辑", "视频", "详情"),
            ArtistDetailTab.entries.map(ArtistDetailTab::label),
        )
    }

    @Test
    fun detailsUseThreeLineCollapsedContractAndInlineExpandCollapseState() {
        val collapsed = ArtistIntroductionState()
        val expanded = collapsed.toggle(hasIntroduction = true)

        assertEquals(3, ArtistIntroductionCollapsedMaxLines)
        assertFalse(collapsed.isExpanded)
        assertEquals("展开", collapsed.actionLabel)
        assertTrue(expanded.isExpanded)
        assertEquals("收起", expanded.actionLabel)
        assertEquals(collapsed, expanded.toggle(hasIntroduction = true))
        assertEquals(collapsed, collapsed.toggle(hasIntroduction = false))
    }

    @Test
    fun introductionIsOptionalAndDemoBiographyIsDisclosedWithProductCopy() {
        val demo = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        val optional = requireNotNull(FakeEntityDetailCatalog.artist(FakeFavoritesData.artists.first().id))

        assertTrue(!demo.introduction.isNullOrBlank())
        assertEquals("演示内容", demo.introductionDisclosure)
        assertFalse(demo.introductionDisclosure.orEmpty().contains("Fake", ignoreCase = true))
        assertFalse(demo.introductionDisclosure.orEmpty().contains("Mock", ignoreCase = true))
        assertNull(optional.introduction)
        assertNull(optional.introductionDisclosure)
    }

    @Test
    fun videoAlbumAndSearchArtistLinksUseOnlyCanonicalArtistIdsAndOneSharedRoute() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val videoArtist = requireNotNull(video.artistRef)
        val album = requireNotNull(FakeEntityDetailCatalog.album("album-mist-whisper"))
        val albumArtist = requireNotNull(album.artistRef)
        val searchArtist = requireNotNull(
            FakeSearchData.suggestions.first { it.id == "suggestion-artist-jay-chou" }.artistRef,
        )

        listOf(videoArtist, albumArtist, searchArtist).forEach { artistRef ->
            val route = AppDestination.ArtistDetail.routeFor(artistRef.id)
            assertEquals(artistRef.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
            assertEquals(artistRef.id, FakeEntityDetailCatalog.artist(artistRef.id)?.id)
            assertTrue(route.startsWith("artist/"))
        }
    }

    @Test
    fun displayNameAloneNeverCreatesAnArtistLink() {
        val passive = VideoEntity(
            id = "video-passive-artist",
            title = "同名文本不推断身份",
            artist = "林岚",
            album = "单曲",
            durationMs = 1L,
            artworkIdentity = "passive",
            availableQualities = listOf(VideoQuality.P720),
            artistRef = null,
        )
        val sameDisplayWithCanonicalIdentity = ArtistRef(FakeEntityDetailCatalog.ARTIST_LIN_LAN, "林岚")

        assertEquals(sameDisplayWithCanonicalIdentity.name, passive.artist)
        assertNull(passive.artistRef)
    }
}
