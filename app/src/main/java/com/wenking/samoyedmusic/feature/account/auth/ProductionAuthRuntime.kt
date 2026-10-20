package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouStandardSecureSessionValidator
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
) {
    val sessionNamespace: KugouSessionNamespace
        get() = controller.sessionNamespace

    internal val generationAuthority: SessionGenerationAuthority
        get() = controller.generationAuthority

    private val initialSnapshot = controller.initialRuntimeSnapshot()
    private val publicationLock = Any()
    private var lastPublishedSnapshot = initialSnapshot
    // Owned once at the same process lifetime as this runtime. Production Lite remains logged out.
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

    init {
        scope.launch {
            controller.restore()
            publishControllerState()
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
            current.sessionGeneration == context.sessionGeneration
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
        controller.logout()
        publishControllerState()
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation) {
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
        private val productionLock = Any()

        @Volatile
        private var productionInstance: ProductionAuthRuntime? = null

        fun production(application: Application): ProductionAuthRuntime =
            productionInstance ?: synchronized(productionLock) {
                productionInstance ?: createProduction(application).also { productionInstance = it }
            }

        private fun createProduction(application: Application): ProductionAuthRuntime {
            val installIdentityOwner = InstallDeviceIdentityOwner(
                store = NoBackupInstallDeviceIdentityStore(application),
                factory = InstallDeviceIdentityFactory(),
            )
            val credentialStore: AccountCredentialStore = KeystoreAccountCredentialStore(application)
            val crypto = JcaKugouAuthCrypto()
            val gateway = KugouAuthProviderGateway(
                requestFactory = KugouAuthRequestFactory(crypto),
                crypto = crypto,
                authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
            )
            val controller = ProductionAuthController(
                installIdentityOwner = installIdentityOwner,
                credentialStore = credentialStore,
                gateway = gateway,
                secureSessionValidator = KugouStandardSecureSessionValidator(gateway),
                generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD),
            )
            return ProductionAuthRuntime(
                controller = controller,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            )
        }
    }
}
