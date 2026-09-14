package com.wenking.samoyedmusic.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoCoreTest {
    @Test
    fun videoAndSongIdentityAreDisjointForTheSameOpaqueProviderId() {
        val opaqueProviderId = "00177/video_中文"
        val videoRef = ref(RemoteCatalogEntityKind.Video, opaqueProviderId)
        val songRef = ref(RemoteCatalogEntityKind.Song, opaqueProviderId)
        val video = video(videoRef)

        assertEquals(opaqueProviderId, video.providerVideoId)
        assertEquals(videoRef.canonicalId(), video.id)
        assertNotEquals(songRef.canonicalId(), video.id)
    }

    @Test
    fun zeroOneAndManyRelationsHaveFrozenPrimaryProjectionSemantics() {
        val songRef = ref(RemoteCatalogEntityKind.Song, "song-1")
        val first = relation(songRef, "video-first", providerOrder = 0)
        val second = relation(songRef, "video-second", providerOrder = 1)

        assertNull(selectPrimaryVideoRef(emptyList()))
        assertEquals(first.videoRef, selectPrimaryVideoRef(listOf(first)))
        assertEquals(first.videoRef, selectPrimaryVideoRef(listOf(first, second)))
    }

    @Test
    fun exactlyOneRecommendedRelationWinsWithoutChangingRelationIdentity() {
        val songRef = ref(RemoteCatalogEntityKind.Song, "song-2")
        val first = relation(songRef, "video-first", isRecommend = false, providerOrder = 0)
        val recommended = relation(songRef, "video-second", isRecommend = true, providerOrder = 1)
        val metadataChanged = recommended.copy(isRecommend = false, providerOrder = 99)

        assertEquals(recommended.identity, metadataChanged.identity)
        assertEquals(recommended.videoRef, selectPrimaryVideoRef(listOf(first, recommended)))
    }

    @Test
    fun trustedHintWinsWhenRecommendationIsNotUnique() {
        val songRef = ref(RemoteCatalogEntityKind.Song, "song-3")
        val first = relation(songRef, "video-first", isRecommend = true, providerOrder = 0)
        val hinted = relation(songRef, "video-hinted", isRecommend = true, providerOrder = 1)
        val relations = listOf(first, hinted)

        assertEquals(
            hinted.videoRef,
            selectPrimaryVideoRef(relations, trustedMvdataVideoIdHint = "video-hinted"),
        )
        assertEquals(relations, listOf(first, hinted))
    }

    @Test
    fun unmatchedHintFallsBackToProviderOrder() {
        val songRef = ref(RemoteCatalogEntityKind.Song, "song-4")
        val later = relation(songRef, "video-later", providerOrder = 7)
        val first = relation(songRef, "video-first", providerOrder = 2)

        assertEquals(
            first.videoRef,
            selectPrimaryVideoRef(listOf(later, first), trustedMvdataVideoIdHint = "not-in-set"),
        )
        assertEquals(7, later.providerOrder)
        assertEquals(2, first.providerOrder)
    }

    @Test
    fun canonicalVideoIdIsOnlyTheFinalTieBreakWhenProviderOrderIsUnavailable() {
        val songRef = ref(RemoteCatalogEntityKind.Song, "song-5")
        val zVideo = relation(songRef, "z-video")
        val aVideo = relation(songRef, "a-video")

        val selected = selectPrimaryVideoRef(listOf(zVideo, aVideo))

        assertEquals(
            listOf(zVideo.videoRef, aVideo.videoRef).minBy(RemoteCatalogRef::canonicalId),
            selected,
        )
    }

    @Test
    fun renditionHashAndContainerNeverBecomeVideoOrCodecIdentity() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-6")
        val rendition = VideoRendition(
            videoRef = videoRef,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "H264",
            providerTier = "provider-original-tier",
            width = 1920,
            height = 1080,
            bitrate = 4_200_000L,
            filesize = 87_000_000L,
            providerHash = "RENDITION_HASH_ONLY",
            containerFamily = "MKV",
        )

        assertEquals(videoRef, rendition.videoRef)
        assertEquals("H264", rendition.codecFamily)
        assertEquals("MKV", rendition.containerFamily)
        assertNotEquals(rendition.providerHash, videoRef.nativeId)
        assertNotEquals(rendition.providerHash, videoRef.canonicalId())
    }

    @Test
    fun incompleteRenditionAllowsUnknownStringMetadataWithoutChangingVideoIdentity() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-incomplete")
        val rendition = rendition(videoRef)

        assertNull(rendition.codecFamily)
        assertNull(rendition.providerTier)
        assertNull(rendition.providerHash)
        assertEquals(videoRef, rendition.videoRef)
        assertEquals(videoRef.canonicalId(), rendition.videoRef.canonicalId())
    }

    @Test
    fun blankOptionalRenditionStringMetadataIsRejectedWhenPresent() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-blank-metadata")

        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, codecFamily = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, providerTier = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, providerHash = "\t")
        }
    }

    @Test
    fun zeroNumericProviderMetadataIsRepresentableWithoutInventingUnknowns() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-zero-metadata")
        val rendition = rendition(
            videoRef = videoRef,
            width = 0,
            height = 0,
            bitrate = 0L,
            filesize = 0L,
        )

        assertEquals(0, rendition.width)
        assertEquals(0, rendition.height)
        assertEquals(0L, rendition.bitrate)
        assertEquals(0L, rendition.filesize)
    }

    @Test
    fun negativeDimensionsAreRejectedIndependently() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-negative-dimensions")

        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, width = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, height = -1)
        }
    }

    @Test
    fun negativeBitrateAndFilesizeAreRejectedIndependently() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-negative-size")

        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, bitrate = -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            rendition(videoRef, filesize = -1L)
        }
    }

    @Test
    fun artistIdsAreCanonicalWhileNamesRemainDisplayMetadata() {
        val videoRef = ref(RemoteCatalogEntityKind.Video, "video-7")
        val artistOne = artistRef("artist-1", "First Name")
        val artistTwo = artistRef("artist-2", "Second Name")
        val withCanonicalArtists = video(
            videoRef = videoRef,
            title = "Original title",
            artistRefs = listOf(artistOne, artistTwo),
            artistDisplayNames = listOf("Unlinked display name"),
        )
        val metadataChanged = video(
            videoRef = videoRef,
            title = "Different title",
            artistDisplayNames = listOf("Different unlinked name"),
        )

        assertEquals(listOf(artistOne, artistTwo), withCanonicalArtists.artistRefs)
        assertEquals(videoRef.canonicalId(), withCanonicalArtists.id)
        assertEquals(withCanonicalArtists.id, metadataChanged.id)
        assertSame(videoRef, withCanonicalArtists.remoteRef)
    }

    @Test
    fun noncanonicalArtistDisplayTextCannotCreateArtistIdentity() {
        val invalidArtistRef = ArtistRef(id = "artist-from-name", name = "Display only")

        assertThrows(IllegalArgumentException::class.java) {
            video(
                videoRef = ref(RemoteCatalogEntityKind.Video, "video-8"),
                artistRefs = listOf(invalidArtistRef),
            )
        }
    }

    private fun ref(kind: RemoteCatalogEntityKind, nativeId: String) = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = kind,
        nativeId = nativeId,
    )

    private fun artistRef(nativeId: String, name: String): ArtistRef {
        val ref = ref(RemoteCatalogEntityKind.Artist, nativeId)
        return ArtistRef(id = ref.canonicalId(), name = name)
    }

    private fun video(
        videoRef: RemoteCatalogRef,
        title: String = "Display title",
        artistRefs: List<ArtistRef> = emptyList(),
        artistDisplayNames: List<String> = emptyList(),
    ) = Video(
        remoteRef = videoRef,
        title = title,
        durationMs = 123_000L,
        artistRefs = artistRefs,
        artistDisplayNames = artistDisplayNames,
    )

    private fun rendition(
        videoRef: RemoteCatalogRef,
        codecFamily: String? = null,
        providerTier: String? = null,
        width: Int? = null,
        height: Int? = null,
        bitrate: Long? = null,
        filesize: Long? = null,
        providerHash: String? = null,
        containerFamily: String? = null,
    ) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = codecFamily,
        providerTier = providerTier,
        width = width,
        height = height,
        bitrate = bitrate,
        filesize = filesize,
        providerHash = providerHash,
        containerFamily = containerFamily,
    )

    private fun relation(
        songRef: RemoteCatalogRef,
        videoNativeId: String,
        isRecommend: Boolean? = null,
        providerOrder: Int? = null,
    ) = SongVideoRelation(
        songRef = songRef,
        videoRef = ref(RemoteCatalogEntityKind.Video, videoNativeId),
        isRecommend = isRecommend,
        providerOrder = providerOrder,
    )
}
