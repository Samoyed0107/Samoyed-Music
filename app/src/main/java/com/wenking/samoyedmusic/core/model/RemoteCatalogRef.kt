package com.wenking.samoyedmusic.core.model

import java.nio.charset.StandardCharsets
import java.util.Base64

enum class RemoteCatalogProvider(val namespace: String) {
    Kugou("kugou"),
}

enum class RemoteCatalogEntityKind(val namespace: String) {
    Song("song"),
    Artist("artist"),
    Album("album"),
    Playlist("playlist"),
    Video("video"),
}

/** Provider-native catalog identity before it is projected into an app-facing route-safe ID. */
data class RemoteCatalogRef(
    val provider: RemoteCatalogProvider,
    val entityKind: RemoteCatalogEntityKind,
    val nativeId: String,
) {
    init {
        require(nativeId.isNotBlank()) { "Remote catalog native IDs must be nonblank." }
    }

    fun canonicalId(): String {
        val encodedNativeId = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(nativeId.toByteArray(StandardCharsets.UTF_8))
        return "remote_${provider.namespace}_${entityKind.namespace}_$encodedNativeId"
    }

    companion object {
        fun parseCanonicalId(value: String): RemoteCatalogRef? {
            val parts = value.split('_', limit = 4)
            if (parts.size != 4 || parts[0] != "remote") return null
            val provider = RemoteCatalogProvider.entries.firstOrNull { it.namespace == parts[1] } ?: return null
            val entityKind = RemoteCatalogEntityKind.entries.firstOrNull { it.namespace == parts[2] } ?: return null
            val encodedNativeId = parts[3].takeIf(String::isNotBlank) ?: return null
            val nativeId = runCatching {
                Base64.getUrlDecoder().decode(encodedNativeId).toString(StandardCharsets.UTF_8)
            }.getOrNull()?.takeIf(String::isNotBlank) ?: return null
            val parsed = runCatching { RemoteCatalogRef(provider, entityKind, nativeId) }.getOrNull() ?: return null
            return parsed.takeIf { it.canonicalId() == value }
        }
    }
}
