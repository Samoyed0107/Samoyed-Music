package com.wenking.samoyedmusic.feature.library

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
    SyncedPlaylists,
    ImportPlaylist,
}

internal val MyCapability.requiresAccount: Boolean
    get() = when (this) {
        MyCapability.Favorites,
        MyCapability.PrivateMusicCloud,
        MyCapability.ListeningRank,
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

    data object Unavailable : MyCapabilityAccess
}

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

private fun MyCapability.accountCapability(): AccountCapability = when (this) {
    MyCapability.Favorites -> AccountCapability.Favorites
    MyCapability.PrivateMusicCloud -> AccountCapability.PrivateMusicCloud
    MyCapability.ListeningRank -> AccountCapability.ListeningRank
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
