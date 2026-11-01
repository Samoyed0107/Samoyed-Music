package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.auth.accountCloudReadAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState

internal data class CloudReadAuthorityBinding(
    val backend: KugouBackend,
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
)

internal fun cloudReadAuthorityBindingOrNull(
    selectedBackend: KugouBackend,
    selectedContext: AuthenticatedRequestContext?,
): CloudReadAuthorityBinding? =
    accountCloudReadAuthorityOrNull(selectedBackend, selectedContext)?.let { context ->
        CloudReadAuthorityBinding(
            backend = selectedBackend,
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
        )
    }

internal fun projectCloudReadStateForAuthority(
    state: CloudReadState,
    authority: CloudReadAuthorityBinding?,
): CloudReadState {
    authority ?: return CloudReadState.LoginRequired
    return when (state) {
        CloudReadState.LoginRequired -> CloudReadState.Idle
        CloudReadState.Idle -> state
        is CloudReadState.Loading ->
            state.takeIf {
                it.accountIdentity == authority.accountIdentity &&
                    it.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
        is CloudReadState.Content ->
            state.takeIf {
                it.snapshot.accountIdentity == authority.accountIdentity &&
                    it.snapshot.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
        is CloudReadState.Empty ->
            state.takeIf {
                it.snapshot.accountIdentity == authority.accountIdentity &&
                    it.snapshot.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
        is CloudReadState.Error ->
            state.takeIf {
                it.accountIdentity == authority.accountIdentity &&
                    it.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
        is CloudReadState.RiskVerificationRequired ->
            state.takeIf {
                it.accountIdentity == authority.accountIdentity &&
                    it.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
        is CloudReadState.ReAuthRequired ->
            state.takeIf {
                it.accountIdentity == authority.accountIdentity &&
                    it.sessionGeneration == authority.sessionGeneration
            } ?: CloudReadState.Idle
    }
}

internal fun cloudReadSessionStateForAuthority(
    accountSessionState: AccountSessionState,
    authority: CloudReadAuthorityBinding?,
): AccountSessionState =
    if (authority != null) accountSessionState else AccountSessionState.LoggedOut

internal fun cloudReadRetryAllowed(authority: CloudReadAuthorityBinding?): Boolean = authority != null

internal class CloudUploadPickerAuthoritySlot(
    private val stateFactory: () -> Stage1CloudLibraryState = { Stage1CloudLibraryState(emptyList()) },
) {
    private var boundAuthority: CloudReadAuthorityBinding? = null
    private var currentState: Stage1CloudLibraryState = stateFactory()

    fun stateFor(authority: CloudReadAuthorityBinding?): Stage1CloudLibraryState {
        if (authority != boundAuthority) {
            boundAuthority = authority
            currentState = stateFactory()
        }
        return currentState
    }
}
