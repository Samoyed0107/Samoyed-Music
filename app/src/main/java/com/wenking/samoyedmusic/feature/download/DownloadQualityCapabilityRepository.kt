package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError

/** Canonical Song identity and the stable provider content hash used by Download privilege. */
data class DownloadCapabilityQuery(
    val songRef: RemoteCatalogRef?,
    private val contentHash: String,
    val nativeAlbum: ProviderNativeAlbumDownloadIdentity? = null,
    val providerAlbumId: String? = null,
) {
    val providerContentHash: String = contentHash.trim().lowercase()

    init {
        require((songRef != null) xor (nativeAlbum != null))
        require(songRef == null || (songRef.provider == RemoteCatalogProvider.Kugou && songRef.entityKind == RemoteCatalogEntityKind.Song))
        require(providerContentHash.isNotEmpty())
        require(nativeAlbum == null || providerContentHash.matches(Regex("[0-9a-f]{32}")))
    }

    companion object {
        fun fromSong(song: Song): DownloadCapabilityQuery? {
            val ref = RemoteCatalogRef.parseCanonicalId(song.id)
                ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
                ?: return null
            val hash = song.hash?.trim()?.takeIf(String::isNotEmpty) ?: return null
            return DownloadCapabilityQuery(ref, hash, providerAlbumId = song.providerAlbumId)
        }
    }
}

sealed interface DownloadCapabilityResult {
    data class Success(val capabilities: List<DownloadQualityCapability>) : DownloadCapabilityResult
    data class Failure(val error: RemoteDataError) : DownloadCapabilityResult
}

sealed interface DownloadTierCapabilityResult {
    data class Available(val capability: DownloadQualityCapability) : DownloadTierCapabilityResult
    data object Absent : DownloadTierCapabilityResult
    data class Failed(val error: RemoteDataError) : DownloadTierCapabilityResult
}

internal interface ProgressiveDownloadQualityCapabilityRepository : DownloadQualityCapabilityRepository {
    suspend fun queryProgressive(
        request: DownloadCapabilityQuery,
        onTier: suspend (AudioQuality, DownloadTierCapabilityResult) -> Unit,
    ): DownloadCapabilityResult
}

fun interface DownloadQualityCapabilityRepository {
    suspend fun query(request: DownloadCapabilityQuery): DownloadCapabilityResult
}
