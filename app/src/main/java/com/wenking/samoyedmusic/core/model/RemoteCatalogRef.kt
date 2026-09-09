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
}
