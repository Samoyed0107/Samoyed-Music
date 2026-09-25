package com.wenking.samoyedmusic.feature.account.auth

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import com.wenking.samoyedmusic.feature.account.login.ProductionAuthLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import kotlinx.coroutines.launch

/**
 * Activity-root lifetime owner for the single production authentication authority.
 * Durable credentials and installation identity outlive this ViewModel; authenticated truth does not.
 */
class ProductionAuthRootViewModel(application: Application) : AndroidViewModel(application) {
    private val installIdentityOwner = InstallDeviceIdentityOwner(
        store = NoBackupInstallDeviceIdentityStore(application),
        factory = InstallDeviceIdentityFactory(),
    )
    private val credentialStore: AccountCredentialStore = KeystoreAccountCredentialStore(application)
    private val crypto = JcaKugouAuthCrypto()
    private val gateway = KugouAuthProviderGateway(
        requestFactory = KugouAuthRequestFactory(crypto),
        crypto = crypto,
        authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
    )
    private val controller = ProductionAuthController(
        installIdentityOwner = installIdentityOwner,
        credentialStore = credentialStore,
        gateway = gateway,
    )
    private val controllerLoginOperations = ProductionAuthLoginOperations(controller)

    var authState: ProductionAuthState by mutableStateOf(
        credentialStore.load()?.accountIdentity?.let { identity -> ProductionAuthState.Restoring(identity) }
            ?: ProductionAuthState.LoggedOut,
    )
        private set

    private val publishingLoginOperations = object : ProductionLoginOperations {
        override suspend fun createQrChallenge(): AuthGatewayResult<QrLoginChallenge> =
            controllerLoginOperations.createQrChallenge().also { publishControllerState() }

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
        ): AuthGatewayResult<QrPollResult> =
            controllerLoginOperations.pollQrChallenge(challenge).also { publishControllerState() }

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
        ): AuthGatewayResult<SmsSendReceipt> =
            controllerLoginOperations.sendSmsCode(phone).also { publishControllerState() }

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            controllerLoginOperations.loginBySms(phone, verificationCode).also { publishControllerState() }
    }

    var loginStateOwner: ProductionLoginStateOwner by mutableStateOf(newLoginStateOwner())
        private set

    val authenticatedRequestContext: AuthenticatedRequestContext?
        get() = (authState as? ProductionAuthState.LoggedIn)?.context

    init {
        viewModelScope.launch {
            controller.restore()
            publishControllerState()
        }
    }

    fun logout() {
        controller.logout()
        publishControllerState()
        loginStateOwner = newLoginStateOwner()
    }

    private fun newLoginStateOwner(): ProductionLoginStateOwner =
        ProductionLoginStateOwner(publishingLoginOperations)

    private fun publishControllerState() {
        authState = controller.state
    }
}
