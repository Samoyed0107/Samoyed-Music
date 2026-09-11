package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.core.model.VideoQuality
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData
import com.wenking.samoyedmusic.feature.search.FakeSearchVideosData
import java.io.File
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
    fun detailsTabUsesTabletTwoColumnCompositionWithResponsiveStackAndTruthfulCopy() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/entitydetail/ArtistDetailScreen.kt").readText()

        assertTrue(source.contains("val twoColumn = maxWidth >= 720.dp"))
        assertTrue(source.contains("BoxWithConstraints(Modifier.weight(0.38f))"))
        assertTrue(source.contains("introduction(Modifier.weight(0.62f))"))
        assertFalse(source.contains("(maxWidth * 0.38f).coerceAtMost"))
        assertTrue(source.contains("horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xl)"))
        assertTrue(source.contains("verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg)"))
        assertTrue(source.contains("artworkUrl = detail.artworkUrl"))
        assertTrue(source.contains("introduction = detail.introduction"))
        assertTrue(source.contains("text = availableIntroduction ?: \"暂无歌手介绍\""))
    }

    @Test
    fun introductionIsOptionalAndDemoBiographyIsDisclosedWithProductCopy() {
        val demo = requireNotNull(FakeEntityDetailCatalog.artist(FakeEntityDetailCatalog.ARTIST_LIN_LAN))
        val acceptanceArtist = requireNotNull(FakeEntityDetailCatalog.artist(FakeFavoritesData.artists.first().id))
        val optional = demo.copy(id = "optional-introduction", introduction = null, introductionDisclosure = null)

        assertTrue(!demo.introduction.isNullOrBlank())
        assertEquals("演示内容", demo.introductionDisclosure)
        assertFalse(demo.introductionDisclosure.orEmpty().contains("Fake", ignoreCase = true))
        assertFalse(demo.introductionDisclosure.orEmpty().contains("Mock", ignoreCase = true))
        assertTrue(!acceptanceArtist.introduction.isNullOrBlank())
        assertEquals("演示内容", acceptanceArtist.introductionDisclosure)
        assertNull(optional.introduction)
        assertNull(optional.introductionDisclosure)
    }

    @Test
    fun acceptanceArtistCopyIsHonestLongFormAndContainsNoImplementationWording() {
        val artists = listOf(
            requireNotNull(FakeEntityDetailCatalog.artist("artist-yan-he")),
            requireNotNull(FakeEntityDetailCatalog.artist("artist-luo-tianyi")),
        )

        artists.forEach { artist ->
            val introduction = requireNotNull(artist.introduction)
            val visibleCopy = buildString {
                append(artist.descriptor)
                append(' ')
                append(artist.songs.joinToString(" ") { it.title })
                append(' ')
                append(introduction)
            }
            assertEquals("虚拟歌手", artist.descriptor)
            assertEquals("演示曲目", artist.songs.single().title)
            assertEquals("演示内容", artist.introductionDisclosure)
            assertTrue(introduction.length > 80)
            assertTrue(introduction.contains("不代表真实人物经历、履历或官方资料"))
            listOf("Stage1", "Stage 1", "Fake", "Mock", "用于验证", "测试状态", "调试")
                .forEach { forbidden -> assertFalse(forbidden, visibleCopy.contains(forbidden, ignoreCase = true)) }
        }
    }

    @Test
    fun videoAndAlbumArtistLinksUseOnlyCanonicalArtistIdsAndOneSharedRoute() {
        val video = requireNotNull(FakeEntityDetailCatalog.video(FakeEntityDetailCatalog.VIDEO_NIGHT_TRAVEL))
        val videoArtist = requireNotNull(video.artistRef)
        val album = requireNotNull(FakeEntityDetailCatalog.album("album-mist-whisper"))
        val albumArtist = requireNotNull(album.artistRef)

        listOf(videoArtist, albumArtist).forEach { artistRef ->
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
        )
        val sameDisplayWithCanonicalIdentity = ArtistRef(FakeEntityDetailCatalog.ARTIST_LIN_LAN, "林岚")

        assertEquals(sameDisplayWithCanonicalIdentity.name, passive.artist)
        assertTrue(passive.artistRefs.isEmpty())
        assertNull(passive.artistRef)
    }

    @Test
    fun videoArtistIdentitySupportsZeroOneAndMultipleWithoutNameGuessing() {
        val zero = VideoEntity("v0", "零", "未解析文本", "单曲", 1L, "v0", availableQualities = emptyList())
        val one = FakeEntityDetailCatalog.nightTravel
        val multiple = requireNotNull(FakeEntityDetailCatalog.video("recent-video-god-syndrome"))

        assertTrue(zero.artistRefs.isEmpty())
        assertEquals(listOf(FakeEntityDetailCatalog.ARTIST_LIN_LAN), one.artistRefs.map(ArtistRef::id))
        assertEquals(listOf("artist-yan-he", "artist-luo-tianyi"), multiple.artistRefs.map(ArtistRef::id))
        assertEquals("言和、洛天依", multiple.artist)
        multiple.artistRefs.forEach { artistRef ->
            val detail = requireNotNull(FakeEntityDetailCatalog.artist(artistRef.id))
            assertTrue(!detail.introduction.isNullOrBlank())
            assertEquals("演示内容", detail.introductionDisclosure)
        }
    }

    @Test
    fun localAndDownloadVideosPropagateOnlyExplicitCanonicalArtistRefs() {
        val localMappedSong = requireNotNull(FakeLocalDownloadData.localTracks.first().kugouSongMapping)
        val downloadMappedSong = FakeLocalDownloadData.downloadedTracks.first().song
        val localVideo = requireNotNull(FakeEntityDetailCatalog.videoForSong(localMappedSong.id))
        val downloadVideo = requireNotNull(FakeEntityDetailCatalog.videoForSong(downloadMappedSong.id))

        assertEquals(listOf(requireNotNull(localMappedSong.artistRef)), localVideo.artistRefs)
        assertEquals(listOf(requireNotNull(downloadMappedSong.artistRef)), downloadVideo.artistRefs)
        (localVideo.artistRefs + downloadVideo.artistRefs).forEach { artistRef ->
            val route = AppDestination.ArtistDetail.routeFor(artistRef.id)
            assertEquals(artistRef.id, AppDestination.ArtistDetail.artistIdFromRoute(route))
            assertEquals(artistRef.id, FakeEntityDetailCatalog.artist(artistRef.id)?.id)
        }

        val sameNameWithoutMapping = FakeLocalDownloadData.localTracks.first().copy(
            id = "same-display-name-without-canonical-mapping",
            kugouSongMapping = null,
        )
        assertEquals(localMappedSong.artist, sameNameWithoutMapping.artist)
        assertNull(FakeEntityDetailCatalog.videoForSong(sameNameWithoutMapping.asPlaybackSong().id))
    }

    @Test
    fun favoriteRecentAndSearchVideosRetainCanonicalRefsWhileUnresolvedNamesStayPassive() {
        val favorite = FakeFavoritesData.videos.first { it.artistRefs.isNotEmpty() }
        val recent = FakeRecentPlaybackData.videoEntries.first { it.artistRefs.size > 1 }
        val search = FakeSearchVideosData.resolve("where i stand").first { it.artistRefs.isNotEmpty() }
        val unresolved = FakeFavoritesData.videos.first { it.artistRefs.isEmpty() }

        (favorite.artistRefs + recent.artistRefs + search.artistRefs).forEach { artistRef ->
            assertEquals(artistRef.id, FakeEntityDetailCatalog.artist(artistRef.id)?.id)
            assertTrue(AppDestination.ArtistDetail.routeFor(artistRef.id).startsWith("artist/"))
        }
        assertTrue(unresolved.artist.isNotBlank())
        assertTrue(unresolved.artistRefs.isEmpty())
        assertNull(unresolved.artistRef)
    }
}
