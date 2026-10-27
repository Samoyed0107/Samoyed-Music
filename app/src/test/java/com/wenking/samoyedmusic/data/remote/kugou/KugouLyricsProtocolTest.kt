package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class KugouLyricsProtocolTest {
    private val context = KugouAnonymousContext(mid = FIXED_MID)
    private val songRef = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = RemoteCatalogEntityKind.Song,
        nativeId = "32054655",
    )

    @Test
    fun search_usesExplicitLookupEvidenceAndAndroidSignature() {
        val request = KugouLyricsSearchRequestFactory(context) { FIXED_TIME }
            .create(
                LyricsLookupEvidence(
                    canonicalSongRef = songRef,
                    providerAlbumAudioId = null,
                    hash = FIXED_HASH,
                    durationMs = 252_000L,
                    keyword = "Artist - Track",
                ),
            )

        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("lyrics.kugou.com", request.url.host)
        assertEquals("/v1/search", request.url.encodedPath)
        assertEquals("0", request.url.queryParameter("album_audio_id"))
        assertEquals(FIXED_HASH, request.url.queryParameter("hash"))
        assertEquals("252000", request.url.queryParameter("duration"))
        assertEquals("Artist - Track", request.url.queryParameter("keyword"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertFalse("title" in request.url.queryParameterNames)
        assertFalse("artist" in request.url.queryParameterNames)
        assertSignatureIsValid(request.url.queryParameterNames.associateWith { name ->
            requireNotNull(request.url.queryParameter(name))
        })
    }

    @Test
    fun search_keywordOnlyAndExplicitAlbumAudioIdDoNotRequireCanonicalOrDurationEvidence() {
        val request = KugouLyricsSearchRequestFactory(context) { FIXED_TIME }
            .create(
                LyricsLookupEvidence(
                    canonicalSongRef = null,
                    providerAlbumAudioId = "222",
                    hash = null,
                    durationMs = null,
                    keyword = "Artist - Sparse",
                ),
            )

        assertEquals("222", request.url.queryParameter("album_audio_id"))
        assertEquals("", request.url.queryParameter("hash"))
        assertEquals("0", request.url.queryParameter("duration"))
        assertEquals("Artist - Sparse", request.url.queryParameter("keyword"))
        assertSignatureIsValid(request.url.queryParameterNames.associateWith { name ->
            requireNotNull(request.url.queryParameter(name))
        })
    }

    @Test
    fun download_usesProviderCandidateCredentialsAndRequiredKrcParameters() {
        val request = KugouLyricsDownloadRequestFactory(context) { FIXED_TIME }
            .create(lyricId = "123456", accessKey = "candidate-access-key")

        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("lyrics.kugou.com", request.url.host)
        assertEquals("/download", request.url.encodedPath)
        assertEquals("123456", request.url.queryParameter("id"))
        assertEquals("candidate-access-key", request.url.queryParameter("accesskey"))
        assertEquals("krc", request.url.queryParameter("fmt"))
        assertEquals("mobi", request.url.queryParameter("client"))
        assertEquals("1", request.url.queryParameter("ver"))
        assertEquals("utf8", request.url.queryParameter("charset"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertFalse("token" in request.url.queryParameterNames)
        assertEquals(null, request.header("token"))
        assertSignatureIsValid(request.url.queryParameterNames.associateWith { name ->
            requireNotNull(request.url.queryParameter(name))
        })
    }

    @Test
    fun lyricsTransportIsAnonymousSoAccountSessionIsNotPartOfRequestCurrentness() {
        val search = KugouLyricsSearchRequestFactory(context) { FIXED_TIME }.create(
            LyricsLookupEvidence(
                canonicalSongRef = songRef,
                providerAlbumAudioId = "222",
                hash = FIXED_HASH,
                durationMs = 252_000L,
                keyword = "Artist - Track",
                backend = KugouBackend.LITE,
            ),
        )
        val download = KugouLyricsDownloadRequestFactory(context) { FIXED_TIME }
            .create("123456", "candidate-access-key", backend = KugouBackend.LITE)

        listOf(search, download).forEach { request ->
            assertEquals("0", request.url.queryParameter("userid"))
            assertFalse("token" in request.url.queryParameterNames)
            assertEquals(null, request.header("token"))
        }
    }

    @Test
    fun liteSearchAndDownloadUseLiteRequestProfile() {
        val evidence = LyricsLookupEvidence(
            canonicalSongRef = songRef,
            providerAlbumAudioId = "222",
            hash = FIXED_HASH,
            durationMs = 252_000L,
            keyword = "Artist - Track",
            backend = KugouBackend.LITE,
        )
        val search = KugouLyricsSearchRequestFactory(context) { FIXED_TIME }.create(evidence)
        assertEquals("3116", search.url.queryParameter("appid"))
        assertEquals("11520", search.url.queryParameter("clientver"))
        val searchParameters = search.url.queryParameterNames.associateWith { name ->
            requireNotNull(search.url.queryParameter(name))
        }
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(searchParameters.filterKeys { it != "signature" }),
            searchParameters["signature"],
        )

        val download = KugouLyricsDownloadRequestFactory(context) { FIXED_TIME }
            .create("123456", "candidate-access-key", backend = KugouBackend.LITE)
        assertEquals("3116", download.url.queryParameter("appid"))
        assertEquals("11520", download.url.queryParameter("clientver"))
        val downloadParameters = download.url.queryParameterNames.associateWith { name ->
            requireNotNull(download.url.queryParameter(name))
        }
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(downloadParameters.filterKeys { it != "signature" }),
            downloadParameters["signature"],
        )
    }

    private fun assertSignatureIsValid(parameters: Map<String, String>) {
        val unsigned = parameters.filterKeys { it != "signature" }
        assertEquals(parameters["signature"], KugouRequestSigner.sign(unsigned))
    }

    private companion object {
        const val FIXED_MID = "0123456789abcdef0123456789abcdef"
        const val FIXED_HASH = "766877b5ad9e46ffcb142dbbef20cf85"
        const val FIXED_TIME = 1_789_000_000L
    }
}
