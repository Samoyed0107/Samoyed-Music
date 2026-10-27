package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import android.os.Build
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import com.wenking.samoyedmusic.core.lite.LiteDfidRules
import com.wenking.samoyedmusic.core.lite.MidProvenance
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouStandardSecureSessionValidator
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    val loginOperations: ProductionLoginOperations = object : ProductionLoginOperations {
        override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> =
            controller.createQrChallenge().also { publishControllerState() }

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
        ): AuthGatewayResult<QrPollResult> =
            controller.pollQrChallenge(challenge).also { publishControllerState() }

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
        ): AuthGatewayResult<SmsSendReceipt> =
            controller.sendSmsCode(phone).also { publishControllerState() }

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            controller.loginBySms(phone, verificationCode).also { publishControllerState() }
    }

    private val restoreStarted = AtomicBoolean(false)
    private val validationJobLock = Any()
    private var validationJob: Job? = null
    private var consecutiveTransientFailures = 0
    private var nextRevalidationAtMillis = 0L

    init {
        if (restoreOnConstruction) startRestore()
    }

    internal fun startRestore() {
        if (!restoreStarted.compareAndSet(false, true)) return
        launchValidation(delayMillis = 0L, bootstrap = true)
    }

    fun requestRevalidation(@Suppress("UNUSED_PARAMETER") trigger: AuthRevalidationTrigger): Boolean {
        val current = mutableState.value as? ProductionAuthState.ValidationUnavailable ?: return false
        if (!current.error.isRetryableSessionValidationFailure()) return false
        val waitMillis = synchronized(validationJobLock) {
            if (validationJob?.isActive == true) return false
            (nextRevalidationAtMillis - monotonicTimeMillis()).coerceAtLeast(0L)
        }
        return launchValidation(waitMillis, bootstrap = false)
    }

    private fun launchValidation(delayMillis: Long, bootstrap: Boolean): Boolean {
        val job = synchronized(validationJobLock) {
            if (validationJob?.isActive == true) return false
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    if (delayMillis > 0L) delay(delayMillis)
                    if (bootstrap) {
                        controller.restore()
                    } else {
                        controller.revalidate(::publishControllerState)
                    }
                    publishControllerState()
                    recordValidationOutcome()
                } finally {
                    synchronized(validationJobLock) {
                        if (validationJob === coroutineContext[Job]) validationJob = null
                    }
                }
            }.also { validationJob = it }
        }
        job.start()
        return true
    }

    private fun recordValidationOutcome() {
        synchronized(validationJobLock) {
            val unavailable = mutableState.value as? ProductionAuthState.ValidationUnavailable
            if (unavailable != null && unavailable.error.isRetryableSessionValidationFailure()) {
                consecutiveTransientFailures += 1
                nextRevalidationAtMillis = monotonicTimeMillis() + revalidationPolicy.delayAfterFailure(
                    consecutiveFailures = consecutiveTransientFailures,
                    failure = unavailable.error,
                )
            } else {
                consecutiveTransientFailures = 0
                nextRevalidationAtMillis = 0L
            }
        }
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

    internal fun currentSessionGeneration(): SessionGeneration = generationAuthority.current()

    internal fun isCurrentSessionGeneration(generation: SessionGeneration): Boolean =
        generationAuthority.isCurrent(generation)

    internal fun dispatchAdmissionIfCurrent(context: AuthenticatedRequestContext): AuthenticatedDispatchAdmission? =
        if (isCurrent(context)) controller.dispatchAdmissionIfCurrent(context) else null

    internal fun sessionDiagnosticMetadata(
        context: AuthenticatedRequestContext,
    ): AuthSessionDiagnosticMetadata? = controller.diagnosticMetadataIfCurrent(context)

    fun logout() {
        cancelValidationJob()
        controller.logout()
        publishControllerState()
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation) {
        cancelValidationJob()
        controller.invalidateProviderSession(reason)
        publishControllerState()
    }

    fun invalidateProviderSessionIfCurrent(
        expected: AuthenticatedRequestContext,
        reason: ProviderSessionInvalidation,
    ): ProviderSessionInvalidationResult {
        val result = controller.invalidateProviderSessionIfCurrent(expected, reason)
        if (result == ProviderSessionInvalidationResult.Invalidated) publishControllerState()
        return result
    }

    private fun cancelValidationJob() {
        synchronized(validationJobLock) {
            validationJob?.cancel()
            validationJob = null
        }
    }

    private fun dispatchState(state: ProductionAuthState): ProductionAuthState = when (state) {
        is ProductionAuthState.LoggedIn -> state.copy(
            context = state.context.copy(
                executor = KugouAuthenticatedContextExecutor({ dispatchResolver }, state.context),
            ),
        )
        else -> state
    }

    private fun publishControllerState() {
        val snapshot = controller.currentSnapshot()
        publicationProbe.beforePublish(snapshot.state)
        synchronized(publicationLock) {
            val published = lastPublishedSnapshot
            when {
                snapshot.revision.value < published.revision.value -> return
                snapshot.revision == published.revision -> {
                    check(snapshot.state == published.state) {
                        "Canonical Auth revision was reused for a different state."
                    }
                    return
                }
                else -> {
                    lastPublishedSnapshot = snapshot
                    mutableState.value = dispatchState(snapshot.state)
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
                        registered.midProvenance == MidProvenance.SOURCE_VERIFIED_SAMOYED &&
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
                ),
            )
            val standardController = ProductionAuthController(
                installIdentityOwner = standardIdentityOwner,
                credentialStore = credentialStore,
                gateway = standardGateway,
                secureSessionValidator = KugouStandardSecureSessionValidator(standardGateway),
                generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD),
            )
            val liteController = ProductionAuthController(
                installIdentityOwner = liteIdentityOwner,
                credentialStore = credentialStore,
                gateway = liteGateway,
                secureSessionValidator = liteGateway,
                generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE),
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
