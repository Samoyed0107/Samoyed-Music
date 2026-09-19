package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.library.FakeMyData
import com.wenking.samoyedmusic.feature.library.MyIdentity
import com.wenking.samoyedmusic.feature.playlist.Stage1PlaylistLibraryState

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
    val identity = FakeMyData.identity

    val publicPlaylistIds = listOf("night-cycle", "on-the-way", "focus-study", "light-music")

    val information = listOf(
        ProfileInformationField("展示身份", identity.nickname),
        ProfileInformationField("音乐等级", identity.levelLabel),
        ProfileInformationField("会员状态", identity.vipLabel),
        ProfileInformationField("音乐偏好", "华语 · 轻音乐"),
    )
}

fun verifiedProfileIdentity(accountIdentity: AccountIdentity): MyIdentity = MyIdentity(
    nickname = "酷狗账号",
    levelLabel = "账号 ID ${accountIdentity.nativeUserId}",
    vipLabel = "会员状态未接入",
)

fun verifiedProfileInformation(accountIdentity: AccountIdentity): List<ProfileInformationField> = listOf(
    ProfileInformationField("账号提供方", "酷狗音乐"),
    ProfileInformationField("账号 ID", accountIdentity.nativeUserId),
    ProfileInformationField("昵称", "未接入"),
    ProfileInformationField("账号等级", "未接入"),
    ProfileInformationField("会员状态", "未接入"),
)

fun profilePublicPlaylists(library: Stage1PlaylistLibraryState): List<PlaylistSummary> =
    Stage1ProfileData.publicPlaylistIds.mapNotNull(library::summary)

fun profileListeningRankDestination(): AppDestination = AppDestination.ListeningRank

fun profilePlaylistRoute(playlist: PlaylistSummary): String =
    AppDestination.PlaylistDetail.routeFor(playlist.id)
