package com.kugouconcept.pad.feature.profile

import com.kugouconcept.pad.core.model.PlaylistSummary
import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.feature.account.session.AccountCapability
import com.kugouconcept.pad.feature.account.session.AccountSessionState
import com.kugouconcept.pad.feature.account.session.LoginOrigin
import com.kugouconcept.pad.feature.account.session.LoginRequest
import com.kugouconcept.pad.feature.library.FakeMyData
import com.kugouconcept.pad.feature.library.MyIdentity
import com.kugouconcept.pad.feature.playlist.Stage1PlaylistLibraryState

enum class ProfileTab(val label: String) {
    Music("音乐"),
    Information("资料"),
}

data class ProfileInformationField(
    val label: String,
    val value: String,
)

sealed interface ProfileAccess {
    data object Available : ProfileAccess

    data class LoginRequired(val request: LoginRequest) : ProfileAccess
}

fun resolveProfileAccess(sessionState: AccountSessionState): ProfileAccess =
    if (sessionState == AccountSessionState.LoggedIn) {
        ProfileAccess.Available
    } else {
        ProfileAccess.LoginRequired(LoginRequest(LoginOrigin.My, AccountCapability.Profile))
    }

object Stage1ProfileData {
    const val demoDisclosure = "演示数据"
    val identity: MyIdentity = FakeMyData.identity

    val publicPlaylistIds = listOf("night-cycle", "on-the-way", "focus-study", "light-music")

    val information = listOf(
        ProfileInformationField("展示身份", identity.nickname),
        ProfileInformationField("音乐等级", identity.levelLabel),
        ProfileInformationField("会员状态", identity.vipLabel),
        ProfileInformationField("音乐偏好", "华语 · 轻音乐"),
    )
}

fun profilePublicPlaylists(library: Stage1PlaylistLibraryState): List<PlaylistSummary> =
    Stage1ProfileData.publicPlaylistIds.mapNotNull(library::summary)

fun profileListeningRankDestination(): AppDestination = AppDestination.ListeningRank

fun profilePlaylistRoute(playlist: PlaylistSummary): String =
    AppDestination.PlaylistDetail.routeFor(playlist.id)
