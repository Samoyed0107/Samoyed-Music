package com.wenking.samoyedmusic.feature.account.purchased

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchasedAlbumMembershipVerifierTest {
    @Test
    fun exactAlbumChildMembershipPasses_nonMemberFails_andProviderHashDifferenceDoesNotOvergate() = runBlocking {
        val exact = verifier(songPage(albumAudioId = 22, hash = STD)).verify(album(), probe())
        assertTrue(exact is PurchasedAlbumMembershipResult.Current)

        val nonMember = verifier(songPage(albumAudioId = 23, hash = STD)).verify(album(), probe())
        assertTrue(nonMember is PurchasedAlbumMembershipResult.NotMember)

        val hashConflict = verifier(songPage(albumAudioId = 22, hash = OTHER)).verify(album(), probe())
        assertTrue(hashConflict is PurchasedAlbumMembershipResult.Current)
    }

    private fun verifier(body: String) = KugouPurchasedAlbumMembershipVerifier(
        execute = { RemoteDataResult.Success(KugouHttpResponse(200, body)) },
        contextSeed = { "purchased-album-membership-test" },
        pageSize = 100,
        maxPages = 2,
    )

    private fun album(): PurchasedAlbumRecord {
        val authority = PurchasedAuthority(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "101"),
            sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
            sessionNamespace = KugouSessionNamespace.STANDARD,
        )
        return PurchasedAlbumRecord(
            providerGoodsId = "album-good-44",
            identity = PurchasedAlbumIdentity(
                providerCatalogRef = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Album,
                    "44",
                ),
                albumId = 44,
            ),
            accountIdentity = authority.accountIdentity,
            sessionGeneration = authority.sessionGeneration,
            backendNamespace = authority.sessionNamespace,
            title = "Album",
            artist = "Artist",
            artworkUri = null,
        )
    }

    private fun probe() = PurchasedPlaybackProbe(
        albumAudioId = 22,
        albumId = 44,
        baseHash = STD,
        renditionQuality = AudioQuality.Standard,
        renditionHash = STD,
    )

    private fun songPage(albumAudioId: Long, hash: String): String = """
        {
          "status": 1,
          "error_code": 0,
          "total": 1,
          "data": {
            "total": 1,
            "songs": [{
              "base": {
                "album_id": 44,
                "audio_id": 33,
                "album_audio_id": $albumAudioId,
                "audio_name": "Song",
                "author_name": "Artist"
              },
              "audio_info": {
                "hash": "$hash",
                "hash_128": "$hash"
              }
            }]
          }
        }
    """.trimIndent()

    private companion object {
        const val STD = "11111111111111111111111111111111"
        const val OTHER = "22222222222222222222222222222222"
    }
}
