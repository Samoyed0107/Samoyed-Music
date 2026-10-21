package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend

/** R52 fail-closed provider guard. Authentication truth is projected separately from provider admission. */
internal fun accountPrivateAuthorityAvailable(selectedBackend: KugouBackend): Boolean =
    selectedBackend == KugouBackend.STANDARD

internal fun <T> accountPrivateAuthorityOrNull(
    selectedBackend: KugouBackend,
    standardAuthority: T?,
): T? = if (accountPrivateAuthorityAvailable(selectedBackend)) standardAuthority else null
