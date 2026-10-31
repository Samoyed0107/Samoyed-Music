package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend

/** R52 fail-closed provider guard. Authentication truth is projected separately from provider admission. */
internal fun accountPrivateAuthorityAvailable(selectedBackend: KugouBackend): Boolean =
    selectedBackend == KugouBackend.STANDARD

internal fun <T> accountPrivateAuthorityOrNull(
    selectedBackend: KugouBackend,
    standardAuthority: T?,
): T? = if (accountPrivateAuthorityAvailable(selectedBackend)) standardAuthority else null

/**
 * R53 read-only Profile admission. The broader private authority intentionally remains
 * Standard-only so this cannot widen writes, rank, cloud, Favorites, or playlist access.
 */
internal fun <T> accountProfileReadAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: T?,
): T? = when (selectedBackend) {
    KugouBackend.STANDARD,
    KugouBackend.LITE,
    -> selectedAuthority
}

/**
 * R53-C read-only account-collection admission. The broader private authority intentionally
 * remains Standard-only so Lite Favorites/playlist reads cannot widen write, Cloud, or Rank.
 */
internal fun <T> accountCollectionReadAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: T?,
): T? = when (selectedBackend) {
    KugouBackend.STANDARD,
    KugouBackend.LITE,
    -> selectedAuthority
}

/**
 * Listening-Rank-only read admission. This deliberately does not widen
 * [accountPrivateAuthorityAvailable]; Cloud and broad private writes remain Standard-only.
 */
internal fun accountListeningRankReadAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val authority = selectedAuthority ?: return null
    val expectedNamespace = KugouSessionNamespace.fromBackend(selectedBackend)
    return authority.takeIf {
        it.sessionNamespace == expectedNamespace &&
            it.sessionGeneration.namespace == expectedNamespace
    }
}

/**
 * Cloud-read-only authority seam. Broad private authority intentionally remains Standard-only.
 */
internal fun accountCloudReadAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val authority = selectedAuthority ?: return null
    val expectedNamespace = KugouSessionNamespace.fromBackend(selectedBackend)
    return authority.takeIf {
        it.sessionNamespace == expectedNamespace &&
            it.sessionGeneration.namespace == expectedNamespace
    }
}

/**
 * Cloud-write-only authority seam. Upload/Delete have independent Standard/Lite provider
 * policies; widening this seam must not widen Favorites, playlist, or other private writes.
 */
internal fun accountCloudWriteAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val authority = selectedAuthority ?: return null
    val expectedNamespace = KugouSessionNamespace.fromBackend(selectedBackend)
    return authority.takeIf {
        it.sessionNamespace == expectedNamespace &&
            it.sessionGeneration.namespace == expectedNamespace
    }
}
