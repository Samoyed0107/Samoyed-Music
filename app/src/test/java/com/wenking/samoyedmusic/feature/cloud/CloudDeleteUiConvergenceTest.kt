package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAmbiguity
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteAuthBinding
import com.wenking.samoyedmusic.feature.cloud.provider.CloudDeleteOutcome
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.feature.cloud.provider.refreshCloudReadIfCurrent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudDeleteUiConvergenceTest {
    private fun source(fileName: String): String = File("src/main/java").walkTopDown()
        .filter { it.isFile && it.name == fileName }
        .map(File::readText)
        .single()

    @Test
    fun destructiveConfirmationAndPublishedWriteStateExposeExactAuthBindingContract() {
        val screens = source("CloudScreens.kt")
        val owner = source("CloudWriteStateOwner.kt")

        assertTrue(screens.contains("creationBinding"))
        assertTrue(screens.contains("CloudDeleteAuthBinding"))
        assertTrue(owner.contains("data class CloudDeleteAuthBinding"))
        assertTrue(owner.contains("sessionGeneration: SessionGeneration"))
    }

    @Test
    fun accountSwitchBeforeConfirm_invalidatesConfirmationAndSubmitsZeroDeletes() {
        val a = binding("account-a", 1)
        val b = binding("account-b", 1)
        val confirmation = requireNotNull(
            cloudDeleteConfirmationRequest(membership(a), "A song", a),
        )
        var deleteCount = 0

        assertNull(retainCurrentCloudDeleteConfirmation(confirmation, b))
        assertNull(confirmCloudDelete(confirmation, b) { deleteCount++; CloudWriteSubmitResult.Accepted })
        assertEquals(0, deleteCount)
    }

    @Test
    fun sameAccountSessionChangeBeforeConfirm_invalidatesConfirmationAndSubmitsZeroDeletes() {
        val s1 = binding("account-a", 1)
        val s2 = binding("account-a", 2)
        val confirmation = requireNotNull(
            cloudDeleteConfirmationRequest(membership(s1), "A song", s1),
        )
        var deleteCount = 0

        assertNull(retainCurrentCloudDeleteConfirmation(confirmation, s2))
        assertNull(confirmCloudDelete(confirmation, s2) { deleteCount++; CloudWriteSubmitResult.Accepted })
        assertEquals(0, deleteCount)
    }

    @Test
    fun clickRebindRace_isRejectedByConfirmTimeValidation() {
        val s1 = binding("account-a", 1)
        val s2 = binding("account-a", 2)
        val confirmation = requireNotNull(
            cloudDeleteConfirmationRequest(membership(s1), "A song", s1),
        )
        var deleteCount = 0

        // Deliberately skip the auto-invalidation helper: this models a click racing the rebind effect.
        assertNull(confirmCloudDelete(confirmation, s2) { deleteCount++; CloudWriteSubmitResult.Accepted })
        assertEquals(0, deleteCount)
    }

    @Test
    fun currentConfirmation_forwardsExactMembershipExactlyOnce() {
        val current = binding("account-a", 7)
        val target = membership(current, "000123")
        val confirmation = requireNotNull(
            cloudDeleteConfirmationRequest(target, "A song", current),
        )
        val submitted = mutableListOf<CloudMembershipId>()

        assertEquals(
            CloudWriteSubmitResult.Accepted,
            confirmCloudDelete(confirmation, current) {
                submitted += it
                CloudWriteSubmitResult.Accepted
            },
        )
        assertEquals(listOf(target), submitted)
    }

    @Test
    fun membershipAccountMismatch_isRejectedBeforeConfirmationAuthorityExists() {
        val a = binding("account-a", 1)
        val b = binding("account-b", 1)

        assertNull(cloudDeleteConfirmationRequest(membership(a), "A song", b))
    }

    @Test
    fun canonicalSongNull_remainsDeletableWhileBindingIsCurrent() {
        val current = binding("account-a", 4)
        val target = membership(current, "opaque-kv")
        val item = CloudProviderItem(
            membershipId = target,
            canonicalSong = null,
            providerHash = null,
            providerStandardHash = null,
            audioId = null,
            albumAudioId = null,
            rawFlag = null,
            sizeBytes = null,
            fileName = "opaque.flac",
        )
        val confirmation = requireNotNull(
            cloudDeleteConfirmationRequest(item.membershipId, item.fileName.orEmpty(), current),
        )
        val submitted = mutableListOf<CloudMembershipId>()

        assertEquals(
            CloudWriteSubmitResult.Accepted,
            confirmCloudDelete(confirmation, current) {
                submitted += it
                CloudWriteSubmitResult.Accepted
            },
        )
        assertEquals(listOf(target), submitted)
    }

    @Test
    fun terminalRefresh_matchingSuccessAndNoOp_refreshExactlyOnceEach() {
        val current = binding("account-a", 2)
        val target = membership(current)
        val terminalStates = listOf(
            CloudWriteState.Succeeded(CloudDeleteOutcome.Succeeded(target), current),
            CloudWriteState.NoOpAlreadySatisfied(CloudDeleteOutcome.NoOpAlreadySatisfied(target), current),
        )

        terminalStates.forEach { state ->
            var refreshCount = 0
            assertTrue(state.refreshCloudReadIfCurrent(current) { refreshCount++ })
            assertEquals(1, refreshCount)
        }
    }

    @Test
    fun terminalRefresh_staleSessionOrAccount_refreshesZeroTimes() {
        val aS1 = binding("account-a", 1)
        val aS2 = binding("account-a", 2)
        val bS1 = binding("account-b", 1)
        val terminal = CloudWriteState.Succeeded(
            CloudDeleteOutcome.Succeeded(membership(aS1)),
            aS1,
        )

        var sessionRefreshCount = 0
        assertFalse(terminal.refreshCloudReadIfCurrent(aS2) { sessionRefreshCount++ })
        assertEquals(0, sessionRefreshCount)

        var accountRefreshCount = 0
        assertFalse(terminal.refreshCloudReadIfCurrent(bS1) { accountRefreshCount++ })
        assertEquals(0, accountRefreshCount)
    }

    @Test
    fun busyFailedAndAmbiguousSemanticsRemainNonRefreshing() {
        val current = binding("account-a", 3)
        val target = membership(current)

        assertTrue(cloudDeleteBusy(CloudWriteState.Preparing(target, current)))
        assertTrue(cloudDeleteBusy(CloudWriteState.Committing(target, current)))
        assertTrue(cloudDeleteBusy(CloudWriteState.Reconciling(target, current)))

        val terminalStates = listOf(
            CloudWriteState.Failed(
                CloudDeleteOutcome.Failed(target, CloudWriteFailure.Unexpected),
                current,
            ),
            CloudWriteState.Ambiguous(
                CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent),
                current,
            ),
        )
        terminalStates.forEach { state ->
            var refreshCount = 0
            assertFalse(state.refreshCloudReadIfCurrent(current) { refreshCount++ })
            assertEquals(0, refreshCount)
            assertFalse(cloudDeleteBusy(state))
        }
    }

    @Test
    fun rootOwnsProductionCloudWriteStateAndRefreshesReadOnlyAfterAuthoritativeSuccess() {
        val app = source("SamoyedMusicApp.kt")
        val nav = source("KcpNavHost.kt")
        val owner = source("CloudWriteStateOwner.kt")

        assertTrue(owner.contains("fun productionFactory("))
        assertTrue(app.contains("CloudWriteStateOwner.productionFactory"))
        assertTrue(app.contains("authRootViewModel.authenticatedRequestContext"))
        assertTrue(app.contains("cloudWriteStateOwner.refreshAuthBinding()"))
        assertTrue(app.contains("cloudWriteState = cloudWriteStateOwner.state"))
        assertTrue(app.contains("onCloudDelete = cloudWriteStateOwner::delete"))
        assertTrue(app.contains("cloudWriteAuthenticatedRequestContext?.cloudDeleteAuthBinding()"))
        assertTrue(app.contains("cloudWriteAuthenticatedRequestContext?.accountIdentity"))
        assertTrue(app.contains("cloudWriteAuthenticatedRequestContext?.sessionGeneration"))
        assertTrue(app.contains("refreshCloudReadIfCurrent"))
        assertTrue(app.contains("cloudReadStateOwner.refresh()"))
        assertTrue(app.contains("cloudCapacityStateOwner.refresh()"))

        assertTrue(nav.contains("cloudWriteState: CloudWriteState"))
        assertTrue(nav.contains("onCloudDelete: (CloudMembershipId) -> CloudWriteSubmitResult"))
        assertTrue(nav.contains("cloudDeleteAuthBinding: CloudDeleteAuthBinding?"))
        assertTrue(nav.contains("currentCloudDeleteAuthBinding"))
        assertTrue(nav.contains("writeState = privateCloudWriteState"))
        assertTrue(nav.contains("if (cloudWriteAuthorityAvailable) onCloudDelete(id)"))
    }

    @Test
    fun providerRowsDeleteOnlyByDisplayedMembershipIdentityBehindConfirmation() {
        val screens = source("CloudScreens.kt")

        assertTrue(screens.contains("CloudDeleteConfirmationRequest("))
        assertTrue(screens.contains("LibraryCollectionRemovalConfirmation("))
        assertTrue(screens.contains("从私人音乐云盘移除"))
        assertTrue(screens.contains("return onDelete(current.membershipId)"))
        assertTrue(screens.contains("onDeleteRequest(item.membershipId, displayName)"))

        // DELETE authority is membership-centric. UI must not rebuild identity from Song/provider metadata.
        assertFalse(screens.contains("CloudMembershipId("))
        assertFalse(screens.contains("providerKvId ="))

        // The row overflow must remain available even when canonicalSong is null.
        assertTrue(screens.contains("CloudProviderRow("))
        assertTrue(screens.contains("onDeleteRequest = { membershipId, displayName ->"))
        assertFalse(screens.contains("onOverflow = { anchor -> song?.let"))
    }

    @Test
    fun transientAndTerminalDeleteStatesStayTruthfulWithoutOptimisticMembershipMutation() {
        val screens = source("CloudScreens.kt")

        listOf(
            "CloudWriteState.Preparing",
            "CloudWriteState.Committing",
            "CloudWriteState.Reconciling",
            "CloudWriteState.Succeeded",
            "CloudWriteState.NoOpAlreadySatisfied",
            "CloudWriteState.Failed",
            "CloudWriteState.Ambiguous",
        ).forEach { state -> assertTrue(state, screens.contains(state)) }

        assertTrue(screens.contains("cloudDeleteBusy(writeState)"))
        assertTrue(screens.contains("云盘状态暂时无法确认，请刷新后再次检查"))
        assertTrue(screens.contains("onRefresh = onRetry"))
        assertFalse(screens.contains("deleteProgress"))
        assertFalse(screens.contains("providerTotal -"))
        assertFalse(screens.contains("orderedItems.toMutableList"))
        assertFalse(screens.contains("removeAt("))
        assertFalse(screens.contains("remove(item"))
    }

    @Test
    fun deleteIsAvailableFromMainAndSearchRowsWhileUploadUsesRealTransactionUi() {
        val screens = source("CloudScreens.kt")

        assertTrue(screens.contains("fun PrivateMusicCloudScreen("))
        assertTrue(screens.contains("fun CloudSearchScreen("))
        assertTrue(screens.contains("writeState: CloudWriteState"))
        assertTrue(screens.contains("onDelete: (CloudMembershipId) -> CloudWriteSubmitResult"))
        assertTrue(screens.contains("CloudReadSearchResults("))
        assertTrue(screens.contains("CloudProviderRow("))

        assertTrue(screens.contains("LibraryToolbarAction(\"上传\", LibraryIconGraphic.Upload, onClick = onUpload, showLabel = !isPhone)"))
        assertTrue(screens.contains("fun CloudUploadManagerScreen("))
        assertTrue(screens.contains("确认上传"))
        assertTrue(screens.contains("上传成功 · 已在云盘中确认"))
        assertFalse(screens.contains("上传功能暂不可用"))
        assertFalse(screens.contains("confirmUpload()"))
    }

    private fun binding(user: String, generation: Long): CloudDeleteAuthBinding = CloudDeleteAuthBinding(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
    )

    private fun membership(
        binding: CloudDeleteAuthBinding,
        providerKvId: String = "kv-id",
    ): CloudMembershipId = CloudMembershipId(binding.accountIdentity, providerKvId)
}
