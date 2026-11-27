package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import com.wenking.samoyedmusic.core.lite.LiteDeviceRegistrationReceipt
import com.wenking.samoyedmusic.core.lite.LiteDfidRules
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult
import com.wenking.samoyedmusic.core.lite.MidProvenance
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouStandardSecureSessionValidator
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ProductionMediaAuthAvailability {
    data class Available(val context: AuthenticatedRequestContext) : ProductionMediaAuthAvailability
    data object Restoring : ProductionMediaAuthAvailability
    data object LoggedOut : ProductionMediaAuthAvailability
    data class ReAuthRequired(val error: AuthFailure) : ProductionMediaAuthAvailability
    data class TransientFailure(val error: AuthFailure) : ProductionMediaAuthAvailability
}

internal fun interface AuthRuntimePublicationProbe {
    fun beforePublish(state: ProductionAuthState)

    companion object {
        val None = AuthRuntimePublicationProbe { }
    }
}

internal fun interface AuthValidationJobReservationProbe {
    fun afterReservation()

    companion object {
        val None = AuthValidationJobReservationProbe { }
    }
}

internal fun interface AuthValidationJobCompletionProbe {
    suspend fun afterOutcomePublished()

    companion object {
        val None = AuthValidationJobCompletionProbe { }
    }
}

/**
 * Process/application-scoped projection of the canonical production Auth controller.
 *
 * Durable credentials remain owned by [AccountCredentialStore] through [ProductionAuthController].
 * This runtime exposes only validated request context to long-lived consumers and never becomes a
 * second credential/session authority.
 */
class ProductionAuthRuntime internal constructor(
    private val controller: ProductionAuthController,
    private val scope: CoroutineScope,
    private val publicationProbe: AuthRuntimePublicationProbe = AuthRuntimePublicationProbe.None,
    private val dispatchRegistryFactory: (ProductionAuthRuntime) -> KugouRuntimeSessionRegistry =
        KugouRuntimeSessionRegistry::production,
    private val restoreOnConstruction: Boolean = true,
    private val revalidationPolicy: AuthRevalidationPolicy = AuthRevalidationPolicy(),
    private val monotonicTimeMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val validationJobReservationProbe: AuthValidationJobReservationProbe =
        AuthValidationJobReservationProbe.None,
    private val validationJobCompletionProbe: AuthValidationJobCompletionProbe =
        AuthValidationJobCompletionProbe.None,
) {
    val sessionNamespace: KugouSessionNamespace
        get() = controller.sessionNamespace

    internal val generationAuthority: SessionGenerationAuthority
        get() = controller.generationAuthority

    private val initialSnapshot = controller.initialRuntimeSnapshot()
    private val publicationLock = Any()
    private var lastPublishedSnapshot = initialSnapshot
    // Owned once at the same process lifetime as this namespace-local runtime.
    private val dispatchRegistry: KugouRuntimeSessionRegistry by lazy { dispatchRegistryFactory(this) }
    internal val dispatchResolver: KugouAuthenticatedDispatchResolver by lazy {
        KugouAuthenticatedDispatchResolver(dispatchRegistry)
    }
    private val mutableState = MutableStateFlow(dispatchState(initialSnapshot.state))
    val state: StateFlow<ProductionAuthState> = mutableState.asStateFlow()

    val authenticatedRequestContext: AuthenticatedRequestContext?
        get() = (mutableState.value as? ProductionAuthState.LoggedIn)?.context

    internal fun currentAuthTransitionRevision(): Long =
        controller.currentSnapshot().revision.value

    val loginOperations: ProductionLoginOperations = object : ProductionLoginOperations {
        override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> =
            controller.createQrChallenge().also { publishAndReconcileInteractiveAuth() }

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
        ): AuthGatewayResult<QrPollResult> =
            controller.pollQrChallenge(challenge).also { publishAndReconcileInteractiveAuth() }

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
        ): AuthGatewayResult<SmsSendReceipt> =
            controller.sendSmsCode(phone).also { publishAndReconcileInteractiveAuth() }

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            controller.loginBySms(phone, verificationCode).also { publishAndReconcileInteractiveAuth() }

        override fun cancelSmsAttempt() = controller.cancelSmsAttempt()
    }

    private val restoreStarted = AtomicBoolean(false)
    private val validationJobLock = Any()
    private var validationJob: Job? = null
    private var validationJobReservation: AuthRevalidationReservation? = null
    private var validationAttemptStarted = false
    private var pendingRevalidation = false
    private var retryAuthority: AuthCredentialAuthority? = null
    private var consecutiveTransientFailures = 0
    private var nextRevalidationAtMillis = 0L
    private val liteRegistrationRecoveryMutex = Mutex()
    @Volatile
    private var activeLiteRegistrationRecoveryCause: LiteRegistrationAuthRecoveryCause? = null
    private var lastLiteRegistrationRecoveryReceipt: LiteRegistrationAuthRecoveryReceipt? = null

    init {
        if (restoreOnConstruction) startRestore()
    }

    internal fun startRestore() {
        if (!restoreStarted.compareAndSet(false, true)) return
        launchValidation(delayMillis = 0L, bootstrap = true, reservation = null)
    }

    internal fun isLiteRegistrationRecoveryInFlight(
        accountIdentity: AccountIdentity,
        sourceGeneration: SessionGeneration,
    ): Boolean {
        val cause = activeLiteRegistrationRecoveryCause ?: return false
        return cause.accountIdentity == accountIdentity &&
            cause.sourceGeneration == sourceGeneration
    }

    internal fun isLiteRegistrationRecoveryContinuation(
        accountIdentity: AccountIdentity,
        sourceGeneration: SessionGeneration,
        current: AuthenticatedRequestContext?,
    ): Boolean {
        val active = activeLiteRegistrationRecoveryCause
        if (
            current == null &&
            active?.accountIdentity == accountIdentity &&
            active.sourceGeneration == sourceGeneration
        ) {
            return true
        }
        val receipt = lastLiteRegistrationRecoveryReceipt ?: return false
        return receipt.cause.accountIdentity == accountIdentity &&
            receipt.cause.sourceGeneration == sourceGeneration &&
            current != null &&
            current == receipt.recoveredContext &&
            authenticatedRequestContext == receipt.recoveredContext &&
            currentAuthTransitionRevision() == receipt.finalRevision.value
    }

    /**
     * Revalidates the exact Lite session that requested device registration and returns a causal
     * receipt for that restore operation. The receipt is reusable only while its recovered context
     * is still the live authority; logout/relogin/account switch cannot satisfy this contract.
     */
    internal suspend fun recoverAfterLiteDeviceRegistration(
        expected: AuthenticatedRequestContext,
        expectedRevision: Long,
        registration: LiteDeviceRegistrationReceipt,
    ): LiteRegistrationAuthRecoveryReceipt? {
        require(sessionNamespace == KugouSessionNamespace.LITE)
        if (registration.result !in setOf(
                LiteProductionRegistrationResult.PROVIDER_ACCEPTED,
                LiteProductionRegistrationResult.ALREADY_REGISTERED,
            )
        ) {
            return null
        }
        val registeredDfid = registration.registeredDfid
            ?.takeIf(LiteDfidRules::isValid)
            ?: return null
        val cause = LiteRegistrationAuthRecoveryCause(
            accountIdentity = expected.accountIdentity,
            sourceGeneration = expected.sessionGeneration,
            sourceRevision = AuthTransitionRevision(expectedRevision),
            registeredDfid = registeredDfid,
            registrationAttemptId = registration.registrationAttemptId,
        )
        return liteRegistrationRecoveryMutex.withLock {
            lastLiteRegistrationRecoveryReceipt
                ?.takeIf { receipt ->
                    receipt.cause == cause &&
                        authenticatedRequestContext == receipt.recoveredContext &&
                        currentAuthTransitionRevision() == receipt.finalRevision.value
                }
                ?.let { return@withLock it }

            activeLiteRegistrationRecoveryCause = cause
            try {
                val controllerReceipt = controller.restoreAfterLiteDeviceRegistration(
                    expected = expected,
                    expectedRevision = cause.sourceRevision,
                    registeredDfid = registeredDfid,
                    registrationAttemptId = registration.registrationAttemptId,
                    onTransition = { publishControllerState() },
                ) ?: return@withLock null
                val publishedContext = publishControllerState() ?: return@withLock null
                if (
                    publishedContext.accountIdentity != controllerReceipt.cause.accountIdentity ||
                    publishedContext.sessionGeneration != controllerReceipt.recoveredContext.sessionGeneration ||
                    publishedContext.sessionNamespace != controllerReceipt.recoveredContext.sessionNamespace ||
                    publishedContext.deviceContext != controllerReceipt.recoveredContext.deviceContext ||
                    currentAuthTransitionRevision() != controllerReceipt.finalRevision.value
                ) {
                    return@withLock null
                }
                controllerReceipt.copy(
                    recoveredContext = publishedContext,
                ).also { receipt ->
                    lastLiteRegistrationRecoveryReceipt = receipt
                }
            } finally {
                if (activeLiteRegistrationRecoveryCause == cause) {
                    activeLiteRegistrationRecoveryCause = null
                }
            }
        }
    }

    fun requestRevalidation(@Suppress("UNUSED_PARAMETER") trigger: AuthRevalidationTrigger): Boolean {
        synchronized(validationJobLock) {
            activeValidationAdmissionLocked()?.let { return it }
            val current = mutableState.value as? ProductionAuthState.ValidationUnavailable ?: return false
            if (!current.error.isRetryableSessionValidationFailure()) return false
        }
        val reservation = controller.revalidationReservationOrNull() ?: return false
        val waitMillis = synchronized(validationJobLock) {
            activeValidationAdmissionLocked()?.let { return it }
            bindRetryReservationLocked(reservation)
            (nextRevalidationAtMillis - monotonicTimeMillis()).coerceAtLeast(0L)
        }
        return launchValidation(waitMillis, bootstrap = false, reservation = reservation)
    }

    /**
     * Returns null when no validation Job is reserved. Otherwise returns whether the current
     * trigger was coalesced for the active attempt. State and Job phase are inspected under the
     * same lock so publication/finally cannot create a lost-regain window.
     */
    private fun activeValidationAdmissionLocked(): Boolean? {
        check(Thread.holdsLock(validationJobLock))
        if (validationJob == null) return null
        val current = mutableState.value
        val mayNeedFollowUp = current is ProductionAuthState.Restoring ||
            current is ProductionAuthState.Validating ||
            (
                validationAttemptStarted &&
                    current is ProductionAuthState.ValidationUnavailable &&
                    current.error.isRetryableSessionValidationFailure()
                )
        if (mayNeedFollowUp) pendingRevalidation = true
        return mayNeedFollowUp
    }

    private fun launchValidation(
        delayMillis: Long,
        bootstrap: Boolean,
        reservation: AuthRevalidationReservation?,
    ): Boolean {
        val job = synchronized(validationJobLock) {
            if (validationJob != null) return false
            scope.launch(start = CoroutineStart.LAZY) {
                var completedByThisJob = false
                try {
                    if (delayMillis > 0L) delay(delayMillis)
                    val runningJob = coroutineContext[Job]
                    synchronized(validationJobLock) {
                        if (validationJob === runningJob) validationAttemptStarted = true
                    }
                    val executed = if (bootstrap) {
                        controller.restore()
                        true
                    } else {
                        controller.revalidate(requireNotNull(reservation), ::publishControllerState)
                    }
                    publishControllerState()
                    if (executed) recordValidationOutcome()
                    if (!bootstrap) validationJobCompletionProbe.afterOutcomePublished()
                } catch (cancelled: CancellationException) {
                    publishControllerState()
                    recordValidationOutcome()
                    throw cancelled
                } finally {
                    try {
                        // Revision-fenced publication of canonical state only; this cannot replace a
                        // newer success, logout, or credential replacement with a cancellation result.
                        publishControllerState()
                    } finally {
                        val completedJob = coroutineContext[Job]
                        val followUp = synchronized(validationJobLock) {
                            if (validationJob === completedJob) {
                                validationJob = null
                                validationJobReservation = null
                                validationAttemptStarted = false
                                completedByThisJob = true
                                pendingRevalidation.also { pendingRevalidation = false }
                            } else {
                                false
                            }
                        }
                        if (completedByThisJob && followUp) {
                            requestRevalidation(AuthRevalidationTrigger.NetworkRegained)
                        }
                    }
                }
            }.also {
                validationJob = it
                validationJobReservation = reservation
                validationAttemptStarted = false
            }
        }
        if (!bootstrap) validationJobReservationProbe.afterReservation()
        job.start()
        return true
    }

    private fun recordValidationOutcome() {
        synchronized(validationJobLock) {
            val unavailable = mutableState.value as? ProductionAuthState.ValidationUnavailable
            val reservation = controller.revalidationReservationOrNull()
            if (
                unavailable != null &&
                unavailable.error.isRetryableSessionValidationFailure() &&
                reservation != null
            ) {
                bindRetryReservationLocked(reservation)
                consecutiveTransientFailures += 1
                nextRevalidationAtMillis = monotonicTimeMillis() + revalidationPolicy.delayAfterFailure(
                    consecutiveFailures = consecutiveTransientFailures,
                    failure = unavailable.error,
                )
            } else {
                resetRetryStateLocked(authority = null)
            }
        }
    }

    private fun bindRetryReservationLocked(reservation: AuthRevalidationReservation) {
        check(Thread.holdsLock(validationJobLock))
        if (retryAuthority != reservation.credentialAuthority) {
            resetRetryStateLocked(reservation.credentialAuthority)
        }
    }

    private fun resetRetryStateLocked(authority: AuthCredentialAuthority?) {
        check(Thread.holdsLock(validationJobLock))
        retryAuthority = authority
        consecutiveTransientFailures = 0
        nextRevalidationAtMillis = 0L
    }

    fun mediaAuthAvailability(): ProductionMediaAuthAvailability = when (val current = mutableState.value) {
        is ProductionAuthState.LoggedIn -> ProductionMediaAuthAvailability.Available(current.context)
        ProductionAuthState.LoggedOut -> ProductionMediaAuthAvailability.LoggedOut
        is ProductionAuthState.Restoring,
        is ProductionAuthState.Validating,
        -> ProductionMediaAuthAvailability.Restoring
        is ProductionAuthState.ReAuthRequired -> ProductionMediaAuthAvailability.ReAuthRequired(current.error)
        is ProductionAuthState.RiskVerificationRequired -> ProductionMediaAuthAvailability.ReAuthRequired(current.error)
        is ProductionAuthState.DeviceValidationRequired -> ProductionMediaAuthAvailability.ReAuthRequired(current.error)
        is ProductionAuthState.ValidationUnavailable -> ProductionMediaAuthAvailability.TransientFailure(current.error)
        is ProductionAuthState.Error -> when (current.error) {
            AuthFailure.Network,
            AuthFailure.Timeout,
            AuthFailure.RateLimited,
            is AuthFailure.ProviderFailure,
            -> ProductionMediaAuthAvailability.TransientFailure(current.error)
            else -> ProductionMediaAuthAvailability.ReAuthRequired(current.error)
        }
    }

    fun isCurrent(context: AuthenticatedRequestContext): Boolean {
        val current = authenticatedRequestContext ?: return false
        return context.sessionNamespace == sessionNamespace &&
            current.sessionNamespace == sessionNamespace &&
            current.accountIdentity == context.accountIdentity &&
            current.sessionGeneration == context.sessionGeneration &&
            generationAuthority.isCurrent(context.sessionGeneration)
    }

    /**
     * Rebinds a newly registered Lite device without rotating session generation.
     * The controller performs the exact-current check and replacement under its transition lock.
     */
    internal fun rebindRegisteredDeviceIfCurrent(
        context: AuthenticatedRequestContext,
    ): AuthenticatedRequestContext? {
        val rebound = controller.rebindRegisteredDeviceIfCurrent(context) ?: return null
        publishControllerState()
        return rebound
    }

    internal fun currentSessionGeneration(): SessionGeneration = generationAuthority.current()

    internal fun isCurrentSessionGeneration(generation: SessionGeneration): Boolean =
        generationAuthority.isCurrent(generation)

    internal inline fun <T> runSessionSideEffectIfCurrent(
        context: AuthenticatedRequestContext,
        action: () -> T,
    ): AuthenticatedSessionSideEffectResult<T> =
        controller.runSessionSideEffectIfCurrent(context, action)

    internal fun dispatchAdmissionIfCurrent(context: AuthenticatedRequestContext): AuthenticatedDispatchAdmission? =
        if (isCurrent(context)) controller.dispatchAdmissionIfCurrent(context) else null

    internal fun sessionDiagnosticMetadata(
        context: AuthenticatedRequestContext,
    ): AuthSessionDiagnosticMetadata? = controller.diagnosticMetadataIfCurrent(context)

    fun logout() {
        cancelValidationJob(resetRetryState = true)
        controller.logout()
        publishControllerState()
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation) {
        cancelValidationJob(resetRetryState = true)
        controller.invalidateProviderSession(reason)
        publishControllerState()
    }

    fun invalidateProviderSessionIfCurrent(
        expected: AuthenticatedRequestContext,
        reason: ProviderSessionInvalidation,
    ): ProviderSessionInvalidationResult {
        val result = controller.invalidateProviderSessionIfCurrent(expected, reason)
        if (result == ProviderSessionInvalidationResult.Invalidated) {
            cancelValidationJob(resetRetryState = true)
            publishControllerState()
        }
        return result
    }

    fun reportAccountReadAuthorizationFailureIfCurrent(
        expected: AuthenticatedRequestContext,
        error: AuthFailure,
    ): Boolean {
        val invalidated = controller.reportAccountReadAuthorizationFailureIfCurrent(expected, error)
        if (invalidated) {
            cancelValidationJob(resetRetryState = true)
            publishControllerState()
        }
        return invalidated
    }

    private fun publishAndReconcileInteractiveAuth() {
        publishControllerState()
        val currentAuthority = controller.revalidationReservationOrNull()?.credentialAuthority
        val scheduledReservation = synchronized(validationJobLock) { validationJobReservation }
        val scheduledAuthorityIsCurrent = scheduledReservation
            ?.let(controller::isRevalidationAuthorityCurrent)
            ?: true
        val jobToCancel = synchronized(validationJobLock) {
            val scheduledForDifferentAuthority = validationJobReservation === scheduledReservation &&
                scheduledReservation != null &&
                !scheduledAuthorityIsCurrent
            if (scheduledForDifferentAuthority && retryAuthority != currentAuthority) {
                resetRetryStateLocked(currentAuthority)
            }
            if (scheduledForDifferentAuthority) {
                validationJob.also {
                    validationJob = null
                    validationJobReservation = null
                    validationAttemptStarted = false
                    pendingRevalidation = false
                }
            } else {
                null
            }
        }
        jobToCancel?.cancel()
    }

    private fun cancelValidationJob(resetRetryState: Boolean) {
        val job = synchronized(validationJobLock) {
            validationJob.also {
                validationJob = null
                validationJobReservation = null
                validationAttemptStarted = false
                pendingRevalidation = false
                if (resetRetryState) resetRetryStateLocked(authority = null)
            }
        }
        job?.cancel()
    }

    private fun dispatchState(state: ProductionAuthState): ProductionAuthState = when (state) {
        is ProductionAuthState.LoggedIn -> state.copy(
            context = state.context.copy(
                executor = KugouAuthenticatedContextExecutor({ dispatchResolver }, state.context),
            ),
        )
        else -> state
    }

    private fun publishControllerState(): AuthenticatedRequestContext? {
        val snapshot = controller.currentSnapshot()
        publicationProbe.beforePublish(snapshot.state)
        return synchronized(publicationLock) {
            val published = lastPublishedSnapshot
            when {
                snapshot.revision.value < published.revision.value -> authenticatedRequestContext
                snapshot.revision == published.revision -> {
                    check(snapshot.state == published.state) {
                        "Canonical Auth revision was reused for a different state."
                    }
                    authenticatedRequestContext
                }
                else -> {
                    lastPublishedSnapshot = snapshot
                    val dispatched = dispatchState(snapshot.state)
                    mutableState.value = dispatched
                    (dispatched as? ProductionAuthState.LoggedIn)?.context
                }
            }
        }
    }

    companion object {
        fun production(application: Application): ProductionAuthRuntime =
            ProductionAuthRuntimes.production(application).standard
    }
}

/** One process owner for two independent namespace runtimes and one canonical encrypted store. */
class ProductionAuthRuntimes private constructor(
    val standard: ProductionAuthRuntime,
    val lite: ProductionAuthRuntime,
    internal val registry: KugouRuntimeSessionRegistry,
) {
    fun runtime(namespace: KugouSessionNamespace): ProductionAuthRuntime = when (namespace) {
        KugouSessionNamespace.STANDARD -> standard
        KugouSessionNamespace.LITE -> lite
        else -> error("Unsupported KuGou auth namespace.")
    }

    companion object {
        private val productionLock = Any()

        @Volatile
        private var productionInstance: ProductionAuthRuntimes? = null

        fun production(application: Application): ProductionAuthRuntimes =
            productionInstance ?: synchronized(productionLock) {
                productionInstance ?: createProduction(application).also { productionInstance = it }
            }

        private fun createProduction(application: Application): ProductionAuthRuntimes {
            val credentialStore: NamespacedAccountCredentialStore = KeystoreAccountCredentialStore(application)
            val standardIdentityOwner = InstallDeviceIdentityOwner(
                store = NoBackupInstallDeviceIdentityStore(application),
                factory = InstallDeviceIdentityFactory(),
            )
            val liteRegistrationStore = SamoyedLiteRegistrationStore(application)
            val liteLegacyIdentityStore = NoBackupInstallDeviceIdentityStore(
                context = application,
                storageFileName = "samoyed_lite_install_device_identity_v1.json",
            )
            val liteIdentityOwner = InstallDeviceIdentityOwner(
                store = LiteRegistrationBackedIdentityStore(liteLegacyIdentityStore) {
                    val registered = liteRegistrationStore.identity()
                    val mid = registered.mid
                    val dfid = registered.dfid
                    if (
                        mid != null && mid.isNotEmpty() && mid.all(Char::isDigit) &&
                        dfid != null && LiteDfidRules.isValid(dfid)
                    ) {
                        LiteRegisteredDeviceAuthority(mid = mid, dfid = dfid)
                    } else {
                        null
                    }
                },
                // Before a validated registration exists, never mint a second provider MID from a
                // random seed. The official privacy-denied registration projection is U(MD5("")).
                factory = InstallDeviceIdentityFactory(
                    deviceCode = { "lite" },
                    midFromProviderSeed = { Lite529MidDeriver.privacyDenied() },
                ),
            )
            val standardCrypto = JcaKugouAuthCrypto()
            val standardGateway = KugouAuthProviderGateway(
                requestFactory = KugouAuthRequestFactory(standardCrypto),
                crypto = standardCrypto,
                authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
            )
            val liteGateway = KugouLiteAuthProviderGateway(
                requestFactory = KugouLiteAuthRequestFactory(
                    machineModel = { Build.MODEL },
                    originAndroidId = {
                        Settings.Secure.getString(application.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
                    },
                    loginUserAgent = { liteLoginUserAgent(application) },
                ),
            )
            val standardController = ProductionAuthController(
                installIdentityOwner = standardIdentityOwner,
                credentialStore = credentialStore,
                gateway = standardGateway,
                secureSessionValidator = KugouStandardSecureSessionValidator(standardGateway),
                generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD),
                deviceRegistrationPolicy = AuthDeviceRegistrationPolicy.StandardSession,
            )
            val liteController = ProductionAuthController(
                installIdentityOwner = liteIdentityOwner,
                credentialStore = credentialStore,
                gateway = liteGateway,
                secureSessionValidator = liteGateway,
                generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE),
                deviceRegistrationPolicy = AuthDeviceRegistrationPolicy { use, credential ->
                    credential?.protocolProfile == LITE_CREDENTIAL_PROFILE &&
                        credential.accountIdentity.provider == AccountProvider.KUGOU &&
                        use in setOf(
                            AuthDeviceRegistrationUse.SmsLogin,
                            AuthDeviceRegistrationUse.QrAuthorization,
                            AuthDeviceRegistrationUse.RestoreValidation,
                        )
                },
            )
            lateinit var registry: KugouRuntimeSessionRegistry
            val standardRuntime = ProductionAuthRuntime(
                controller = standardController,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                dispatchRegistryFactory = { registry },
                restoreOnConstruction = false,
            )
            val liteRuntime = ProductionAuthRuntime(
                controller = liteController,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                dispatchRegistryFactory = { registry },
                restoreOnConstruction = false,
            )
            registry = KugouRuntimeSessionRegistry(
                standardScope = KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                liteScope = KugouRuntimeSessionScope.fromRuntime(liteRuntime),
            )
            // No restore can publish a LoggedIn context until the cross-runtime registry exists.
            standardRuntime.startRestore()
            liteRuntime.startRestore()
            return ProductionAuthRuntimes(standardRuntime, liteRuntime, registry)
        }
    }
}

private fun liteLoginUserAgent(application: Application): String {
    val osComponent = Build.VERSION.RELEASE.replace(".", "").ifBlank { "unknown" }
    val networkClass = runCatching {
        val manager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "unknown"
        }
    }.getOrDefault("unknown")
    return "Android$osComponent-1070-11590-201-0-LOGIN-$networkClass"
}
