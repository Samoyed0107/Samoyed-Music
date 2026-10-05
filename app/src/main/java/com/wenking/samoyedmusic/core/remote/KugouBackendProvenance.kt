package com.wenking.samoyedmusic.core.remote

internal sealed interface KugouBackendProvenance {
    val backendOrNull: KugouBackend?

    data class Known(
        val backend: KugouBackend,
    ) : KugouBackendProvenance {
        override val backendOrNull: KugouBackend = backend
    }

    data object UnknownLegacy : KugouBackendProvenance {
        override val backendOrNull: KugouBackend? = null
    }
}
