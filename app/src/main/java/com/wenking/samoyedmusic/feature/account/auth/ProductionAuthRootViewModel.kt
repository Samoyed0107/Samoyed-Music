package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Activity/Compose projection of the process-scoped production authentication authority.
 */
class ProductionAuthRootViewModel(application: Application) : AndroidViewModel(application) {
    private val runtime = ProductionAuthRuntime.production(application)

    var authState: ProductionAuthState by mutableStateOf(runtime.state.value)
        private set

    private val publishingLoginOperations: ProductionLoginOperations = runtime.loginOperations

    var loginStateOwner: ProductionLoginStateOwner by mutableStateOf(newLoginStateOwner())
        private set

    val authenticatedRequestContext: AuthenticatedRequestContext?
        get() = runtime.authenticatedRequestContext

    init {
        viewModelScope.launch {
            runtime.state.collect { authState = it }
        }
    }

    fun logout() {
        runtime.logout()
        authState = runtime.state.value
        loginStateOwner = newLoginStateOwner()
    }

    private fun newLoginStateOwner(): ProductionLoginStateOwner =
        ProductionLoginStateOwner(publishingLoginOperations)
}
