package com.wenking.samoyedmusic.feature.library

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest

enum class MyCapability {
    RecentPlayback,
    LocalMedia,
    Favorites,
    PrivateMusicCloud,
    ListeningRank,
    Profile,
    SyncedPlaylists,
    ImportPlaylist,
}

internal val MyCapability.requiresAccount: Boolean
    get() = when (this) {
        MyCapability.Favorites,
        MyCapability.PrivateMusicCloud,
        MyCapability.ListeningRank,
        MyCapability.Profile,
        MyCapability.SyncedPlaylists,
        -> true

        MyCapability.RecentPlayback,
        MyCapability.LocalMedia,
        MyCapability.ImportPlaylist,
        -> false
    }

internal fun MyMusicEntry.capability(): MyCapability = when (source) {
    MyMusicSource.AccountCollection -> MyCapability.Favorites
    MyMusicSource.DevicePlaybackHistory -> MyCapability.RecentPlayback
    MyMusicSource.DeviceLocalMedia -> MyCapability.LocalMedia
    MyMusicSource.AccountPrivateCloud -> MyCapability.PrivateMusicCloud
}

internal fun MyMusicEntry.loggedOutDetailLabel(): String = when (source) {
    MyMusicSource.AccountCollection -> "登录后同步"
    MyMusicSource.DevicePlaybackHistory,
    MyMusicSource.DeviceLocalMedia,
    -> countLabel
    MyMusicSource.AccountPrivateCloud -> "登录后查看"
}

sealed interface MyCapabilityAccess {
    data object Available : MyCapabilityAccess

    data class LoginRequired(
        val request: LoginRequest,
    ) : MyCapabilityAccess

    data object ValidationPending : MyCapabilityAccess

    data class ReAuthRequired(
        val request: LoginRequest,
    ) : MyCapabilityAccess

    data object TemporarilyUnavailable : MyCapabilityAccess

    data object NotSupported : MyCapabilityAccess

    /** Generic non-account feature absence retained for the deferred import entry. */
    data object Unavailable : MyCapabilityAccess
}

/**
 * Legacy presentation resolver kept for isolated UI compatibility tests. Production My routing uses
 * the backend-aware overload below so authentication never implies provider capability admission.
 */
fun resolveMyCapability(
    sessionState: AccountSessionState,
    capability: MyCapability,
): MyCapabilityAccess = when (capability) {
    MyCapability.RecentPlayback,
    MyCapability.LocalMedia,
    -> MyCapabilityAccess.Available

    MyCapability.ImportPlaylist -> MyCapabilityAccess.Unavailable

    MyCapability.Favorites,
    MyCapability.PrivateMusicCloud,
    MyCapability.ListeningRank,
    MyCapability.Profile,
    MyCapability.SyncedPlaylists,
    -> when (sessionState) {
        AccountSessionState.LoggedIn -> MyCapabilityAccess.Available
        AccountSessionState.Recovering -> MyCapabilityAccess.Unavailable
        AccountSessionState.LoggedOut -> MyCapabilityAccess.LoginRequired(
            request = LoginRequest(
                origin = LoginOrigin.My,
                intendedCapability = capability.accountCapability(),
            ),
        )
    }
}

fun resolveMyCapability(
    selectedBackend: KugouBackend,
    authState: ProductionAuthState,
    capability: MyCapability,
): MyCapabilityAccess = when (capability) {
    MyCapability.RecentPlayback,
    MyCapability.LocalMedia,
    -> MyCapabilityAccess.Available

    MyCapability.ImportPlaylist -> MyCapabilityAccess.Unavailable

    MyCapability.Favorites,
    MyCapability.PrivateMusicCloud,
    MyCapability.ListeningRank,
    MyCapability.Profile,
    MyCapability.SyncedPlaylists,
    -> {
        val request = LoginRequest(LoginOrigin.My, capability.accountCapability())
        when (authState) {
            is ProductionAuthState.LoggedIn -> {
                if (selectedBackend == KugouBackend.STANDARD) {
                    MyCapabilityAccess.Available
                } else {
                    MyCapabilityAccess.NotSupported
                }
            }
            ProductionAuthState.LoggedOut -> MyCapabilityAccess.LoginRequired(request)
            is ProductionAuthState.Restoring,
            is ProductionAuthState.Validating,
            -> MyCapabilityAccess.ValidationPending
            is ProductionAuthState.ValidationUnavailable -> MyCapabilityAccess.TemporarilyUnavailable
            is ProductionAuthState.ReAuthRequired,
            is ProductionAuthState.RiskVerificationRequired,
            is ProductionAuthState.DeviceValidationRequired,
            -> MyCapabilityAccess.ReAuthRequired(request)
            is ProductionAuthState.Error -> when (authState.error) {
                AuthFailure.Network,
                AuthFailure.Timeout,
                AuthFailure.RateLimited,
                AuthFailure.InvalidResponse,
                AuthFailure.SecureValidationUnavailable,
                AuthFailure.AccessDenied,
                is AuthFailure.ProviderFailure,
                -> MyCapabilityAccess.TemporarilyUnavailable
                AuthFailure.InvalidCredentials,
                AuthFailure.ChallengeExpired,
                AuthFailure.SessionExpired,
                AuthFailure.ReAuthRequired,
                AuthFailure.ProviderSessionRevoked,
                AuthFailure.RemoteDeviceKick,
                AuthFailure.AccountIdentityMismatch,
                is AuthFailure.RiskVerificationRequired,
                is AuthFailure.DeviceValidationRequired,
                -> MyCapabilityAccess.ReAuthRequired(request)
            }
        }
    }
}

internal fun MyCapabilityAccess.presentationLabel(): String? = when (this) {
    MyCapabilityAccess.Available -> null
    is MyCapabilityAccess.LoginRequired -> "登录后可用"
    MyCapabilityAccess.ValidationPending -> "账号验证中"
    is MyCapabilityAccess.ReAuthRequired -> "需要重新验证"
    MyCapabilityAccess.TemporarilyUnavailable -> "暂时不可用"
    MyCapabilityAccess.NotSupported -> "当前服务暂不支持"
    MyCapabilityAccess.Unavailable -> "暂不可用"
}

internal fun MyCapabilityAccess.loginRequestOrNull(): LoginRequest? = when (this) {
    is MyCapabilityAccess.LoginRequired -> request
    is MyCapabilityAccess.ReAuthRequired -> request
    else -> null
}

internal fun accountProjectionStatusMessage(authState: ProductionAuthState): String? = when (authState) {
    ProductionAuthState.LoggedOut -> null
    is ProductionAuthState.Restoring -> "正在恢复已保存的账号状态"
    is ProductionAuthState.Validating -> "正在验证已保存的账号状态"
    is ProductionAuthState.LoggedIn -> null
    is ProductionAuthState.ValidationUnavailable -> "暂时无法验证已保存的账号状态；不会视为已登出"
    is ProductionAuthState.ReAuthRequired -> "账号需要重新验证"
    is ProductionAuthState.RiskVerificationRequired -> "账号需要完成安全验证"
    is ProductionAuthState.DeviceValidationRequired -> "账号需要完成设备验证"
    is ProductionAuthState.Error -> when (authState.error) {
        AuthFailure.Network,
        AuthFailure.Timeout,
        AuthFailure.RateLimited,
        AuthFailure.InvalidResponse,
        AuthFailure.SecureValidationUnavailable,
        AuthFailure.AccessDenied,
        is AuthFailure.ProviderFailure,
        -> "账号状态暂时无法验证"
        else -> "账号需要重新验证"
    }
}

internal fun MyCapability.accountCapability(): AccountCapability = when (this) {
    MyCapability.Favorites -> AccountCapability.Favorites
    MyCapability.PrivateMusicCloud -> AccountCapability.PrivateMusicCloud
    MyCapability.ListeningRank -> AccountCapability.ListeningRank
    MyCapability.Profile -> AccountCapability.Profile
    MyCapability.SyncedPlaylists -> AccountCapability.SyncedPlaylists
    MyCapability.RecentPlayback,
    MyCapability.LocalMedia,
    MyCapability.ImportPlaylist,
    -> error("$this is not account-gated")
}

fun accountOverviewLoginRequest(): LoginRequest = LoginRequest(
    origin = LoginOrigin.My,
    intendedCapability = AccountCapability.AccountOverview,
)
