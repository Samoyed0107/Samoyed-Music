package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthProviderGateway
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.SecureSessionValidator
import com.wenking.samoyedmusic.feature.profile.provider.ProfileFailure
import com.wenking.samoyedmusic.feature.profile.provider.ProfileResult
import java.io.IOException
import java.net.SocketTimeoutException

internal class KugouStandardSecureSessionValidator(
    private val gateway: AuthProviderGateway,
) : SecureSessionValidator {
    override val isConfiguredByEvidence: Boolean = true

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        val response = try {
            gateway.authenticatedExecutor(credential, device)
                .execute(KugouProfileProtocol.logicalReadRequest())
        } catch (_: SocketTimeoutException) {
            return AuthGatewayResult.Failure(AuthFailure.Timeout)
        } catch (_: IOException) {
            return AuthGatewayResult.Failure(AuthFailure.Network)
        }

        return when (val profile = KugouProfileProtocol.parse(response, credential.accountIdentity)) {
            is ProfileResult.Success -> {
                if (profile.snapshot.providerReturnedUserId == null) {
                    AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                } else {
                    AuthGatewayResult.Success(credential)
                }
            }

            is ProfileResult.Failure -> AuthGatewayResult.Failure(profile.error.toAuthFailure())
        }
    }
}

private fun ProfileFailure.toAuthFailure(): AuthFailure = when (this) {
    ProfileFailure.Network -> AuthFailure.Network
    ProfileFailure.Timeout -> AuthFailure.Timeout
    ProfileFailure.RateLimited -> AuthFailure.RateLimited
    ProfileFailure.InvalidResponse -> AuthFailure.InvalidResponse
    ProfileFailure.AccountIdentityMismatch -> AuthFailure.AccountIdentityMismatch
    ProfileFailure.SessionExpired -> AuthFailure.SessionExpired
    is ProfileFailure.RiskVerificationRequired -> AuthFailure.RiskVerificationRequired(eventId)
    is ProfileFailure.ProviderFailure -> when (code) {
        20028, 34139 -> AuthFailure.RiskVerificationRequired()
        else -> AuthFailure.ProviderFailure(code, message)
    }
}
