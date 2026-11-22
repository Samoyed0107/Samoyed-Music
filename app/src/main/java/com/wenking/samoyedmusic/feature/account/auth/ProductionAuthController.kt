package com.wenking.samoyedmusic.feature.account.auth

import kotlinx.coroutines.CancellationException

enum class ProviderSessionInvalidationResult { Stale, Invalidated }

internal enum class AuthInvalidationStage { CURRENT_MATCHED }

@JvmInline
internal value class AuthTransitionRevision(val value: Long)

internal enum class AuthDeviceRegistrationUse {
    RestoreValidation,
    QrAuthorization,
    SmsLogin,
    Explicit,
}

internal fun interface AuthDeviceRegistrationPolicy {
    fun mayUseStableIdentityWithoutProviderRegistration(
        use: AuthDeviceRegistrationUse,
        credential: AccountCredentialEnvelope?,
    ): Boolean

    companion object {
        val RequireProviderRegistration = AuthDeviceRegistrationPolicy { _, _ -> false }
        val StandardSession = AuthDeviceRegistrationPolicy { use, credential ->
            credential?.protocolProfile == "kugou-standard-android" &&
                credential.accountIdentity.provider == AccountProvider.KUGOU &&
                use in setOf(
                    AuthDeviceRegistrationUse.SmsLogin,
                    AuthDeviceRegistrationUse.QrAuthorization,
                    AuthDeviceRegistrationUse.RestoreValidation,
                )
        }
    }
}

internal data class CanonicalAuthSnapshot(
    val revision: AuthTransitionRevision,
    val state: ProductionAuthState,
)

internal data class AuthSessionDiagnosticMetadata(
    val protocolProfile: String,
    val tokenPresent: Boolean,
)

internal data class AuthCredentialAuthority(
    val namespace: KugouSessionNamespace,
    val generation: SessionGeneration,
    val credential: AccountCredentialEnvelope,
)

internal data class AuthRevalidationReservation(
    val credentialAuthority: AuthCredentialAuthority,
    val admissionRevision: AuthTransitionRevision,
) {
    val namespace: KugouSessionNamespace get() = credentialAuthority.namespace
    val generation: SessionGeneration get() = credentialAuthority.generation
    val credential: AccountCredentialEnvelope get() = credentialAuthority.credential
}

internal data class LiteRegistrationAuthRecoveryCause(
    val accountIdentity: AccountIdentity,
    val sourceGeneration: SessionGeneration,
    val sourceRevision: AuthTransitionRevision,
    val registeredDfid: String,
    val registrationAttemptId: Long?,
)

internal data class LiteRegistrationAuthRecoveryReceipt(
    val cause: LiteRegistrationAuthRecoveryCause,
    val recoveryOperationId: Long,
    val recoveredContext: AuthenticatedRequestContext,
    val finalRevision: AuthTransitionRevision,
)

internal sealed interface AuthenticatedSessionSideEffectResult<out T> {
    data class Current<T>(val value: T) : AuthenticatedSessionSideEffectResult<T>
    data object Stale : AuthenticatedSessionSideEffectResult<Nothing>
}

class ProductionAuthController internal constructor(
    private val installIdentityOwner: InstallDeviceIdentityOwner,
    credentialStore: AccountCredentialStore,
    private val gateway: AuthProviderGateway,
    private val secureSessionValidator: SecureSessionValidator = SecureSessionValidator.Unavailable,
    internal val generationAuthority: SessionGenerationAuthority = SessionGenerationAuthority(),
    internal val commitProbe: AuthCommitProbe = AuthCommitProbe.None,
    internal val invalidationProbe: (AuthInvalidationStage) -> Unit = {},
    private val deviceRegistrationPolicy: AuthDeviceRegistrationPolicy =
        AuthDeviceRegistrationPolicy.RequireProviderRegistration,
) {
    val sessionNamespace: KugouSessionNamespace = generationAuthority.namespace
    private val credentialStore: AccountCredentialStore = credentialStore.boundTo(sessionNamespace)
    private val transitionLock = Any()
    private val dispatchCoordinator = AuthenticatedDispatchCoordinator(transitionLock, generationAuthority)
    private var transitionRevision: Long = 0L
    private var nextValidationOperationId: Long = 0L
    private var activeValidationOperationId: Long? = null
    private var activeValidationAdmissionRevision: AuthTransitionRevision? = null
    private var nextQrEpoch: Long = 0L
    private var activeQrChallenge: ActiveQrChallenge? = null
    private var nextSmsEpoch: Long = 0L
    private var activeSmsAttempt: ActiveSmsAttempt? = null

    private inline fun <T> withTransition(action: () -> T): T = try {
        synchronized(transitionLock) { action() }
    } finally {
        dispatchCoordinator.cancelDetached()
    }

    private fun advanceGenerationLocked(): SessionGeneration {
        check(Thread.holdsLock(transitionLock))
        activeValidationOperationId = null
        activeValidationAdmissionRevision = null
        invalidateSmsAttemptLocked()
        val generation = generationAuthority.advance()
        dispatchCoordinator.detachSupersededLocked()
        return generation
    }

    @Volatile
    var state: ProductionAuthState = ProductionAuthState.LoggedOut
        private set(value) {
            field = value
            transitionRevision += 1L
        }

    val sessionGeneration: SessionGeneration
        get() = generationAuthority.current()

    /** Reuse this controller's transition/enqueue lock for a narrowly scoped adapter policy. */
    internal fun dispatchAdmissionIfCurrent(expected: AuthenticatedRequestContext): AuthenticatedDispatchAdmission? =
        synchronized(transitionLock) {
            val current = (state as? ProductionAuthState.LoggedIn)?.context ?: return@synchronized null
            if (expected.accountIdentity != current.accountIdentity ||
                expected.sessionGeneration != current.sessionGeneration ||
                expected.sessionNamespace != sessionNamespace ||
                !generationAuthority.isCurrent(expected.sessionGeneration)
            ) return@synchronized null
            dispatchCoordinator.binding(expected.sessionGeneration, sessionNamespace.backend)
        }

    /**
     * Linearizes a narrow side effect with logout/session invalidation.
     *
     * Acquiring transitionLock first means the side effect completes before revocation can advance
     * the generation. If revocation wins the lock first, the captured context is stale and the
     * side effect is never entered.
     */
    internal inline fun <T> runSessionSideEffectIfCurrent(
        expected: AuthenticatedRequestContext,
        action: () -> T,
    ): AuthenticatedSessionSideEffectResult<T> = synchronized(transitionLock) {
        val current = (state as? ProductionAuthState.LoggedIn)?.context
            ?: return@synchronized AuthenticatedSessionSideEffectResult.Stale
        if (expected.sessionNamespace != sessionNamespace ||
            current.sessionNamespace != sessionNamespace ||
            current.accountIdentity != expected.accountIdentity ||
            current.sessionGeneration != expected.sessionGeneration ||
            !generationAuthority.isCurrent(expected.sessionGeneration)
        ) {
            return@synchronized AuthenticatedSessionSideEffectResult.Stale
        }
        AuthenticatedSessionSideEffectResult.Current(action())
    }

    internal fun initialRuntimeSnapshot(): CanonicalAuthSnapshot = withTransition {
        if (transitionRevision == 0L && state === ProductionAuthState.LoggedOut) {
            credentialStore.load()?.accountIdentity?.let { identity ->
                state = ProductionAuthState.Restoring(identity)
            }
        }
        snapshotLocked()
    }

    internal fun currentSnapshot(): CanonicalAuthSnapshot = withTransition {
        snapshotLocked()
    }

    private fun snapshotLocked(): CanonicalAuthSnapshot = CanonicalAuthSnapshot(
        revision = AuthTransitionRevision(transitionRevision),
        state = state,
    )

    suspend fun restore(onTransition: () -> Unit = {}) {
        val start = withTransition { beginValidationLocked(requireTransientState = false) } ?: return
        onTransition()
        executeDurableValidation(start)
    }

    internal suspend fun restoreAfterLiteDeviceRegistration(
        expected: AuthenticatedRequestContext,
        expectedRevision: AuthTransitionRevision,
        registeredDfid: String,
        registrationAttemptId: Long?,
        onTransition: () -> Unit = {},
    ): LiteRegistrationAuthRecoveryReceipt? {
        if (sessionNamespace != KugouSessionNamespace.LITE) return null
        val started = withTransition {
            val current = (state as? ProductionAuthState.LoggedIn)?.context
                ?: return@withTransition null
            val credential = credentialStore.load() ?: return@withTransition null
            if (
                current.accountIdentity != expected.accountIdentity ||
                current.sessionGeneration != expected.sessionGeneration ||
                current.sessionNamespace != expected.sessionNamespace ||
                !generationAuthority.isCurrent(expected.sessionGeneration) ||
                credential.accountIdentity != expected.accountIdentity ||
                AuthTransitionRevision(transitionRevision) != expectedRevision
            ) {
                return@withTransition null
            }
            val restoreStart = beginValidationLocked(requireTransientState = false)
                ?: return@withTransition null
            LiteRegistrationRecoveryStart(
                cause = LiteRegistrationAuthRecoveryCause(
                    accountIdentity = expected.accountIdentity,
                    sourceGeneration = expected.sessionGeneration,
                    sourceRevision = expectedRevision,
                    registeredDfid = registeredDfid,
                    registrationAttemptId = registrationAttemptId,
                ),
                restoreStart = restoreStart,
            )
        } ?: return null

        onTransition()
        val commit = executeDurableValidation(started.restoreStart) ?: return null
        return withTransition {
            val current = (state as? ProductionAuthState.LoggedIn)?.context
                ?: return@withTransition null
            if (
                commit.operationId != started.restoreStart.operationId ||
                current != commit.context ||
                current.accountIdentity != started.cause.accountIdentity ||
                current.sessionNamespace != sessionNamespace ||
                current.deviceContext.dfid != started.cause.registeredDfid ||
                !generationAuthority.isCurrent(current.sessionGeneration) ||
                AuthTransitionRevision(transitionRevision) != commit.revision
            ) {
                return@withTransition null
            }
            LiteRegistrationAuthRecoveryReceipt(
                cause = started.cause,
                recoveryOperationId = commit.operationId,
                recoveredContext = current,
                finalRevision = commit.revision,
            )
        }
    }

    internal fun revalidationReservationOrNull(): AuthRevalidationReservation? = withTransition {
        val unavailable = state as? ProductionAuthState.ValidationUnavailable ?: return@withTransition null
        if (!unavailable.error.isRetryableSessionValidationFailure()) return@withTransition null
        val credential = credentialStore.load() ?: return@withTransition null
        if (credential.accountIdentity != unavailable.accountIdentity) return@withTransition null
        AuthRevalidationReservation(
            credentialAuthority = AuthCredentialAuthority(
                namespace = sessionNamespace,
                generation = generationAuthority.current(),
                credential = credential,
            ),
            admissionRevision = AuthTransitionRevision(transitionRevision),
        )
    }

    /**
     * Read-only currentness check for a captured revalidation authority. Unlike retry admission,
     * this remains true while the reservation's own operation is Restoring or Validating.
     */
    internal fun isRevalidationAuthorityCurrent(reservation: AuthRevalidationReservation): Boolean =
        withTransition {
            if (reservation.namespace != sessionNamespace ||
                !generationAuthority.isCurrent(reservation.generation) ||
                credentialStore.load() != reservation.credential
            ) return@withTransition false
            val identity = reservation.credential.accountIdentity
            when (val current = state) {
                is ProductionAuthState.ValidationUnavailable ->
                    current.accountIdentity == identity &&
                        current.error.isRetryableSessionValidationFailure() &&
                        AuthTransitionRevision(transitionRevision) == reservation.admissionRevision

                is ProductionAuthState.Restoring ->
                    current.accountIdentity == identity &&
                        activeValidationOperationId != null &&
                        activeValidationAdmissionRevision == reservation.admissionRevision

                is ProductionAuthState.Validating ->
                    current.accountIdentity == identity &&
                        activeValidationOperationId != null &&
                        activeValidationAdmissionRevision == reservation.admissionRevision

                else -> false
            }
        }

    internal suspend fun revalidate(
        reservation: AuthRevalidationReservation,
        onTransition: () -> Unit = {},
    ): Boolean {
        val start = withTransition {
            if (!isRevalidationReservationCurrentLocked(reservation)) return@withTransition null
            beginValidationLocked(requireTransientState = true)
        } ?: return false
        onTransition()
        executeDurableValidation(start)
        return true
    }

    private fun isRevalidationReservationCurrentLocked(
        reservation: AuthRevalidationReservation,
    ): Boolean {
        check(Thread.holdsLock(transitionLock))
        val unavailable = state as? ProductionAuthState.ValidationUnavailable ?: return false
        return reservation.namespace == sessionNamespace &&
            generationAuthority.isCurrent(reservation.generation) &&
            credentialStore.load() == reservation.credential &&
            unavailable.accountIdentity == reservation.credential.accountIdentity &&
            AuthTransitionRevision(transitionRevision) == reservation.admissionRevision
    }

    private fun beginValidationLocked(requireTransientState: Boolean): RestoreStart? {
        check(Thread.holdsLock(transitionLock))
        if (requireTransientState) {
            val unavailable = state as? ProductionAuthState.ValidationUnavailable ?: return null
            if (!unavailable.error.isRetryableSessionValidationFailure()) return null
        }
        val credential = credentialStore.load()
        if (credential == null) {
            activeValidationOperationId = null
            activeValidationAdmissionRevision = null
            state = ProductionAuthState.LoggedOut
            return null
        }
        if (requireTransientState) {
            val unavailable = state as ProductionAuthState.ValidationUnavailable
            if (unavailable.accountIdentity != credential.accountIdentity) return null
        }
        if (state is ProductionAuthState.LoggedIn) {
            // Re-entering validation revokes the previously issued executor immediately. A durable
            // credential remains retained, but it is not authenticated authority while validation runs.
            advanceGenerationLocked()
        }
        val operationId = ++nextValidationOperationId
        activeValidationOperationId = operationId
        val admissionRevision = if (requireTransientState) {
            AuthTransitionRevision(transitionRevision)
        } else {
            null
        }
        activeValidationAdmissionRevision = admissionRevision
        state = ProductionAuthState.Restoring(credential.accountIdentity)
        return RestoreStart(
            credential = credential,
            generation = generationAuthority.current(),
            namespace = sessionNamespace,
            operationId = operationId,
            admissionRevision = admissionRevision,
        )
    }

    private suspend fun executeDurableValidation(start: RestoreStart): ValidationCommit? {
        return try {
            executeDurableValidationCurrent(start)
        } catch (cancelled: CancellationException) {
            withTransition {
                if (isValidationCurrentLocked(start)) {
                    activeValidationOperationId = null
                    activeValidationAdmissionRevision = null
                    state = ProductionAuthState.ValidationUnavailable(
                        start.credential.accountIdentity,
                        AuthFailure.SecureValidationUnavailable,
                    )
                }
            }
            throw cancelled
        }
    }

    private suspend fun executeDurableValidationCurrent(start: RestoreStart): ValidationCommit? {
        if (!secureSessionValidator.isConfiguredByEvidence) {
            withTransition {
                if (!isValidationCurrentLocked(start)) return@withTransition
                activeValidationOperationId = null
                activeValidationAdmissionRevision = null
                state = ProductionAuthState.ValidationUnavailable(
                    start.credential.accountIdentity,
                    AuthFailure.SecureValidationUnavailable,
                )
            }
            return null
        }

        val initialDevice = installIdentityOwner.getOrCreate()
        val mayRegister = withTransition { isValidationCurrentLocked(start) }
        if (!mayRegister) return null
        val device = when (
            val registration = registerDeviceIfNeeded(
                initialDevice,
                start.credential,
                AuthDeviceRegistrationUse.RestoreValidation,
            )
        ) {
            is AuthGatewayResult.Success -> registration.value
            is AuthGatewayResult.Failure -> {
                withTransition {
                    if (!isValidationCurrentLocked(start)) return@withTransition
                    activeValidationOperationId = null
                    activeValidationAdmissionRevision = null
                    handleRegistrationFailureLocked(start.credential.accountIdentity, registration.error)
                }
                return null
            }
        }
        val mayValidate = withTransition {
            if (!isValidationCurrentLocked(start)) {
                false
            } else {
                state = ProductionAuthState.Validating(start.credential.accountIdentity)
                true
            }
        }
        if (!mayValidate) return null

        return when (val result = secureSessionValidator.validate(start.credential, device)) {
            is AuthGatewayResult.Success -> {
                commitProbe.beforeCommit(AuthCommitKind.RestoreValidation, result.value.accountIdentity)
                val providerExecutor = gateway.authenticatedExecutor(result.value, device)
                withTransition {
                    if (!isValidationCurrentLocked(start)) return@withTransition null
                    activeValidationOperationId = null
                    activeValidationAdmissionRevision = null
                    acceptValidatedCredentialLocked(
                        expectedIdentity = start.credential.accountIdentity,
                        candidate = result.value,
                        device = device,
                        providerExecutor = providerExecutor,
                    )
                    val context = (state as? ProductionAuthState.LoggedIn)?.context
                        ?: return@withTransition null
                    ValidationCommit(
                        operationId = start.operationId,
                        context = context,
                        revision = AuthTransitionRevision(transitionRevision),
                    )
                }
            }

            is AuthGatewayResult.Failure -> {
                withTransition {
                    if (!isValidationCurrentLocked(start)) return@withTransition
                    activeValidationOperationId = null
                    activeValidationAdmissionRevision = null
                    handleValidationFailureLocked(start.credential.accountIdentity, result.error)
                }
                null
            }
        }
    }

    private fun isValidationCurrentLocked(start: RestoreStart): Boolean {
        check(Thread.holdsLock(transitionLock))
        return activeValidationOperationId == start.operationId &&
            activeValidationAdmissionRevision == start.admissionRevision &&
            start.namespace == sessionNamespace &&
            generationAuthority.isCurrent(start.generation) &&
            credentialStore.load() == start.credential &&
            start.credential.accountIdentity == when (val current = state) {
                is ProductionAuthState.Restoring -> current.accountIdentity
                is ProductionAuthState.Validating -> current.accountIdentity
                else -> return false
            }
    }

    suspend fun registerDeviceIfNeeded(): AuthGatewayResult<InstallDeviceIdentity> {
        val device = installIdentityOwner.getOrCreate()
        val credential = withTransition { credentialStore.load() }
        return registerDeviceIfNeeded(device, credential, AuthDeviceRegistrationUse.Explicit)
    }

    private suspend fun registerDeviceIfNeeded(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
        use: AuthDeviceRegistrationUse,
    ): AuthGatewayResult<InstallDeviceIdentity> {
        if (device.dfid?.let(com.wenking.samoyedmusic.core.lite.LiteDfidRules::isValid) == true) {
            return AuthGatewayResult.Success(device)
        }
        if (deviceRegistrationPolicy.mayUseStableIdentityWithoutProviderRegistration(use, credential)) {
            return AuthGatewayResult.Success(device)
        }
        val result = gateway.registerDevice(device, credential)
        return when (result) {
            is AuthGatewayResult.Success -> AuthGatewayResult.Success(
                installIdentityOwner.updateDfid(result.value.dfid),
            )
            is AuthGatewayResult.Failure -> result
        }
    }

    suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> {
        val reservation = withTransition {
            val generation = generationAuthority.current()
            val epoch = ++nextQrEpoch
            activeQrChallenge = ActiveQrChallenge(epoch = epoch, key = null)
            QrReservation(generation, epoch)
        }
        val result = gateway.createQrChallenge(installIdentityOwner.getOrCreate())
        return withTransition {
            if (!generationAuthority.isCurrent(reservation.generation)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            val active = activeQrChallenge
            if (active?.epoch != reservation.epoch || active.key != null) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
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
        val operationGeneration = withTransition {
            if (!isCurrentQrChallengeLocked(challenge)) {
                return AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            generationAuthority.current()
        }
        val device = installIdentityOwner.getOrCreate()
        val result = gateway.pollQrChallenge(challenge, device)

        val authorized = (result as? AuthGatewayResult.Success)?.value as? QrPollResult.Authorized
        if (authorized != null) {
            commitProbe.beforeCommit(AuthCommitKind.QrAuthorization, authorized.credential.accountIdentity)
            val preRegistrationFailure = withTransition {
                when {
                    !generationAuthority.isCurrent(operationGeneration) -> AuthFailure.ReAuthRequired
                    !isCurrentQrChallengeLocked(challenge) -> AuthFailure.ChallengeExpired
                    else -> null
                }
            }
            if (preRegistrationFailure != null) return AuthGatewayResult.Failure(preRegistrationFailure)
        }
        val registration = authorized?.let {
            registerDeviceIfNeeded(device, it.credential, AuthDeviceRegistrationUse.QrAuthorization)
        }
        val finalDevice = (registration as? AuthGatewayResult.Success)?.value
        val providerExecutor = if (authorized != null && finalDevice != null) {
            gateway.authenticatedExecutor(authorized.credential, finalDevice)
        } else null

        return withTransition {
            if (!generationAuthority.isCurrent(operationGeneration)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            if (!isCurrentQrChallengeLocked(challenge)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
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
                        when (val registered = requireNotNull(registration)) {
                            is AuthGatewayResult.Success -> {
                                acceptNewLoginCredentialLocked(
                                    credential = value.credential,
                                    device = registered.value,
                                    providerExecutor = requireNotNull(providerExecutor),
                                )
                                result
                            }
                            is AuthGatewayResult.Failure -> {
                                credentialStore.replace(value.credential)
                                handleRegistrationFailureLocked(value.credential.accountIdentity, registered.error)
                                AuthGatewayResult.Failure(registered.error)
                            }
                        }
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
        val reservation = withTransition {
            val generation = generationAuthority.current()
            val epoch = ++nextSmsEpoch
            activeSmsAttempt = ActiveSmsAttempt(epoch, phone.digits, generation)
            SmsReservation(generation, epoch, phone.digits)
        }
        val result = gateway.sendSmsCode(phone, installIdentityOwner.getOrCreate())
        return withTransition {
            if (!generationAuthority.isCurrent(reservation.generation)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            if (!isCurrentSmsAttemptLocked(reservation)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            if (result is AuthGatewayResult.Failure) {
                activeSmsAttempt = null
                publishInteractiveFailureLocked(result.error, null)
            }
            result
        }
    }

    suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        require(verificationCode.isNotBlank()) { "Verification code must be nonblank." }
        val reservation = withTransition {
            val generation = generationAuthority.current()
            val existing = activeSmsAttempt
            if (
                existing != null &&
                existing.phoneDigits == phone.digits &&
                existing.generation == generation
            ) {
                SmsReservation(generation, existing.epoch, phone.digits)
            } else {
                val epoch = ++nextSmsEpoch
                activeSmsAttempt = ActiveSmsAttempt(epoch, phone.digits, generation)
                SmsReservation(generation, epoch, phone.digits)
            }
        }
        val device = installIdentityOwner.getOrCreate()
        val result = gateway.loginBySms(phone, verificationCode, device)

        if (result is AuthGatewayResult.Failure) {
            return withTransition {
                if (!generationAuthority.isCurrent(reservation.generation)) {
                    return@withTransition AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
                }
                if (!isCurrentSmsAttemptLocked(reservation)) {
                    return@withTransition AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
                }
                publishInteractiveFailureLocked(result.error, null)
                result
            }
        }
        val credential = (result as AuthGatewayResult.Success).value
        val mayRegister = withTransition {
            generationAuthority.isCurrent(reservation.generation) && isCurrentSmsAttemptLocked(reservation)
        }
        if (!mayRegister) return AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
        commitProbe.beforeCommit(AuthCommitKind.NewLogin, credential.accountIdentity)
        val registration = registerDeviceIfNeeded(device, credential, AuthDeviceRegistrationUse.SmsLogin)
        val providerExecutor = (registration as? AuthGatewayResult.Success)?.let {
            gateway.authenticatedExecutor(credential, it.value)
        }

        return withTransition {
            if (!generationAuthority.isCurrent(reservation.generation)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ReAuthRequired)
            }
            if (!isCurrentSmsAttemptLocked(reservation)) {
                return@withTransition AuthGatewayResult.Failure(AuthFailure.ChallengeExpired)
            }
            when (registration) {
                is AuthGatewayResult.Success -> {
                    activeSmsAttempt = null
                    acceptNewLoginCredentialLocked(
                        credential = credential,
                        device = registration.value,
                        providerExecutor = requireNotNull(providerExecutor),
                    )
                    result
                }
                is AuthGatewayResult.Failure -> {
                    credentialStore.replace(credential)
                    handleRegistrationFailureLocked(credential.accountIdentity, registration.error)
                    AuthGatewayResult.Failure(registration.error)
                }
            }
        }
    }

    fun cancelSmsAttempt() {
        withTransition { invalidateSmsAttemptLocked() }
    }

    fun logout() {
        withTransition {
            advanceGenerationLocked()
            invalidateQrChallengeLocked()
            credentialStore.clear()
            state = ProductionAuthState.LoggedOut
        }
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation) {
        withTransition {
            val identity = credentialStore.load()?.accountIdentity
            advanceGenerationLocked()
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
    ): ProviderSessionInvalidationResult = withTransition {
        fun matchesCurrent(): Boolean {
            val current = (state as? ProductionAuthState.LoggedIn)?.context ?: return false
            return expected.sessionNamespace == sessionNamespace &&
                current.sessionNamespace == sessionNamespace &&
                current.accountIdentity == expected.accountIdentity &&
                current.sessionGeneration == expected.sessionGeneration &&
                generationAuthority.isCurrent(expected.sessionGeneration) &&
                credentialStore.load()?.accountIdentity == expected.accountIdentity
        }

        if (!matchesCurrent()) return@withTransition ProviderSessionInvalidationResult.Stale
        invalidationProbe(AuthInvalidationStage.CURRENT_MATCHED)
        if (!matchesCurrent()) return@withTransition ProviderSessionInvalidationResult.Stale

        advanceGenerationLocked()
        invalidateQrChallengeLocked()
        credentialStore.clear()
        val error = when (reason) {
            ProviderSessionInvalidation.Revoked -> AuthFailure.ProviderSessionRevoked
            ProviderSessionInvalidation.RemoteDeviceKick -> AuthFailure.RemoteDeviceKick
        }
        state = ProductionAuthState.ReAuthRequired(expected.accountIdentity, error)
        ProviderSessionInvalidationResult.Invalidated
    }

    /** A typed private-read denial may invalidate only the exact currently logged-in authority. */
    fun reportAccountReadAuthorizationFailureIfCurrent(
        expected: AuthenticatedRequestContext,
        error: AuthFailure,
    ): Boolean = withTransition {
        if (error != AuthFailure.SessionExpired && error !is AuthFailure.RiskVerificationRequired) return@withTransition false
        val current = (state as? ProductionAuthState.LoggedIn)?.context ?: return@withTransition false
        if (expected.sessionNamespace != sessionNamespace ||
            current.sessionNamespace != sessionNamespace ||
            current.accountIdentity != expected.accountIdentity ||
            current.sessionGeneration != expected.sessionGeneration ||
            !generationAuthority.isCurrent(expected.sessionGeneration) ||
            credentialStore.load()?.accountIdentity != expected.accountIdentity
        ) return@withTransition false
        advanceGenerationLocked()
        invalidateQrChallengeLocked()
        state = if (error is AuthFailure.RiskVerificationRequired) {
            ProductionAuthState.RiskVerificationRequired(expected.accountIdentity, error)
        } else {
            credentialStore.clear()
            ProductionAuthState.ReAuthRequired(expected.accountIdentity, error)
        }
        true
    }

    internal fun credentialSnapshotForTesting(): AccountCredentialEnvelope? =
        withTransition { credentialStore.load() }

    internal fun diagnosticMetadataIfCurrent(
        expected: AuthenticatedRequestContext,
    ): AuthSessionDiagnosticMetadata? = withTransition {
        val loggedIn = state as? ProductionAuthState.LoggedIn ?: return@withTransition null
        if (
            loggedIn.context.accountIdentity != expected.accountIdentity ||
            loggedIn.context.sessionGeneration != expected.sessionGeneration
        ) return@withTransition null
        val credential = credentialStore.load()
            ?.takeIf { it.accountIdentity == expected.accountIdentity }
            ?: return@withTransition null
        AuthSessionDiagnosticMetadata(
            protocolProfile = credential.protocolProfile,
            tokenPresent = credential.token.isNotBlank(),
        )
    }

    private fun acceptValidatedCredentialLocked(
        expectedIdentity: AccountIdentity,
        candidate: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        providerExecutor: AuthenticatedRequestExecutor,
    ) {
        if (candidate.accountIdentity != expectedIdentity) {
            credentialStore.clear()
            advanceGenerationLocked()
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

    /**
     * A successful external 529 registration changes only device authority. Rebind it to the
     * exact still-current session without creating a new session generation, so an account write
     * can continue once while logout/relogin or account replacement still invalidates it.
     */
    internal fun rebindRegisteredDeviceIfCurrent(
        expected: AuthenticatedRequestContext,
    ): AuthenticatedRequestContext? = withTransition {
        val current = (state as? ProductionAuthState.LoggedIn)?.context ?: return@withTransition null
        val credential = credentialStore.load() ?: return@withTransition null
        if (
            expected.sessionNamespace != sessionNamespace ||
            current.accountIdentity != expected.accountIdentity ||
            current.sessionGeneration != expected.sessionGeneration ||
            current.sessionNamespace != expected.sessionNamespace ||
            !generationAuthority.isCurrent(expected.sessionGeneration) ||
            credential.accountIdentity != expected.accountIdentity
        ) return@withTransition null

        val device = installIdentityOwner.getOrCreate()
        if (device.dfid?.let(com.wenking.samoyedmusic.core.lite.LiteDfidRules::isValid) != true) {
            return@withTransition null
        }
        val rebound = loggedInContextLocked(
            credential = credential,
            device = device,
            generation = expected.sessionGeneration,
            providerExecutor = gateway.authenticatedExecutor(credential, device),
        )
        state = ProductionAuthState.LoggedIn(rebound)
        rebound
    }

    private fun publishLoggedInLocked(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        providerExecutor: AuthenticatedRequestExecutor,
    ) {
        val generation = advanceGenerationLocked()
        state = ProductionAuthState.LoggedIn(
            loggedInContextLocked(credential, device, generation, providerExecutor),
        )
    }

    private fun loggedInContextLocked(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        generation: SessionGeneration,
        providerExecutor: AuthenticatedRequestExecutor,
    ): AuthenticatedRequestContext {
        check(Thread.holdsLock(transitionLock))
        val generationGuardedExecutor = AuthenticatedRequestExecutor { request ->
            if (!generationAuthority.isCurrent(generation)) {
                return@AuthenticatedRequestExecutor staleAuthenticatedResponse()
            }
            if (KugouSessionNamespace.fromBackend(request.backend) != sessionNamespace) {
                return@AuthenticatedRequestExecutor authenticatedAuthorityMismatchResponse()
            }
            val response = if (providerExecutor is DispatchAwareAuthenticatedExecutor) {
                providerExecutor.executeBound(request, dispatchCoordinator.binding(generation, request.backend))
            } else {
                providerExecutor.execute(request)
            }
            if (generationAuthority.isCurrent(generation)) response else staleAuthenticatedResponse()
        }
        return AuthenticatedRequestContext(
            accountIdentity = credential.accountIdentity,
            sessionGeneration = generation,
            provider = credential.accountIdentity.provider,
            deviceContext = device.authenticatedDeviceContext(),
            executor = generationGuardedExecutor,
            sessionNamespace = sessionNamespace,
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

            AuthFailure.SecureValidationUnavailable ->
                state = ProductionAuthState.ValidationUnavailable(identity, error)

            AuthFailure.InvalidCredentials,
            AuthFailure.SessionExpired,
            AuthFailure.ReAuthRequired,
            AuthFailure.ProviderSessionRevoked,
            AuthFailure.RemoteDeviceKick,
            AuthFailure.AccountIdentityMismatch,
            AuthFailure.ChallengeExpired,
            -> {
                credentialStore.clear()
                advanceGenerationLocked()
                invalidateQrChallengeLocked()
                state = ProductionAuthState.ReAuthRequired(identity, error)
            }

            is AuthFailure.RiskVerificationRequired ->
                state = ProductionAuthState.RiskVerificationRequired(identity, error)

            is AuthFailure.DeviceValidationRequired ->
                state = ProductionAuthState.DeviceValidationRequired(identity, error)
        }
    }

    private fun handleRegistrationFailureLocked(identity: AccountIdentity, error: AuthFailure) {
        state = when (error) {
            is AuthFailure.RiskVerificationRequired -> ProductionAuthState.RiskVerificationRequired(identity, error)
            is AuthFailure.DeviceValidationRequired -> ProductionAuthState.DeviceValidationRequired(identity, error)
            else -> ProductionAuthState.ValidationUnavailable(identity, error)
        }
    }

    private fun publishInteractiveFailureLocked(error: AuthFailure, identity: AccountIdentity?) {
        if (
            identity == null &&
            (state is ProductionAuthState.Restoring || state is ProductionAuthState.Validating ||
                (state is ProductionAuthState.LoggedIn &&
                    credentialStore.load()?.accountIdentity ==
                        (state as ProductionAuthState.LoggedIn).context.accountIdentity) ||
                (state is ProductionAuthState.ValidationUnavailable &&
                    (state as ProductionAuthState.ValidationUnavailable).error.isRetryableSessionValidationFailure() &&
                    credentialStore.load()?.accountIdentity ==
                        (state as ProductionAuthState.ValidationUnavailable).accountIdentity))
        ) {
            // QR polling/SMS transport failures are returned to their caller, but they do not own
            // credential authority and must not supersede a current durable-validation operation.
            return
        }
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

    private fun invalidateSmsAttemptLocked() {
        check(Thread.holdsLock(transitionLock))
        activeSmsAttempt = null
        nextSmsEpoch += 1L
    }

    private fun isCurrentSmsAttemptLocked(reservation: SmsReservation): Boolean {
        check(Thread.holdsLock(transitionLock))
        val active = activeSmsAttempt ?: return false
        return active.epoch == reservation.epoch &&
            active.phoneDigits == reservation.phoneDigits &&
            active.generation == reservation.generation
    }

    private data class RestoreStart(
        val credential: AccountCredentialEnvelope,
        val generation: SessionGeneration,
        val namespace: KugouSessionNamespace,
        val operationId: Long,
        val admissionRevision: AuthTransitionRevision?,
    )

    private data class LiteRegistrationRecoveryStart(
        val cause: LiteRegistrationAuthRecoveryCause,
        val restoreStart: RestoreStart,
    )

    private data class ValidationCommit(
        val operationId: Long,
        val context: AuthenticatedRequestContext,
        val revision: AuthTransitionRevision,
    )

    private data class QrReservation(
        val generation: SessionGeneration,
        val epoch: Long,
    )

    private data class ActiveQrChallenge(
        val epoch: Long,
        val key: String?,
    )

    private data class SmsReservation(
        val generation: SessionGeneration,
        val epoch: Long,
        val phoneDigits: String,
    )

    private data class ActiveSmsAttempt(
        val epoch: Long,
        val phoneDigits: String,
        val generation: SessionGeneration,
    )
}
