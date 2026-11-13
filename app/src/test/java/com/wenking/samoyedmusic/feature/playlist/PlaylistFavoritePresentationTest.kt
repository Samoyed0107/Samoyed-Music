package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.write.*
import org.junit.Assert.*
import org.junit.Test

class PlaylistFavoritePresentationTest {
    @Test fun successfulSaveWithKnownMembershipEnablesUnsaveWhileRootLags() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            val context = context(namespace)
            val scope = scope(context, true)
            val state = AccountWriteState.Succeeded(
                AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded("9001")), scope)
            val ui = playlistFavoritePresentation(true, false, false, state, context, scope.targetKey!!)
            assertTrue(ui.selected)
            assertTrue(ui.enabled)
            assertFalse(ui.refreshOnly)
            assertNull(ui.acknowledgedScope)
        }
    }

    @Test fun pendingPreservesControlAndDesiredSelectionOnBothBackendsAndDirections() {
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            for (desired in listOf(true, false)) {
                val context = context(namespace)
                val scope = scope(context, desired)
                val ui = playlistFavoritePresentation(false, !desired, true,
                    AccountWriteState.Pending(1, scope), context, scope.targetKey!!)
                assertTrue(ui.visible)
                assertEquals(desired, ui.selected)
                assertFalse(ui.enabled)
                assertTrue(ui.label.contains("确认"))
            }
        }
    }
    @Test fun confirmedWriteHoldsVisualUntilMembershipCanTakeOverWithoutUnknownFlash() {
        for (desired in listOf(true, false)) {
            val context = context(KugouSessionNamespace.STANDARD)
            val scope = scope(context, desired)
            val state = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()), scope)
            val stale = playlistFavoritePresentation(true, !desired, false, state, context, scope.targetKey!!)
            assertTrue(stale.visible)
            assertEquals(desired, stale.selected)
            assertFalse(stale.enabled)
            assertNull(stale.acknowledgedScope)
            val fresh = playlistFavoritePresentation(true, desired, false, state, context, scope.targetKey!!)
            assertEquals(desired, fresh.selected)
            assertTrue(fresh.enabled)
            assertEquals(scope, fresh.acknowledgedScope)
        }
    }
    @Test fun ambiguousRetainsIntentButOnlyOffersReadOnlyRecheckAndFailedRollsBack() {
        val context = context(KugouSessionNamespace.STANDARD)
        val scope = scope(context, true)
        val ambiguous = playlistFavoritePresentation(true, false, false,
            AccountWriteState.Ambiguous(AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous), scope),
            context, scope.targetKey!!, membershipRefreshing = false)
        assertTrue(ambiguous.selected)
        assertTrue(ambiguous.refreshOnly)
        assertTrue(ambiguous.enabled)
        assertTrue(ambiguous.label.contains("待核对"))
        val refreshing = playlistFavoritePresentation(true, false, false,
            AccountWriteState.Ambiguous(AccountWritePublishedResult.Single(AccountWriteOutcome.Ambiguous), scope),
            context, scope.targetKey!!, membershipRefreshing = true)
        assertTrue(refreshing.selected)
        assertTrue(refreshing.refreshOnly)
        assertFalse(refreshing.enabled)
        assertTrue(refreshing.label.contains("正在核对"))
        val failed = playlistFavoritePresentation(true, false, false,
            AccountWriteState.Failed(AccountWritePublishedResult.Single(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure)), scope),
            context, scope.targetKey!!)
        assertFalse(failed.selected)
        assertTrue(failed.enabled)
    }
    @Test fun unrelatedTargetSessionAndBackendCannotProjectPendingIntent() {
        val context = context(KugouSessionNamespace.STANDARD)
        val scope = scope(context, true)
        val pending = AccountWriteState.Pending(1, scope)
        val cases = listOf(
            context to "playlist:other",
            context(KugouSessionNamespace.LITE) to scope.targetKey!!,
            context(KugouSessionNamespace.STANDARD, 2) to scope.targetKey!!,
            null to scope.targetKey!!,
        )
        cases.forEach { (auth, key) ->
            val ui = playlistFavoritePresentation(false, false, true, pending, auth, key)
            assertFalse(ui.visible)
            assertFalse(ui.selected)
        }
    }
    @Test fun completedRootRefreshThatHasNotCaughtUpOffersReadOnlyRecovery() {
        val context = context(KugouSessionNamespace.STANDARD)
        val scope = scope(context, true)
        val state = AccountWriteState.Succeeded(AccountWritePublishedResult.Single(AccountWriteOutcome.Succeeded()), scope)
        val ui = playlistFavoritePresentation(true, false, false, state, context, scope.targetKey!!,
            membershipRefreshing = false)
        assertTrue(ui.selected)
        assertTrue(ui.enabled)
        assertTrue(ui.refreshOnly)
        assertTrue(ui.label.contains("同步"))
    }

    private fun scope(context: AuthenticatedRequestContext, desired: Boolean) = AccountWriteOperationScope(
        context.accountIdentity, context.sessionGeneration, context.sessionNamespace, 1,
        if (desired) "playlist_save" else if (context.sessionNamespace == KugouSessionNamespace.LITE) "lite_playlist_unsave" else "playlist_unsave",
        if (context.sessionNamespace == KugouSessionNamespace.LITE) "lite-list:99:1234" else "playlist:1234",
    )
    private fun context(namespace: KugouSessionNamespace, generation: Long = 1) = AuthenticatedRequestContext(
        AccountIdentity(AccountProvider.KUGOU, "user"), SessionGeneration(generation, namespace), AccountProvider.KUGOU,
        AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        AuthenticatedRequestExecutor { error("No network in UI projection tests") }, sessionNamespace = namespace,
    )
}
