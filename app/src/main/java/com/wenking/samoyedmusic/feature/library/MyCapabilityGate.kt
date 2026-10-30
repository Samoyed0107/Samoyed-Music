package com.wenking.samoyedmusic.feature.library

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.isRetryableSessionValidationFailure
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

    data class TemporarilyUnavailable(
        val retryRequest: LoginRequest?,
    ) : MyCapabilityAccess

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
        AccountSessionState.Recovering,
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
        if (
            selectedBackend == KugouBackend.LITE &&
            capability in setOf(MyCapability.ListeningRank, MyCapability.PrivateMusicCloud)
        ) {
            when (authState) {
                is ProductionAuthState.LoggedIn -> {
                    val expectedNamespace = KugouSessionNamespace.fromBackend(selectedBackend)
                    if (
                        authState.context.sessionNamespace == expectedNamespace &&
                        authState.context.sessionGeneration.namespace == expectedNamespace
                    ) MyCapabilityAccess.Available else MyCapabilityAccess.TemporarilyUnavailable(retryRequest = null)
                }
                ProductionAuthState.LoggedOut -> MyCapabilityAccess.LoginRequired(request)
                is ProductionAuthState.Restoring,
                is ProductionAuthState.Validating,
                -> MyCapabilityAccess.ValidationPending
                is ProductionAuthState.ReAuthRequired,
                is ProductionAuthState.RiskVerificationRequired,
                is ProductionAuthState.DeviceValidationRequired,
                -> MyCapabilityAccess.ReAuthRequired(request)
                is ProductionAuthState.ValidationUnavailable ->
                    if (authState.error.isRetryableSessionValidationFailure()) {
                        MyCapabilityAccess.TemporarilyUnavailable(retryRequest = request)
                    } else {
                        MyCapabilityAccess.ReAuthRequired(request)
                    }
                is ProductionAuthState.Error ->
                    if (authState.error.isRetryableSessionValidationFailure()) {
                        MyCapabilityAccess.TemporarilyUnavailable(retryRequest = null)
                    } else {
                        MyCapabilityAccess.ReAuthRequired(request)
                    }
            }
        } else when (authState) {
            is ProductionAuthState.LoggedIn -> {
                if (
                    selectedBackend == KugouBackend.STANDARD ||
                    (
                        selectedBackend == KugouBackend.LITE &&
                            capability in setOf(
                                MyCapability.Profile,
                                MyCapability.Favorites,
                                MyCapability.SyncedPlaylists,
                            )
                        )
                ) {
                    MyCapabilityAccess.Available
                } else {
                    MyCapabilityAccess.NotSupported
                }
            }
            is ProductionAuthState.Restoring,
            is ProductionAuthState.Validating,
            -> MyCapabilityAccess.ValidationPending
            is ProductionAuthState.ValidationUnavailable ->
                if (authState.error.isRetryableSessionValidationFailure()) {
                    MyCapabilityAccess.TemporarilyUnavailable(retryRequest = request)
                } else {
                    MyCapabilityAccess.ReAuthRequired(request)
                }
            ProductionAuthState.LoggedOut -> MyCapabilityAccess.LoginRequired(request)
            is ProductionAuthState.ReAuthRequired,
            is ProductionAuthState.RiskVerificationRequired,
            is ProductionAuthState.DeviceValidationRequired,
            -> MyCapabilityAccess.ReAuthRequired(request)
            is ProductionAuthState.Error ->
                if (authState.error.isRetryableSessionValidationFailure()) {
                    MyCapabilityAccess.TemporarilyUnavailable(retryRequest = null)
                } else {
                    MyCapabilityAccess.ReAuthRequired(request)
                }
        }
    }
}

internal fun MyCapabilityAccess.presentationLabel(): String? = when (this) {
    MyCapabilityAccess.Available -> null
    is MyCapabilityAccess.LoginRequired -> "登录后可用"
    MyCapabilityAccess.ValidationPending -> "账号验证中"
    is MyCapabilityAccess.ReAuthRequired -> "需要重新验证"
    is MyCapabilityAccess.TemporarilyUnavailable -> "暂时不可用"
    MyCapabilityAccess.NotSupported -> "当前服务暂不支持"
    MyCapabilityAccess.Unavailable -> "暂不可用"
}

internal fun MyCapabilityAccess.loginRequestOrNull(): LoginRequest? = when (this) {
    is MyCapabilityAccess.LoginRequired -> request
    is MyCapabilityAccess.ReAuthRequired -> request
    is MyCapabilityAccess.TemporarilyUnavailable -> retryRequest
    else -> null
}

internal fun accountProjectionStatusMessage(
    authState: ProductionAuthState,
): String? = when (authState) {
    ProductionAuthState.LoggedOut,
    is ProductionAuthState.LoggedIn,
    -> null
    is ProductionAuthState.Restoring,
    is ProductionAuthState.Validating,
    -> "账号验证中"
    is ProductionAuthState.ValidationUnavailable ->
        if (authState.error.isRetryableSessionValidationFailure()) {
            "账号状态暂时无法验证，请重试"
        } else {
            "登录状态已失效，请重新登录"
        }
    is ProductionAuthState.ReAuthRequired,
    is ProductionAuthState.RiskVerificationRequired,
    is ProductionAuthState.DeviceValidationRequired,
    -> "登录状态已失效，请重新登录"
    is ProductionAuthState.Error ->
        if (authState.error.isRetryableSessionValidationFailure()) "账号服务暂时不可用" else "登录状态需要重新验证"
}

internal fun ProductionAuthState.canRetryMyValidation(): Boolean =
    this is ProductionAuthState.ValidationUnavailable && error.isRetryableSessionValidationFailure()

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
