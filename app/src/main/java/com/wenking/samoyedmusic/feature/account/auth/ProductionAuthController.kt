package com.wenking.samoyedmusic.feature.account.auth

enum class ProviderSessionInvalidationResult { Stale, Invalidated }

@JvmInline
internal value class AuthTransitionRevision(val value: Long)

internal data class CanonicalAuthSnapshot(
    val revision: AuthTransitionRevision,
    val state: ProductionAuthState,
)

class ProductionAuthController internal constructor(
    private val installIdentityOwner: InstallDeviceIdentityOwner,
    private val credentialStore: AccountCredentialStore,
    private val gateway: AuthProviderGateway,
    private val secureSessionValidator: SecureSessionValidator = SecureSessionValidator.Unavailable,
    private val generationAuthority: SessionGenerationAuthority = SessionGenerationAuthority(),
    internal val commitProbe: AuthCommitProbe = AuthCommitProbe.None,
) {
    private val transitionLock = Any()
    private var transitionRevision: Long = 0L
    private var nextQrEpoch: Long = 0L
    private var activeQrChallenge: ActiveQrChallenge? = null

    @Volatile
    var state: ProductionAuthState = ProductionAuthState.LoggedOut
        private set(value) {
            field = value
            transitionRevision += 1L
        }

    val sessionGeneration: SessionGeneration
        get() = generationAuthority.current()

    internal fun initialRuntimeSnapshot(): CanonicalAuthSnapshot = synchronized(transitionLock) {
        if (transitionRevision == 0L && state === ProductionAuthState.LoggedOut) {
            credentialStore.load()?.accountIdentity?.let { identity ->
                state = ProductionAuthState.Restoring(identity)
            }
        }
        snapshotLocked()
    }

    internal fun currentSnapshot(): CanonicalAuthSnapshot = synchronized(transitionLock) {
        snapshotLocked()
    }

    private fun snapshotLocked(): CanonicalAuthSnapshot = CanonicalAuthSnapshot(
        revision = AuthTransitionRevision(transitionRevision),
        state = state,
    )

    suspend fun restore() {
        val start = synchronized(transitionLock) {
            val credential = credentialStore.load()
            if (credential == null) {
                state = ProductionAuthState.LoggedOut
                return
            }
            val generation = generationAuthority.current()
            state = ProductionAuthState.Restoring(credential.accountIdentity)
            RestoreStart(credential, generation)
        }
        if (!secureSessionValidator.isConfiguredByEvidence) {
            synchronized(transitionLock) {
                if (!generationAuthority.isCurrent(start.generation)) return
                generationAuthority.advance()
                invalidateQrChallengeLocked()
                state = ProductionAuthState.ReAuthRequired(
                    start.credential.accountIdentity,
                    AuthFailure.SecureValidationUnavailable,
                )
            }
            return
        }

        val device = installIdentityOwner.getOrCreate()
        val mayValidate = synchronized(transitionLock) {
            if (!generationAuthority.isCurrent(start.generation)) {
                false
            } else {
                state = ProductionAuthState.Validating(start.credential.accountIdentity)
                true
            }
        }
        if (!mayValidate) return

        when (val result = secureSessionValidator.validate(start.credential, device)) {
            is AuthGatewayResult.Success -> {
                commitProbe.beforeCommit(AuthCommitKind.RestoreValidation, result.value.accountIdentity)
                val providerExecutor = gateway.authenticatedExecutor(result.value, device)
                synchronized(transitionLock) {
                    if (!generationAuthority.isCurrent(start.generation)) return
                    acceptValidatedCredentialLocked(
                        expectedIdentity = start.credential.accountIdentity,
                        candidate = result.value,
                        device = device,
                        providerExecutor = providerExecutor,
                    )
                }
            }

            is AuthGatewayResult.Failure -> synchronized(transitionLock) {
                if (!generationAuthority.isCurrent(start.generation)) return
                handleValidationFailureLocked(start.credential.accountIdentity, result.error)
            }
        }
    }

    suspend fun registerDeviceIfNeeded(): AuthGatewayResult<InstallDeviceIdentity> {
        val device = installIdentityOwner.getOrCreate()
        if (device.dfid != null) return AuthGatewayResult.Success(device)
        val credential = synchronized(transitionLock) { credentialStore.load() }
        val result = gateway.registerDevice(device, credential)
        return when (result) {
            is AuthGatewayResult.Success -> AuthGatewayResult.Success(
                installIdentityOwner.updateDfid(result.value.dfid),
            )
            is AuthGatewayResult.Failure -> result
        }
    }

    suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> {
        val reservation = synchronized(transitionLock) {
            val generation = generationAuthority.current()
            val epoch = ++nextQrEpoch
            activeQrChallenge = ActiveQrChallenge(epoch = epoch, key = null)
            QrReservation(generation, epoch)
        }
        val result = gateway.createQrChallenge(installIdentityOwner.getOrCreate())
        return synchronized(transitionLock) {
            if (!generationAuthority.isCurrent(reservation.generation)) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            val active = activeQrChallenge
            if (active?.epoch != reservation.epoch || active.key != null) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            when (result) {
                is AuthGatewayResult.Success -> {
                    val authoritative = result.value.copy(authorityEpoch = reservation.epoch)
                    activeQrChallenge = ActiveQrChallenge(authoritative.authorityEpoch, authoritative.key)
                    AuthGatewayResult.Success(authoritative)
                }
                is AuthGatewayResult.Failure -> {
                    activeQrChallenge = null
                    result
                }
            }
        }
    }

    suspend fun pollQrChallenge(challenge: QrLoginChallenge): AuthGatewayResult<QrPollResult> {
        val operationGeneration = synchronized(transitionLock) {
            if (!isCurrentQrChallengeLocked(challenge)) {
                return AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            generationAuthority.current()
        }
        val device = installIdentityOwner.getOrCreate()
        val result = gateway.pollQrChallenge(challenge, device)

        if (result is AuthGatewayResult.Success && result.value is QrPollResult.Authorized) {
            commitProbe.beforeCommit(AuthCommitKind.QrAuthorization, result.value.credential.accountIdentity)
        }
        val providerExecutor = if (result is AuthGatewayResult.Success && result.value is QrPollResult.Authorized) {
            gateway.authenticatedExecutor(result.value.credential, device)
        } else {
            null
        }

        return synchronized(transitionLock) {
            if (!generationAuthority.isCurrent(operationGeneration)) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            if (!isCurrentQrChallengeLocked(challenge)) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            when (result) {
                is AuthGatewayResult.Success -> when (val value = result.value) {
                    QrPollResult.Waiting,
                    QrPollResult.ScannedAwaitingConfirmation,
                    -> result
                    QrPollResult.Expired -> {
                        activeQrChallenge = null
                        result
                    }
                    is QrPollResult.Authorized -> {
                        activeQrChallenge = null
                        acceptNewLoginCredentialLocked(
                            credential = value.credential,
                            device = device,
                            providerExecutor = requireNotNull(providerExecutor),
                        )
                        result
                    }
                }
                is AuthGatewayResult.Failure -> {
                    publishInteractiveFailureLocked(result.error, null)
                    result
                }
            }
        }
    }

    suspend fun sendSmsCode(phone: MainlandChinaPhone): AuthGatewayResult<SmsSendReceipt> {
        val operationGeneration = synchronized(transitionLock) { generationAuthority.current() }
        val result = gateway.sendSmsCode(phone, installIdentityOwner.getOrCreate())
        return synchronized(transitionLock) {
            if (!generationAuthority.isCurrent(operationGeneration)) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            if (result is AuthGatewayResult.Failure) publishInteractiveFailureLocked(result.error, null)
            result
        }
    }

    suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        require(verificationCode.isNotBlank()) { "Verification code must be nonblank." }
        val operationGeneration = synchronized(transitionLock) { generationAuthority.current() }
        val device = installIdentityOwner.getOrCreate()
        val result = gateway.loginBySms(phone, verificationCode, device)

        if (result is AuthGatewayResult.Success) {
            commitProbe.beforeCommit(AuthCommitKind.NewLogin, result.value.accountIdentity)
        }
        val providerExecutor = if (result is AuthGatewayResult.Success) {
            gateway.authenticatedExecutor(result.value, device)
        } else {
            null
        }

        return synchronized(transitionLock) {
            if (!generationAuthority.isCurrent(operationGeneration)) {
                return@synchronized AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            when (result) {
                is AuthGatewayResult.Success -> acceptNewLoginCredentialLocked(
                    credential = result.value,
                    device = device,
                    providerExecutor = requireNotNull(providerExecutor),
                )
                is AuthGatewayResult.Failure -> publishInteractiveFailureLocked(result.error, null)
            }
            result
        }
    }

    fun logout() {
        gateway.cancelActiveRequests()
        synchronized(transitionLock) {
            generationAuthority.advance()
            invalidateQrChallengeLocked()
            credentialStore.clear()
            state = ProductionAuthState.LoggedOut
        }
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation) {
        gateway.cancelActiveRequests()
        synchronized(transitionLock) {
            val identity = credentialStore.load()?.accountIdentity
            generationAuthority.advance()
            invalidateQrChallengeLocked()
            credentialStore.clear()
            val error = when (reason) {
                ProviderSessionInvalidation.Revoked -> AuthFailure.ProviderSessionRevoked
                ProviderSessionInvalidation.RemoteDeviceKick -> AuthFailure.RemoteDeviceKick
            }
            state = ProductionAuthState.ReAuthRequired(identity, error)
        }
    }

    fun invalidateProviderSessionIfCurrent(
        expected: AuthenticatedRequestContext,
        reason: ProviderSessionInvalidation,
    ): ProviderSessionInvalidationResult = synchronized(transitionLock) {
        fun matchesCurrent(): Boolean {
            val current = (state as? ProductionAuthState.LoggedIn)?.context ?: return false
            return current.accountIdentity == expected.accountIdentity &&
                current.sessionGeneration == expected.sessionGeneration &&
                generationAuthority.isCurrent(expected.sessionGeneration) &&
                credentialStore.load()?.accountIdentity == expected.accountIdentity
        }

        if (!matchesCurrent()) return@synchronized ProviderSessionInvalidationResult.Stale
        gateway.cancelActiveRequests()
        if (!matchesCurrent()) return@synchronized ProviderSessionInvalidationResult.Stale

        generationAuthority.advance()
        invalidateQrChallengeLocked()
        credentialStore.clear()
        val error = when (reason) {
            ProviderSessionInvalidation.Revoked -> AuthFailure.ProviderSessionRevoked
            ProviderSessionInvalidation.RemoteDeviceKick -> AuthFailure.RemoteDeviceKick
        }
        state = ProductionAuthState.ReAuthRequired(expected.accountIdentity, error)
        ProviderSessionInvalidationResult.Invalidated
    }

    internal fun credentialSnapshotForTesting(): AccountCredentialEnvelope? =
        synchronized(transitionLock) { credentialStore.load() }

    private fun acceptValidatedCredentialLocked(
        expectedIdentity: AccountIdentity,
        candidate: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        providerExecutor: AuthenticatedRequestExecutor,
    ) {
        if (candidate.accountIdentity != expectedIdentity) {
            credentialStore.clear()
            generationAuthority.advance()
            invalidateQrChallengeLocked()
            state = ProductionAuthState.ReAuthRequired(expectedIdentity, AuthFailure.AccountIdentityMismatch)
            return
        }
        credentialStore.replace(candidate)
        publishLoggedInLocked(candidate, device, providerExecutor)
    }

    private fun acceptNewLoginCredentialLocked(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        providerExecutor: AuthenticatedRequestExecutor,
    ) {
        credentialStore.replace(credential)
        publishLoggedInLocked(credential, device, providerExecutor)
    }

    private fun publishLoggedInLocked(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        providerExecutor: AuthenticatedRequestExecutor,
    ) {
        val generation = generationAuthority.advance()
        val generationGuardedExecutor = AuthenticatedRequestExecutor { request ->
            if (!generationAuthority.isCurrent(generation)) {
                return@AuthenticatedRequestExecutor staleAuthenticatedResponse()
            }
            val response = providerExecutor.execute(request)
            if (generationAuthority.isCurrent(generation)) response else staleAuthenticatedResponse()
        }
        state = ProductionAuthState.LoggedIn(
            AuthenticatedRequestContext(
                accountIdentity = credential.accountIdentity,
                sessionGeneration = generation,
                provider = credential.accountIdentity.provider,
                deviceContext = device.authenticatedDeviceContext(),
                executor = generationGuardedExecutor,
            ),
        )
    }

    private fun staleAuthenticatedResponse(): AuthenticatedResponse = AuthenticatedResponse(
        statusCode = AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
        body = "Authenticated session generation is stale.",
    )

    private fun handleValidationFailureLocked(identity: AccountIdentity, error: AuthFailure) {
        when (error) {
            AuthFailure.Network,
            AuthFailure.Timeout,
            AuthFailure.RateLimited,
            is AuthFailure.ProviderFailure,
            AuthFailure.InvalidResponse,
            AuthFailure.AccessDenied,
            -> state = ProductionAuthState.ValidationUnavailable(identity, error)

            AuthFailure.SecureValidationUnavailable -> {
                generationAuthority.advance()
                invalidateQrChallengeLocked()
                state = ProductionAuthState.ReAuthRequired(identity, error)
            }

            AuthFailure.InvalidCredentials,
            AuthFailure.SessionExpired,
            AuthFailure.ReAuthRequired,
            AuthFailure.ProviderSessionRevoked,
            AuthFailure.RemoteDeviceKick,
            AuthFailure.AccountIdentityMismatch,
            AuthFailure.ChallengeExpired,
            -> {
                credentialStore.clear()
                generationAuthority.advance()
                invalidateQrChallengeLocked()
                state = ProductionAuthState.ReAuthRequired(identity, error)
            }

            is AuthFailure.RiskVerificationRequired ->
                state = ProductionAuthState.RiskVerificationRequired(identity, error)

            is AuthFailure.DeviceValidationRequired ->
                state = ProductionAuthState.DeviceValidationRequired(identity, error)
        }
    }

    private fun publishInteractiveFailureLocked(error: AuthFailure, identity: AccountIdentity?) {
        state = when (error) {
            is AuthFailure.RiskVerificationRequired -> ProductionAuthState.RiskVerificationRequired(identity, error)
            is AuthFailure.DeviceValidationRequired -> ProductionAuthState.DeviceValidationRequired(identity, error)
            AuthFailure.SecureValidationUnavailable,
            AuthFailure.SessionExpired,
            AuthFailure.ReAuthRequired,
            AuthFailure.InvalidCredentials,
            AuthFailure.ProviderSessionRevoked,
            AuthFailure.RemoteDeviceKick,
            AuthFailure.AccountIdentityMismatch,
            -> ProductionAuthState.ReAuthRequired(identity, error)
            else -> ProductionAuthState.Error(error)
        }
    }

    private fun isCurrentQrChallengeLocked(challenge: QrLoginChallenge): Boolean {
        val active = activeQrChallenge ?: return false
        return challenge.authorityEpoch > 0L &&
            active.epoch == challenge.authorityEpoch &&
            active.key == challenge.key
    }

    private fun invalidateQrChallengeLocked() {
        activeQrChallenge = null
        nextQrEpoch += 1L
    }

    private data class RestoreStart(
        val credential: AccountCredentialEnvelope,
        val generation: SessionGeneration,
    )

    private data class QrReservation(
        val generation: SessionGeneration,
        val epoch: Long,
    )

    private data class ActiveQrChallenge(
        val epoch: Long,
        val key: String?,
    )
}
