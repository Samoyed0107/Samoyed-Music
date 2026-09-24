package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError

/** Canonical Song identity and the stable provider content hash used by Download privilege. */
data class DownloadCapabilityQuery(
    val songRef: RemoteCatalogRef,
    private val contentHash: String,
) {
    val providerContentHash: String = contentHash.trim().lowercase()

    init {
        require(songRef.provider == RemoteCatalogProvider.Kugou && songRef.entityKind == RemoteCatalogEntityKind.Song)
        require(providerContentHash.isNotEmpty())
    }

    companion object {
        fun fromSong(song: Song): DownloadCapabilityQuery? {
            val ref = RemoteCatalogRef.parseCanonicalId(song.id)
                ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
                ?: return null
            val hash = song.hash?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return DownloadCapabilityQuery(ref, hash)
        }
    }
}

sealed interface DownloadCapabilityResult {
    data class Success(val capabilities: List<DownloadQualityCapability>) : DownloadCapabilityResult
    data class Failure(val error: RemoteDataError) : DownloadCapabilityResult
}

fun interface DownloadQualityCapabilityRepository {
    suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult
}
