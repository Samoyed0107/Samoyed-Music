package com.wenking.samoyedmusic.feature.account.auth

/**
 * Stable identity for private read caches. The request executor is deliberately excluded: its
 * currentness is represented by the session generation, while the device and namespace keep
 * otherwise-similar Standard/Lite or restored request contexts isolated.
 */
internal data class PrivateDataAuthority(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val provider: AccountProvider,
    val deviceContext: AuthenticatedDeviceContext,
    val sessionNamespace: KugouSessionNamespace,
)

internal fun AuthenticatedRequestContext.privateDataAuthority(): PrivateDataAuthority =
    PrivateDataAuthority(
        accountIdentity = accountIdentity,
        sessionGeneration = sessionGeneration,
        provider = provider,
        deviceContext = deviceContext,
        sessionNamespace = sessionNamespace,
    )
