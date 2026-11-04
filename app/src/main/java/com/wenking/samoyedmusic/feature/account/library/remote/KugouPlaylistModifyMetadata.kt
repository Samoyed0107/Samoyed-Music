package com.wenking.samoyedmusic.feature.account.library.remote

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult

/**
 * Provider-specific write-preservation truth captured from the same V8 root row/revision as the
 * normalized Account Library snapshot. It is deliberately internal and never exposed to UI.
 */
internal data class KugouPlaylistModifyMetadata(
    val providerListId: String,
    val providerType: Int,
    val currentName: String,
    val sort: Int,
    val tags: String,
    val intro: String,
    val isPrivate: Boolean,
    val isMutual: Boolean,
    val preservationFingerprint: String,
) {
    init {
        require(providerListId.isNotBlank())
        require(currentName.isNotBlank())
    }
}

internal data class KugouAccountPlaylistRenameSnapshot(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val sessionNamespace: KugouSessionNamespace,
    val backend: KugouBackend,
    val library: AccountLibrarySnapshot,
    val metadataByProviderListId: Map<String, KugouPlaylistModifyMetadata>,
) {
    init {
        require(library.accountIdentity == accountIdentity)
        require(library.sessionGeneration == sessionGeneration)
        require(sessionNamespace == KugouSessionNamespace.STANDARD)
        require(backend == KugouBackend.STANDARD)
    }
}

internal interface KugouPlaylistRenameReadRepository {
    suspend fun readPlaylistsForRename(
        context: AuthenticatedRequestContext,
    ): AccountReadResult<KugouAccountPlaylistRenameSnapshot>
}
