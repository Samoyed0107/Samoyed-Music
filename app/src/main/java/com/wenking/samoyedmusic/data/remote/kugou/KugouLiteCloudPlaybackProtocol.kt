package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef

/**
 * Concept/Lite Cloud source request keeps the Cloud-native locator contract while binding the
 * logical request to Lite authority. The authenticated policy owns account/device proof.
 */
internal fun liteCloudPlaybackRequest(ref: CloudPlaybackSourceRef): AuthenticatedRequest = AuthenticatedRequest(
    backend = KugouBackend.LITE,
    purpose = CLOUD_SOURCE_RESOLVE_PURPOSE,
    endpoint = CLOUD_SOURCE_RESOLVE_URL,
    query = linkedMapOf(
        "hash" to ref.providerHash.lowercase(),
        "ssa_flag" to "is_fromtrack",
        "version" to "20102",
        "ssl" to "1",
        "album_audio_id" to (ref.albumAudioId ?: "0"),
        "pid" to "20026",
        "audio_id" to (ref.audioId ?: "0"),
        "kv_id" to "2",
        "key" to signCloudKey(ref.providerHash),
        "bucket" to "musicclound",
        "name" to (ref.fileName ?: ""),
        "with_res_tag" to "0",
    ),
)
