package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend

/**
 * Purpose-level Lite collection write identities.
 *
 * These are deliberately separate from broad private authority. Production keeps every operation
 * gated until the corresponding Provider contract is independently live-accepted.
 */
internal enum class LiteAccountCollectionWriteOperation(
    val purpose: AuthenticatedRequestPurpose,
    val endpoint: String,
) {
    CreateOwned(
        AuthenticatedRequestPurpose("lite-account-write-create-owned"),
        "/cloudlist.service/v5/add_list",
    ),
    SavePlaylist(
        AuthenticatedRequestPurpose("lite-account-write-save-playlist"),
        "/cloudlist.service/v5/add_list",
    ),
    ;

    companion object {
        fun from(purpose: AuthenticatedRequestPurpose, endpoint: String): LiteAccountCollectionWriteOperation? =
            entries.singleOrNull { it.purpose == purpose && it.endpoint == endpoint }
    }
}

internal data class LiteAccountCollectionWriteAdmission(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val purpose: AuthenticatedRequestPurpose,
    val endpoint: String,
)

internal data class LiteAccountCollectionWriteProviderGate(
    val liveAcceptedOperations: Set<LiteAccountCollectionWriteOperation>,
) {
    companion object {
        /** No Lite account collection mutation has current Provider live acceptance yet. */
        val PRODUCTION = LiteAccountCollectionWriteProviderGate(emptySet())
    }
}

internal fun accountLiteCollectionWriteAuthorityOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: AuthenticatedRequestContext?,
    admission: LiteAccountCollectionWriteAdmission,
    providerGate: LiteAccountCollectionWriteProviderGate = LiteAccountCollectionWriteProviderGate.PRODUCTION,
): AuthenticatedRequestContext? {
    if (selectedBackend != KugouBackend.LITE) return null
    val authority = selectedAuthority ?: return null
    if (
        authority.provider != AccountProvider.KUGOU ||
        authority.sessionNamespace != KugouSessionNamespace.LITE ||
        authority.sessionGeneration.namespace != KugouSessionNamespace.LITE ||
        authority.accountIdentity != admission.accountIdentity ||
        authority.sessionGeneration != admission.sessionGeneration
    ) {
        return null
    }
    val operation = LiteAccountCollectionWriteOperation.from(admission.purpose, admission.endpoint) ?: return null
    if (operation !in providerGate.liveAcceptedOperations) return null
    return authority
}
