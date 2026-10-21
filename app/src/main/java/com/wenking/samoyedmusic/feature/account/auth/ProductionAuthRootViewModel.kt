package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Activity/Compose projection of the process-scoped production authentication authority.
 */
class ProductionAuthRootViewModel(application: Application) : AndroidViewModel(application) {
    private val runtimes = ProductionAuthRuntimes.production(application)
    // Keep the established Standard process-runtime entry point as the compatibility projection.
    private val standardRuntime = ProductionAuthRuntime.production(application)
    private val liteRuntime = runtimes.lite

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

    fun loginStateOwner(backend: KugouBackend): ProductionLoginStateOwner = when (backend) {
        KugouBackend.STANDARD -> standardLoginStateOwner
        KugouBackend.LITE -> liteLoginStateOwner
    }

    init {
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

    private fun newLoginStateOwner(backend: KugouBackend): ProductionLoginStateOwner =
        ProductionLoginStateOwner(
            when (backend) {
                KugouBackend.STANDARD -> standardLoginOperations
                KugouBackend.LITE -> liteLoginOperations
            },
        )
}
