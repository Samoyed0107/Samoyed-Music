package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.*
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.write.*
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistFavoriteButtonTest {
    @get:Rule val compose = createComposeRule()

    @Test fun standardButtonStaysVisibleAndNextClickUsesFreshMembership() = exercise(KugouSessionNamespace.STANDARD)
    @Test fun liteButtonStaysVisibleAndSaveUnsaveSaveDoesNotSelfBlock() = exercise(KugouSessionNamespace.LITE)

    private fun exercise(namespace: KugouSessionNamespace) {
        val auth = AuthenticatedRequestContext(AccountIdentity(AccountProvider.KUGOU, "42"),
            SessionGeneration(1, namespace), AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", null, "android"),
            AuthenticatedRequestExecutor { error("offline test") }, sessionNamespace = namespace)
        val canonical = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, if (namespace == KugouSessionNamespace.STANDARD) "collection_3_99_1234_0" else "1234")
        val source = LitePlaylistSourceIdentity("99", "1234", "collection_3_99_1234_0")
        val key = if (namespace == KugouSessionNamespace.LITE) litePlaylistWriteScopeTargetKey(source) else "playlist:" + canonical.nativeId
        val rootSaved = mutableStateOf(false)
        val requestScope = TestScope(StandardTestDispatcher())
        var response = CompletableDeferred<AccountWriteOutcome>()
        val writes = mutableListOf<Boolean>()
        var refreshes = 0
        val repository = object : AccountWriteRepository by KugouAccountWriteRepository() {
            override suspend fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand, mutationAdmission: MutationAdmission): AccountWriteOutcome {
                writes += true
                return response.await()
            }
            override suspend fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef, mutationAdmission: MutationAdmission): AccountWriteOutcome {
                writes += false
                return response.await()
            }
            override suspend fun unsaveLitePlaylist(context: AuthenticatedRequestContext, liteSourceIdentity: LitePlaylistSourceIdentity, mutationAdmission: MutationAdmission): AccountWriteOutcome {
                writes += false
                assertEquals(source, liteSourceIdentity)
                return response.await()
            }
            override suspend fun unsaveAcknowledgedPlaylist(
                context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef?,
                liteSourceIdentity: LitePlaylistSourceIdentity?, acknowledgedSave: AccountWriteState.Succeeded,
                mutationAdmission: MutationAdmission,
            ): AccountWriteOutcome {
                writes += false
                val outcome = (acknowledgedSave.result as AccountWritePublishedResult.Single).outcome
                assertEquals(AccountWriteOutcome.Succeeded("9001"), outcome)
                return response.await()
            }
        }
        val owner = AccountWriteStateOwner(repository, { auth }, requestScope)
        compose.setContent {
            val presentation = AccountLibraryPresentationState.from(AccountLibraryState.Content(
                AccountLibrarySnapshot(auth.accountIdentity, auth.sessionGeneration, 1,
                    if (rootSaved.value) listOf(membership(canonical, source)) else emptyList(), null)))
            val isLite = namespace == KugouSessionNamespace.LITE
            val liteAction = accountLiteRemotePlaylistWriteAction(presentation, canonical, source, isLite, false)
            val standardAction = accountRemotePlaylistWriteAction(presentation, canonical, !isLite, false)
            val available = if (isLite) liteAction !is AccountLiteRemotePlaylistWriteAction.Unavailable else
                standardAction !is AccountRemotePlaylistWriteAction.Unavailable
            val saved = if (isLite) liteAction is AccountLiteRemotePlaylistWriteAction.Unsave else
                standardAction is AccountRemotePlaylistWriteAction.Unsave
            val state = if (isLite) owner.litePlaylistWriteState(auth, source) ?: owner.state else owner.state
            val ui = playlistFavoritePresentation(available, saved, owner.state is AccountWriteState.Pending, state, auth, key,
                // The harness models success-triggered Root refresh; Ambiguous rechecks are idle until tapped.
                membershipRefreshing = state is AccountWriteState.Succeeded)
            SideEffect { ui.acknowledgedScope?.let(owner::acknowledgePlaylistMembership) }
            KugouConceptTheme {
                PlaylistHeader(FakePlaylistDetailData.allDetails.first(), {}, {}, {}, {},
                    showSaveAction = ui.visible, isSaved = ui.selected,
                    saveActionEnabled = ui.enabled, saveActionLabel = ui.label,
                    onToggleSaved = {
                        if (ui.refreshOnly) refreshes++
                        else if (ui.enabled) {
                            if (ui.selected) {
                                if (isLite) owner.unsaveLitePlaylist(auth, source) else owner.unsavePlaylist(auth, canonical)
                            } else owner.savePlaylist(auth, SavePlaylistCommand(canonical, "Playlist", 0, if (isLite) source else null))
                        }
                    }, showDeleteAction = false, onDeletePlaylist = {})
            }
        }
        // Both directions keep their control and immediately show the requested selection.
        compose.onNodeWithContentDescription("收藏").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("收藏中 · 待确认").assertExists().assertIsSelected().assertIsNotEnabled()
        compose.runOnIdle { requestScope.runCurrent(); assertEquals(listOf(true), writes) }
        compose.runOnIdle { response.complete(AccountWriteOutcome.Succeeded("9001")); requestScope.advanceUntilIdle() }
        compose.onNodeWithContentDescription("已收藏").assertExists().assertIsSelected().assertIsEnabled()
        compose.onNodeWithContentDescription("已收藏").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("取消中 · 待确认").assertIsNotSelected().assertIsNotEnabled()
        compose.runOnIdle {
            response = CompletableDeferred()
            requestScope.runCurrent()
            assertEquals(listOf(true, false), writes)
            response.complete(AccountWriteOutcome.Succeeded())
            requestScope.advanceUntilIdle()
        }
        compose.onNodeWithContentDescription("收藏").assertExists().assertIsNotSelected().assertIsEnabled()
        compose.onNodeWithContentDescription("收藏").assertIsEnabled().performClick()
        compose.runOnIdle {
            response = CompletableDeferred()
            requestScope.runCurrent()
            assertEquals(listOf(true, false, true), writes)
            response.complete(AccountWriteOutcome.Ambiguous)
            requestScope.advanceUntilIdle()
        }
        compose.onNodeWithContentDescription("结果待核对 · 点击核对").assertIsSelected().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, refreshes); assertEquals(3, writes.size); rootSaved.value = true }
        compose.onNodeWithContentDescription("已收藏").assertIsEnabled().performClick()
        compose.runOnIdle {
            response = CompletableDeferred()
            requestScope.runCurrent()
            response.complete(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
            requestScope.advanceUntilIdle()
        }
        compose.onNodeWithContentDescription("已收藏").assertIsSelected().assertIsEnabled()
    }

    private fun membership(canonical: RemoteCatalogRef, source: LitePlaylistSourceIdentity) = AccountPlaylistMembership(
        providerListId = "9001", canonicalPlaylist = canonical, relationship = AccountPlaylistRelationship.Saved,
        providerType = 1, providerListVersion = 1, title = "Playlist", description = null, artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity(source.creatorUserId, null, source.sourceListId, source.sourceGlobalId),
        providerPrivateFlag = 0, providerPublishFlag = 1, trackCount = 0, providerSort = 0,
        createdAt = null, updatedAt = null, systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = 0, tags = emptyList(), providerSource = 1, savedResourceKind = AccountSavedResourceKind.Playlist)
}
