package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent R2 contract probes. Expected rejection intentionally exposes candidate defects. */
class KugouLiteDownloadD1R2IdentityCounterexampleTest {
    @Test
    fun highTierHydrationMustRejectCanonicalBaseHashConflict() = runBlocking {
        val admission = authority(identityBaseHash = OTHER).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("Conflicting canonical base hash must reject; actual=$admission", admission is LiteDownloadAdmission.Rejected)
    }

    @Test
    fun highTierSourceMustRejectCanonicalStandardHashConflict() = runBlocking {
        val admission = authority(sourceBaseHash = OTHER).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("Conflicting source std_hash must reject; actual=$admission", admission is LiteDownloadAdmission.Rejected)
    }

    private fun authority(
        identityBaseHash: String = STD,
        sourceBaseHash: String = STD,
    ): KugouLiteDownloadAuthority {
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            executor = AuthenticatedRequestExecutor { request ->
                val body = when (request.purpose) {
                    LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> """
                        {"status":1,"error_code":0,"data":[{"quality":"320","level":4,"hash":"$HQ",
                        "status":1,"privilege":0,"fail_process":0,"pay_type":0,"album_audio_id":222}]}
                    """.trimIndent()
                    LITE_VIP_IDENTITY_PURPOSE -> """
                        {"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},
                        "audio_info":{"hash":"$identityBaseHash","hash_320":"$HQ"}}]}
                    """.trimIndent()
                    LITE_DOWNLOAD_SOURCE_PURPOSE -> """
                        {"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/d1.mp3"],
                        "hash":"$HQ","std_hash":"$sourceBaseHash","extName":"mp3","q":"320",
                        "timeLength":210,"bitRate":320000,"fileSize":123456}
                    """.trimIndent()
                    else -> error("Unexpected request purpose ${request.purpose}")
                }
                AuthenticatedResponse(200, body)
            },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        return KugouLiteDownloadAuthority(
            availability = { ProductionMediaAuthAvailability.Available(context) },
            isCurrent = { it == context },
        )
    }

    private fun song() = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001").canonicalId(),
        hash = STD,
        title = "Independent R2 canonical identity fixture",
        artist = "Fixture Artist",
        album = "Fixture Album",
        artworkUrl = null,
        durationMs = 210_000,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
        providerAlbumId = "444",
    )

    private companion object {
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val OTHER = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    }
}
