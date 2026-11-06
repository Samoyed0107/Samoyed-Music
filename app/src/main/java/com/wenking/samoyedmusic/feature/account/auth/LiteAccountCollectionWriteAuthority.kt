package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.remote.KugouBackend

internal enum class LiteAccountCollectionWriteOperation(
    val purpose: AuthenticatedRequestPurpose,
) {
    CreateOwned(AuthenticatedRequestPurpose("lite-account-write-create-owned")),
    SavePlaylist(AuthenticatedRequestPurpose("lite-account-write-save-playlist")),
    CollectAlbum(AuthenticatedRequestPurpose("lite-account-write-collect-album-v4")),
    UncollectAlbum(AuthenticatedRequestPurpose("lite-account-write-uncollect-album-v3")),
    DeleteOwned(AuthenticatedRequestPurpose("lite-account-write-delete-owned")),
    UnsavePlaylist(AuthenticatedRequestPurpose("lite-account-write-unsave-playlist")),
    AddSongs(AuthenticatedRequestPurpose("lite-account-write-add-songs-v4")),
    DeleteSongs(AuthenticatedRequestPurpose("lite-account-write-delete-songs-v4")),
}

internal data class LiteAccountCollectionWriteContract(
    val operation: LiteAccountCollectionWriteOperation,
    val endpoint: String,
) {
    init { require(endpoint.startsWith("/")) }
    val purpose: AuthenticatedRequestPurpose get() = operation.purpose
}

internal val LITE_V4_CREATE_OWNED_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.CreateOwned,
    "/cloudlist.service/v4/add_list",
)
internal val LITE_V4_SAVE_PLAYLIST_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.SavePlaylist,
    "/cloudlist.service/v4/add_list",
)
internal val LITE_V4_COLLECT_ALBUM_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.CollectAlbum,
    "/cloudlist.service/v4/add_list",
)
internal val LITE_V3_UNCOLLECT_ALBUM_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.UncollectAlbum,
    "/cloudlist.service/v3/delete_list",
)
internal val LITE_V3_DELETE_OWNED_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.DeleteOwned,
    "/cloudlist.service/v3/delete_list",
)
internal val LITE_V3_UNSAVE_PLAYLIST_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.UnsavePlaylist,
    "/cloudlist.service/v3/delete_list",
)
internal val LITE_V4_ADD_SONGS_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.AddSongs,
    "/cloudlist.service/v4/add_song",
)
internal val LITE_V4_DELETE_SONGS_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.DeleteSongs,
    "/cloudlist.service/v4/delete_songs",
)

/** Historical offline-only V5 identities retained for candidate tests; never production-routed. */
internal val LITE_V5_CREATE_OWNED_CANDIDATE_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.CreateOwned,
    "/cloudlist.service/v5/add_list",
)
internal val LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT = LiteAccountCollectionWriteContract(
    LiteAccountCollectionWriteOperation.SavePlaylist,
    "/cloudlist.service/v5/add_list",
)

internal data class LiteAccountCollectionWriteAdmission(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val contract: LiteAccountCollectionWriteContract,
) {
    val purpose: AuthenticatedRequestPurpose get() = contract.purpose
    val endpoint: String get() = contract.endpoint
}

internal data class LiteAccountCollectionWriteProviderGate(
    val releaseAcceptedContracts: Set<LiteAccountCollectionWriteContract>,
    val debugTestableContracts: Set<LiteAccountCollectionWriteContract> = releaseAcceptedContracts,
    val debugBuild: Boolean = BuildConfig.DEBUG,
) {
    fun accepts(contract: LiteAccountCollectionWriteContract): Boolean =
        contract in releaseAcceptedContracts || (debugBuild && contract in debugTestableContracts)

    fun isReleaseAccepted(contract: LiteAccountCollectionWriteContract): Boolean =
        contract in releaseAcceptedContracts

    companion object {
        val PRODUCTION = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT),
            debugTestableContracts = setOf(
                LITE_V4_CREATE_OWNED_CONTRACT,
                LITE_V4_SAVE_PLAYLIST_CONTRACT,
                LITE_V4_COLLECT_ALBUM_CONTRACT,
                LITE_V3_UNCOLLECT_ALBUM_CONTRACT,
                LITE_V3_DELETE_OWNED_CONTRACT,
                LITE_V3_UNSAVE_PLAYLIST_CONTRACT,
                LITE_V4_ADD_SONGS_CONTRACT,
                LITE_V4_DELETE_SONGS_CONTRACT,
            ),
        )
    }
}

/**
 * UI/Owner authority for the dedicated account-collection mutation domain.
 * This is NOT provider dispatch authorization: each Lite operation is still gated
 * by accountLiteCollectionWriteAuthorityOrNull and its exact endpoint/purpose.
 * Keep the broader Standard-private authority Standard-only.
 */
internal fun accountCollectionMutationUiContextOrNull(
    selectedBackend: KugouBackend,
    selectedAuthority: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val authority = selectedAuthority ?: return null
    return when (selectedBackend) {
        KugouBackend.STANDARD -> authority.takeIf {
            it.provider == AccountProvider.KUGOU &&
                it.sessionNamespace == KugouSessionNamespace.STANDARD &&
                it.sessionGeneration.namespace == KugouSessionNamespace.STANDARD
        }?.let { accountPrivateAuthorityOrNull(selectedBackend, it) }
        KugouBackend.LITE -> authority.takeIf {
            it.provider == AccountProvider.KUGOU &&
                it.sessionNamespace == KugouSessionNamespace.LITE &&
                it.sessionGeneration.namespace == KugouSessionNamespace.LITE
        }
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
    ) return null
    if (!providerGate.accepts(admission.contract)) return null
    return authority
}
