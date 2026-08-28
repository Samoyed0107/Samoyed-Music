package com.kugouconcept.pad.feature.library

import com.kugouconcept.pad.feature.account.session.AccountCapability
import com.kugouconcept.pad.feature.account.session.AccountSessionState
import com.kugouconcept.pad.feature.account.session.LoginOrigin
import com.kugouconcept.pad.feature.account.session.LoginRequest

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
    MyMusicSource.DevicePlaybackHistory -> "最近播放"
    MyMusicSource.DeviceLocalMedia -> "本地歌曲"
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
    -> if (sessionState == AccountSessionState.LoggedIn) {
        MyCapabilityAccess.Available
    } else {
        MyCapabilityAccess.LoginRequired(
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
