package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState

/** R51 fail-closed guard. Lite account-private composition remains explicitly outside R51. */
internal fun accountPrivateAuthorityAvailable(selectedBackend: KugouBackend): Boolean =
    selectedBackend == KugouBackend.STANDARD

internal fun <T> accountPrivateAuthorityOrNull(
    selectedBackend: KugouBackend,
    standardAuthority: T?,
): T? = if (accountPrivateAuthorityAvailable(selectedBackend)) standardAuthority else null

internal fun accountPrivateSessionProjection(
    selectedBackend: KugouBackend,
    standardSessionState: AccountSessionState,
): AccountSessionState = if (accountPrivateAuthorityAvailable(selectedBackend)) {
    standardSessionState
} else {
    AccountSessionState.LoggedOut
}
