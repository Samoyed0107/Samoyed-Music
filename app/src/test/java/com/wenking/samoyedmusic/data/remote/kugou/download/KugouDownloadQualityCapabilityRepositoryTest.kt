package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class KugouDownloadQualityCapabilityRepositoryTest {
    @Test fun returnsAcceptedPrivilegeCapabilitiesWithoutSynthesizingTiers() = runBlocking {
        val hash = "0123456789abcdef0123456789abcdef"
        var fetchedHash: String? = null
        val advertised = DownloadQualityCapability(AudioQuality.SuperQuality, hash, DownloadAccess.VipRequired)
        val repo = KugouDownloadQualityCapabilityRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { fetched ->
                fetchedHash = fetched
                RemoteDataResult.Success(KugouDownloadPrivilegeEvidence(
                    renditions = mapOf(AudioQuality.SuperQuality to KugouDownloadRenditionEvidence(
                        capability = advertised,
                        providerPrivilege = KugouDownloadProviderPrivilege(null, null, null, null),
                    )),
                ))
            },
        )
        val result = repo.query(DownloadCapabilityQuery(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-one"),
            hash.uppercase(),
        ))
        assertEquals(hash, fetchedHash)
        assertEquals(DownloadCapabilityResult.Success(listOf(advertised)), result)
    }

    @Test fun privilegeFailureRemainsFailure() = runBlocking {
        val repo = KugouDownloadQualityCapabilityRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Failure(RemoteDataError.Network)
            },
        )
        assertEquals(
            DownloadCapabilityResult.Failure(RemoteDataError.Network),
            repo.query(DownloadCapabilityQuery(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-one"),
                "0123456789abcdef0123456789abcdef",
            )),
        )
    }
}
