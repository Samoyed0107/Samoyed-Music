package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.download.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LiteAlbumDownloadCandidateTest {
    private val album = LiteAlbumId.of(960399)
    private fun fixture(name: String) = requireNotNull(javaClass.classLoader?.getResource("lite-album-real/$name")).readText()

    @Test fun parsedAlbumMembersKeepNativeIdentityAndNeedIndependentStandardPrivilegeVerification() = runBlocking {
        val detail = (KugouLiteAlbumRealResponse.detail(album, 200, fixture("detail.json")) as LiteAlbumParsed.Success).value
        val members = (KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, fixture("songlist.json")) as LiteAlbumParsed.Success).value.members
        assertEquals(11, members.size)
        for (member in members) {
            val candidate = requireNotNull(liteAlbumDownloadCandidate(detail, member))
            assertEquals(album.value, candidate.identity.albumId)
            assertEquals(member.nativeAlbumAudioId, candidate.identity.albumAudioId)
            assertEquals(member.nativeAudioId, candidate.identity.audioId)
            assertEquals((member.hashes.hash128 ?: member.hashes.main).trim(), candidate.candidateHash)
            val notVerified = checkLiteAlbumStandardDownload(candidate, DownloadQualityCapabilityRepository {
                DownloadCapabilityResult.Success(emptyList())
            })
            assertTrue(notVerified is LiteAlbumDownloadCheck.Failure)
            val verified = checkLiteAlbumStandardDownload(candidate, DownloadQualityCapabilityRepository { query ->
                assertNull(query.songRef)
                DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(AudioQuality.Standard, query.providerContentHash, DownloadAccess.Free)))
            }) as LiteAlbumDownloadCheck.Verified
            assertNull(verified.request.songRef)
        }
    }
}
