package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.feature.account.write.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.core.model.*
import org.junit.Assert.*
import org.junit.Test

class AlbumCollectionVisualsTest {
    @Test fun bothDirectionsShowIntentImmediatelyAndDisableAnotherWrite() {
        val collect = albumCollectionVisuals(false, true, null)
        assertTrue(collect.selected)
        assertFalse(collect.canSubmit)
        val uncollect = albumCollectionVisuals(true, false, null)
        assertFalse(uncollect.selected)
        assertFalse(uncollect.canSubmit)
    }

    @Test fun ambiguousKeepsIntentWithReadOnlyRecoveryInsteadOfReversingOrReplaying() {
        for (desired in listOf(true, false)) {
            val visuals = albumCollectionVisuals(!desired, desired, AccountWriteOutcome.Ambiguous)
            assertEquals(desired, visuals.selected)
            assertTrue(visuals.label.contains("待核对"))
            assertFalse(visuals.canSubmit)
            assertTrue(visuals.refreshOnly)
        }
    }

    @Test fun acceptedAckWithoutMembershipDoesNotRemainPendingOrRequireRefreshClick() {
        val visuals = albumCollectionVisuals(false, true, AccountWriteOutcome.Succeeded())
        assertTrue(visuals.selected)
        assertEquals("已收藏", visuals.label)
        assertTrue(visuals.canSubmit)
        assertFalse(visuals.refreshOnly)
    }

    @Test fun definiteFailureReturnsToConfirmedRelationAndAllowsRetry() {
        for (desired in listOf(true, false)) {
            val visuals = albumCollectionVisuals(!desired, desired,
                AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
            assertEquals(!desired, visuals.selected)
            assertTrue(visuals.canSubmit)
            assertTrue(visuals.label.contains("失败"))
            assertFalse(visuals.refreshOnly)
        }
    }

    @Test fun selectedHeaderStaysPresentAndEmphasizedWhenPendingDisablesItsCallback() {
        val visuals = albumCollectionVisuals(false, true, null)
        val actions = liteAlbumHeaderActions(
            collectionLabel = visuals.label,
            collectionSelected = visuals.selected,
            onCollectionAction = null,
        ) {}
        assertEquals(3, actions.size)
        assertTrue(actions.last().emphasized)
        assertNull(actions.last().onClick)
    }

    @Test fun confirmedReadbackClearsIntentAndNextClickUsesTheConfirmedDirection() {
        val collected = albumCollectionVisuals(true, null, AccountWriteOutcome.Succeeded("9001"))
        assertTrue(collected.selected)
        assertTrue(collected.canSubmit)
        assertFalse(collected.refreshOnly)
        val absent = albumCollectionVisuals(false, null, AccountWriteOutcome.Succeeded())
        assertFalse(absent.selected)
        assertTrue(absent.canSubmit)
        assertFalse(absent.refreshOnly)
    }

    @Test fun terminalResultIsConsumedWithoutObservingPendingButNeverAcrossScopesOrGenerations() {
        val album = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "789")
        for (namespace in listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)) {
            val context = AuthenticatedRequestContext(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
                sessionGeneration = SessionGeneration(17, namespace), provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
                executor = AuthenticatedRequestExecutor { error("Offline presentation test") },
                sessionNamespace = namespace,
            )
            val scope = AccountWriteOperationScope(
                context.accountIdentity, context.sessionGeneration, namespace, 5,
                if (namespace == KugouSessionNamespace.LITE) "lite_album_collect" else "album_collect",
                album.canonicalId(),
            )
            val outcome = AccountWriteOutcome.Succeeded("9001")
            fun result(actualScope: AccountWriteOperationScope = scope) = AccountWriteState.Succeeded(
                AccountWritePublishedResult.Single(outcome), actualScope,
            )
            assertEquals(outcome, albumCollectionWriteOutcome(result(), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(), context, album, 5, true))
            assertNull(albumCollectionWriteOutcome(result(scope.copy(targetKey = "other")), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(scope.copy(operationKind = "song_collect")), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(scope.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "43"))), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(scope.copy(sessionGeneration = SessionGeneration(18, namespace))), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(), context, null, 4, true))
            assertNull(albumCollectionWriteOutcome(AccountWriteState.Pending(5, scope), context, album, 4, true))
            assertNull(albumCollectionWriteOutcome(result(), context, album, 4, false))
            val uncollectScope = scope.copy(operationKind = "album_uncollect")
            assertEquals(outcome, albumCollectionWriteOutcome(result(uncollectScope), context, album, 4, false))
        }
    }
}
