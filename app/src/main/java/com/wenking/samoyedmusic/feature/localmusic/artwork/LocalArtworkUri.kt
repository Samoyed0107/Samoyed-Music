package com.wenking.samoyedmusic.feature.localmusic.artwork

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val LOCAL_ARTWORK_AUTHORITY = BuildConfig.APPLICATION_ID + ".artwork"
private val VOLUME = Regex("[A-Za-z0-9_-]{1,80}")

/** A lazy thumbnail location, not evidence that this audio file contains a picture. */
internal fun localEmbeddedArtworkUri(key: MediaStoreAssetKey, revision: Long = 0L): String? {
    if (!VOLUME.matches(key.volumeName) || key.volumeName in setOf("internal", "external")) return null
    return "content://$LOCAL_ARTWORK_AUTHORITY/audio/${key.volumeName}/${key.mediaStoreId}?revision=${revision.coerceAtLeast(0L)}"
}

internal fun localArtworkKey(raw: String): MediaStoreAssetKey? = localArtworkCandidates(raw)?.firstOrNull()

/** Same existing local album group only, at most 16 lazy files; no library scan or network. */
internal fun localAlbumArtworkUri(models: List<String?>): String? {
    models.filterNotNull().firstOrNull { it.toHttpUrlOrNull() != null }?.let { return it }
    val candidates = models.filterNotNull().mapNotNull { model ->
        val key = localArtworkKey(model) ?: return@mapNotNull null
        val revision = URI(model).rawQuery?.substringBefore('&')?.substringAfter("revision=")?.toLongOrNull() ?: 0L
        key to revision
    }.distinctBy { it.first }.take(16)
    val first = candidates.firstOrNull() ?: return null
    val primary = localEmbeddedArtworkUri(first.first, first.second) ?: return null
    if (candidates.size == 1) return primary
    return primary + "&fallback=" + candidates.drop(1).joinToString(",") { (key, revision) ->
        "${key.volumeName}:${key.mediaStoreId}:$revision"
    }
}

internal fun localArtworkCandidates(raw: String): List<MediaStoreAssetKey>? = runCatching {
    if (raw.length > 4096) return null
    val uri = URI(raw)
    if (uri.scheme != "content" || uri.rawAuthority != LOCAL_ARTWORK_AUTHORITY || uri.rawFragment != null ||
        uri.rawQuery?.matches(Regex("revision=[0-9]+(&fallback=[A-Za-z0-9_:-]+(,[A-Za-z0-9_:-]+)*)?")) == false) return null
    val parts = uri.rawPath.split('/')
    if (parts.size != 4 || parts[1] != "audio" || !VOLUME.matches(parts[2]) ||
        parts[2] in setOf("internal", "external") || !parts[3].matches(Regex("0|[1-9][0-9]*"))) return null
    val keys = mutableListOf(MediaStoreAssetKey(parts[2], parts[3].toLong()))
    uri.rawQuery?.substringAfter("&fallback=", "")?.takeIf { it.isNotEmpty() }?.split(',')?.forEach { token ->
        val fields = token.split(':')
        if (fields.size != 3 || !VOLUME.matches(fields[0]) || fields[0] in setOf("internal", "external") ||
            !fields[1].matches(Regex("0|[1-9][0-9]*")) || fields[2].toLongOrNull()?.let { it >= 0L } != true) return null
        keys += MediaStoreAssetKey(fields[0], fields[1].toLong())
    }
    keys.takeIf { it.size <= 16 && it.distinct().size == it.size }
}.getOrNull()
