package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudC1R2ProductionBoundaryTest {
    @Test
    fun liteAuthorityProjectsCurrentCloudStateSessionAndRetryAdmission() {
        val context = context(KugouBackend.LITE, "42", generation = 7L)
        val binding = requireNotNull(cloudReadAuthorityBindingOrNull(KugouBackend.LITE, context))
        val content = CloudReadState.Empty(
            CloudReadSnapshot(
                accountIdentity = context.accountIdentity,
                sessionGeneration = context.sessionGeneration,
                providerTotal = 0L,
                orderedItems = emptyList(),
            ),
        )

        assertEquals(KugouBackend.LITE, binding.backend)
        assertEquals(context.accountIdentity, binding.accountIdentity)
        assertEquals(context.sessionGeneration, binding.sessionGeneration)
        assertSame(content, projectCloudReadStateForAuthority(content, binding))
        assertSame(
            AccountSessionState.LoggedIn,
            cloudReadSessionStateForAuthority(AccountSessionState.LoggedIn, binding),
        )
        assertTrue(cloudReadRetryAllowed(binding))
    }

    @Test
    fun sameUidCrossBackendAccountAndGenerationProduceDistinctBindingsAndRejectStaleContent() {
        val standard = context(KugouBackend.STANDARD, "42", generation = 7L)
        val liteSameUid = context(KugouBackend.LITE, "42", generation = 7L)
        val liteOtherAccount = context(KugouBackend.LITE, "84", generation = 7L)
        val liteNextGeneration = context(KugouBackend.LITE, "42", generation = 8L)
        val standardBinding = requireNotNull(cloudReadAuthorityBindingOrNull(KugouBackend.STANDARD, standard))
        val liteBinding = requireNotNull(cloudReadAuthorityBindingOrNull(KugouBackend.LITE, liteSameUid))
        val otherAccountBinding = requireNotNull(cloudReadAuthorityBindingOrNull(KugouBackend.LITE, liteOtherAccount))
        val nextGenerationBinding = requireNotNull(cloudReadAuthorityBindingOrNull(KugouBackend.LITE, liteNextGeneration))

        assertNotEquals(standardBinding, liteBinding)
        assertNotEquals(liteBinding, otherAccountBinding)
        assertNotEquals(liteBinding, nextGenerationBinding)

        val staleStandardContent = CloudReadState.Empty(
            CloudReadSnapshot(
                accountIdentity = standard.accountIdentity,
                sessionGeneration = standard.sessionGeneration,
                providerTotal = 0L,
                orderedItems = emptyList(),
            ),
        )
        assertSame(
            CloudReadState.Idle,
            projectCloudReadStateForAuthority(staleStandardContent, liteBinding),
        )
        assertSame(
            CloudReadState.Idle,
            projectCloudReadStateForAuthority(
                CloudReadState.Loading(liteSameUid.accountIdentity, liteSameUid.sessionGeneration),
                nextGenerationBinding,
            ),
        )
    }

    @Test
    fun pickerAuthoritySlotReplacesStateAndOldCallbackCannotMutateNewBinding() {
        val standard = requireNotNull(
            cloudReadAuthorityBindingOrNull(
                KugouBackend.STANDARD,
                context(KugouBackend.STANDARD, "42", generation = 7L),
            ),
        )
        val lite = requireNotNull(
            cloudReadAuthorityBindingOrNull(
                KugouBackend.LITE,
                context(KugouBackend.LITE, "42", generation = 7L),
            ),
        )
        val slot = CloudUploadPickerAuthoritySlot()
        val standardState = slot.stateFor(standard)
        standardState.openUploadPicker(emptyList(), preselectAllEligible = false)
        val oldCallback = { standardState.openUploadPicker(emptyList(), preselectAllEligible = false) }

        val liteState = slot.stateFor(lite)
        assertNotSame(standardState, liteState)
        assertNull(liteState.pickerState)

        oldCallback()
        assertSame(liteState, slot.stateFor(lite))
        assertNull(liteState.pickerState)
    }

    private fun context(
        backend: KugouBackend,
        userId: String,
        generation: Long,
    ): AuthenticatedRequestContext {
        val namespace = KugouSessionNamespace.fromBackend(backend)
        return AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
            sessionGeneration = SessionGeneration(generation, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext(
                mid = "mid",
                uuid = "uuid",
                dfid = "dfid",
                deviceCode = "device",
            ),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "{}") },
            sessionNamespace = namespace,
        )
    }
}
