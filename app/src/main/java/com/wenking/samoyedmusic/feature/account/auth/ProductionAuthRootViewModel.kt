package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.lite.LiteDeviceRegistrationReceipt
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Activity/Compose projection of the process-scoped production authentication authority.
 */
class ProductionAuthRootViewModel private constructor(
    application: Application,
    private val dependencies: Dependencies,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, Dependencies.production(application))

    internal constructor(
        application: Application,
        standardRuntime: ProductionAuthRuntime,
        liteRuntime: ProductionAuthRuntime,
        networkMonitor: ValidatedNetworkMonitor,
    ) : this(application, Dependencies(standardRuntime, liteRuntime, networkMonitor))

    // Keep the established Standard process-runtime entry point as the compatibility projection.
    private val standardRuntime = dependencies.standardRuntime
    private val liteRuntime = dependencies.liteRuntime
    private val recoveryTriggerOwner = AuthRecoveryTriggerOwner(
        networkMonitor = dependencies.networkMonitor,
        standardRuntime = standardRuntime,
        liteRuntime = liteRuntime,
    )

    var standardAuthState: ProductionAuthState by mutableStateOf(standardRuntime.state.value)
        private set

    var liteAuthState: ProductionAuthState by mutableStateOf(liteRuntime.state.value)
        private set

    /** Standard compatibility projection. New code must select an explicit backend. */
    val authState: ProductionAuthState
        get() = standardAuthState

    private val standardLoginOperations: ProductionLoginOperations = standardRuntime.loginOperations
    private val liteLoginOperations: ProductionLoginOperations = liteRuntime.loginOperations

    var standardLoginStateOwner: ProductionLoginStateOwner by mutableStateOf(newLoginStateOwner(KugouBackend.STANDARD))
        private set

    var liteLoginStateOwner: ProductionLoginStateOwner by mutableStateOf(newLoginStateOwner(KugouBackend.LITE))
        private set

    val loginStateOwner: ProductionLoginStateOwner
        get() = standardLoginStateOwner

    val authenticatedRequestContext: AuthenticatedRequestContext?
        get() = standardRuntime.authenticatedRequestContext

    fun authState(backend: KugouBackend): ProductionAuthState = when (backend) {
        KugouBackend.STANDARD -> standardAuthState
        KugouBackend.LITE -> liteAuthState
    }

    fun authenticatedRequestContext(backend: KugouBackend): AuthenticatedRequestContext? = when (backend) {
        KugouBackend.STANDARD -> standardRuntime.authenticatedRequestContext
        KugouBackend.LITE -> liteRuntime.authenticatedRequestContext
    }

    internal fun authTransitionRevision(backend: KugouBackend): Long = when (backend) {
        KugouBackend.STANDARD -> standardRuntime.currentAuthTransitionRevision()
        KugouBackend.LITE -> liteRuntime.currentAuthTransitionRevision()
    }

    internal suspend fun recoverLiteAfterDeviceRegistration(
        expected: AuthenticatedRequestContext,
        expectedRevision: Long,
        registration: LiteDeviceRegistrationReceipt,
    ): LiteRegistrationAuthRecoveryReceipt? =
        liteRuntime.recoverAfterLiteDeviceRegistration(
            expected = expected,
            expectedRevision = expectedRevision,
            registration = registration,
        )

    internal fun isLiteRegistrationRecoveryInFlight(
        accountIdentity: AccountIdentity,
        sourceGeneration: SessionGeneration,
    ): Boolean =
        liteRuntime.isLiteRegistrationRecoveryInFlight(accountIdentity, sourceGeneration)

    internal fun isLiteRegistrationRecoveryContinuation(
        accountIdentity: AccountIdentity,
        sourceGeneration: SessionGeneration,
        current: AuthenticatedRequestContext?,
    ): Boolean =
        liteRuntime.isLiteRegistrationRecoveryContinuation(
            accountIdentity = accountIdentity,
            sourceGeneration = sourceGeneration,
            current = current,
        )

    fun loginStateOwner(backend: KugouBackend): ProductionLoginStateOwner = when (backend) {
        KugouBackend.STANDARD -> standardLoginStateOwner
        KugouBackend.LITE -> liteLoginStateOwner
    }

    init {
        recoveryTriggerOwner.start()
        viewModelScope.launch {
            standardRuntime.state.collect { standardAuthState = it }
        }
        viewModelScope.launch {
            liteRuntime.state.collect { liteAuthState = it }
        }
    }

    fun logout() {
        logout(KugouBackend.STANDARD)
    }

    fun logout(backend: KugouBackend) {
        when (backend) {
            KugouBackend.STANDARD -> {
                standardRuntime.logout()
                standardAuthState = standardRuntime.state.value
                standardLoginStateOwner = newLoginStateOwner(backend)
            }
            KugouBackend.LITE -> {
                liteRuntime.logout()
                liteAuthState = liteRuntime.state.value
                liteLoginStateOwner = newLoginStateOwner(backend)
            }
        }
    }

    fun reportAccountReadAuthorizationFailureIfCurrent(
        expected: AuthenticatedRequestContext,
        error: AuthFailure,
    ): Boolean = when (expected.sessionNamespace) {
        KugouSessionNamespace.STANDARD -> standardRuntime.reportAccountReadAuthorizationFailureIfCurrent(expected, error)
        KugouSessionNamespace.LITE -> liteRuntime.reportAccountReadAuthorizationFailureIfCurrent(expected, error)
        else -> false
    }

    fun onAppForeground() {
        recoveryTriggerOwner.onAppForeground()
    }

    fun retryValidation(backend: KugouBackend) {
        recoveryTriggerOwner.retry(backend)
    }

    override fun onCleared() {
        recoveryTriggerOwner.stop()
        super.onCleared()
    }

    private fun newLoginStateOwner(backend: KugouBackend): ProductionLoginStateOwner =
        ProductionLoginStateOwner(
            operations = when (backend) {
                KugouBackend.STANDARD -> standardLoginOperations
                KugouBackend.LITE -> liteLoginOperations
            },
            phoneLoginEnabled = backend == KugouBackend.LITE,
        )

    private data class Dependencies(
        val standardRuntime: ProductionAuthRuntime,
        val liteRuntime: ProductionAuthRuntime,
        val networkMonitor: ValidatedNetworkMonitor,
    ) {
        companion object {
            fun production(application: Application): Dependencies {
                val runtimes = ProductionAuthRuntimes.production(application)
                return Dependencies(
                    standardRuntime = ProductionAuthRuntime.production(application),
                    liteRuntime = runtimes.lite,
                    networkMonitor = AndroidValidatedNetworkMonitor(application),
                )
            }
        }
    }
}
