package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.write.*
import org.junit.Assert.*
import org.junit.Test

class LitePlaylistTerminalHandoffTest {
    private val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, "gid:collection_3_99_1234_0")
    private val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
    private val save = AccountLiteRemotePlaylistWriteAction.Save(canonical, source)
    private val unsave = AccountLiteRemotePlaylistWriteAction.Unsave(canonical, source)
    private fun scope(kind: String) = AccountWriteOperationScope(
        AccountIdentity(AccountProvider.KUGOU, "user"), SessionGeneration(1, KugouSessionNamespace.LITE),
        KugouSessionNamespace.LITE, 1, kind, litePlaylistWriteScopeTargetKey(source),
    )
    private fun succeeded(kind: String) = AccountWriteState.Succeeded(
        AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()), scope(kind),
    )

    @Test fun confirmedUnsaveWithAbsentRootAllowsNewUserSaveAndShowsNotSaved() {
        val state = succeeded("lite_playlist_unsave")
        assertEquals(LiteGidOnlyPlaylistSaveUiState.NotSaved, liteGidOnlyPlaylistSaveUiState(save, state))
        assertFalse(state.blocksLitePlaylistSave())
    }

    @Test fun unsaveSuccessCannotInventAbsentRootOrOverrideStillSavedRelation() {
        val state = succeeded("lite_playlist_unsave")
        assertEquals(LiteGidOnlyPlaylistSaveUiState.Unavailable,
            liteGidOnlyPlaylistSaveUiState(AccountLiteRemotePlaylistWriteAction.Unavailable, state))
        assertEquals(LiteGidOnlyPlaylistSaveUiState.ConfirmedSaved, liteGidOnlyPlaylistSaveUiState(unsave, state))
    }

    @Test fun pendingAndUncertainOperationsRemainBlockedInBothDirections() {
        for (kind in listOf("playlist_save", "lite_playlist_unsave")) {
            val operationScope = scope(kind)
            val states = listOf(
                AccountWriteState.Pending(1, operationScope),
                AccountWriteState.Ambiguous(AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous), operationScope),
                AccountWriteState.Partial(AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous), operationScope),
            )
            states.forEach { assertTrue(it.blocksLitePlaylistSave()) }
        }
        assertTrue(succeeded("playlist_save").blocksLitePlaylistSave())
        assertEquals(LiteGidOnlyPlaylistSaveUiState.ConfirmedSaved,
            liteGidOnlyPlaylistSaveUiState(save, succeeded("playlist_save")))
    }

    @Test fun uncertainUnsaveRemainsCheckableUntilRootShowsAbsentRelation() {
        val state = AccountWriteState.Ambiguous(
            AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous), scope("lite_playlist_unsave"))
        assertEquals(LiteGidOnlyPlaylistSaveUiState.Ambiguous, liteGidOnlyPlaylistSaveUiState(unsave, state))
        assertEquals(LiteGidOnlyPlaylistSaveUiState.NotSaved, liteGidOnlyPlaylistSaveUiState(save, state))
        assertTrue(state.blocksLitePlaylistSave())
    }
}
