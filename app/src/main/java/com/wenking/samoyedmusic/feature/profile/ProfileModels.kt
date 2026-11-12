package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.library.FakeMyData
import com.wenking.samoyedmusic.feature.library.MyIdentity
import com.wenking.samoyedmusic.feature.profile.provider.ProfileGender
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.profile.provider.ProfileState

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

    data object Unavailable : ProfileAccess

    data class LoginRequired(val request: LoginRequest) : ProfileAccess
}

fun resolveProfileAccess(sessionState: AccountSessionState): ProfileAccess = when (sessionState) {
    AccountSessionState.LoggedIn -> ProfileAccess.Available
    AccountSessionState.Recovering -> ProfileAccess.Unavailable
    AccountSessionState.LoggedOut ->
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

data class ProfileIdentityProjection(
    val identity: MyIdentity,
    val avatarUrl: String?,
    val backgroundUrl: String?,
    val staticBackgroundUrl: String?,
    val statusMessage: String,
)

fun profileIdentityProjection(
    accountIdentity: AccountIdentity,
    state: ProfileState,
): ProfileIdentityProjection {
    val content = state as? ProfileState.Content
    val snapshot = content?.snapshot
        ?.takeIf { it.accountIdentity == accountIdentity }
    val status = when {
        snapshot != null && content.refreshFailure != null ->
            "个人资料刷新失败，正在显示上次内容；会员状态尚未接入"
        snapshot != null && content.isRefreshing ->
            "正在刷新个人资料；会员状态尚未接入"
        snapshot != null -> "个人资料已同步；会员状态尚未接入"
        state is ProfileState.Loading && state.accountIdentity == accountIdentity -> "正在加载个人资料"
        else -> "个人资料暂时不可用；账号身份仍已验证"
    }
    return ProfileIdentityProjection(
        identity = MyIdentity(
            nickname = snapshot?.nickname?.takeIf(String::isNotBlank) ?: "酷狗账号",
            levelLabel = "账号 ID ${accountIdentity.nativeUserId}",
            vipLabel = "会员状态未接入",
        ),
        avatarUrl = snapshot?.avatarUrl?.takeIf(String::isNotBlank),
        backgroundUrl = snapshot?.backgroundUrl?.takeIf(String::isNotBlank),
        staticBackgroundUrl = snapshot?.staticBackgroundUrl?.takeIf(String::isNotBlank),
        statusMessage = status,
    )
}

/**
 * Only date formats established by the Profile parser's existing fixtures are rendered as dates.
 * Numeric rtime/reg_time values may be epoch seconds, milliseconds, or provider-specific:
 * without a verified live contract, do not guess their unit or turn them into an invented date.
 */
/**
 * Both identity and authenticated session generation must match the current account.
 * This keeps Favorites art/count scoped across login recovery and Standard/Lite switching.
 */
internal fun profileFavoriteScopeMatches(
    authenticatedIdentity: AccountIdentity?,
    authenticatedGeneration: SessionGeneration?,
    libraryIdentity: AccountIdentity?,
    libraryGeneration: SessionGeneration?,
): Boolean = authenticatedIdentity != null &&
    authenticatedGeneration != null &&
    authenticatedIdentity == libraryIdentity &&
    authenticatedGeneration == libraryGeneration

internal fun profileRegistrationDateOrNull(raw: String?): String? {
    val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return when {
        Regex("""\d{4}-\d{2}-\d{2}""").matches(value) ->
            runCatching { java.time.LocalDate.parse(value).toString() }.getOrNull()
        Regex("""\d{4}""").matches(value) ->
            value.takeIf { it.toInt() in 1900..2100 }
        else -> null
    }
}

fun profileInformationProjection(
    accountIdentity: AccountIdentity,
    state: ProfileState,
): List<ProfileInformationField> {
    val snapshot = (state as? ProfileState.Content)?.snapshot
        ?.takeIf { it.accountIdentity == accountIdentity }
    return buildList {
        add(ProfileInformationField("账号提供方", "酷狗音乐"))
        add(ProfileInformationField("账号 ID", accountIdentity.nativeUserId))
        snapshot?.nickname?.takeIf(String::isNotBlank)?.let { add(ProfileInformationField("昵称", it)) }
        snapshot?.username?.takeIf(String::isNotBlank)?.let { add(ProfileInformationField("用户名", it)) }
        snapshot?.signature?.takeIf(String::isNotBlank)?.let { add(ProfileInformationField("个性签名", it)) }
        snapshot?.gender?.let { gender ->
            add(
                ProfileInformationField(
                    "性别",
                    when (gender) {
                        ProfileGender.Female -> "女"
                        ProfileGender.Male -> "男"
                        ProfileGender.Unknown -> "未设置"
                    },
                ),
            )
        }
        snapshot?.birthday?.takeIf(String::isNotBlank)?.let { add(ProfileInformationField("生日", it)) }
        listOfNotNull(
            snapshot?.province?.takeIf(String::isNotBlank),
            snapshot?.city?.takeIf(String::isNotBlank),
        ).joinToString(" ").takeIf(String::isNotBlank)?.let { add(ProfileInformationField("地区", it)) }
        profileRegistrationDateOrNull(snapshot?.registrationTime)
            ?.let { add(ProfileInformationField("注册时间", it)) }
        snapshot?.followingCount?.let { add(ProfileInformationField("关注", it.toString())) }
        snapshot?.followerCount?.let { add(ProfileInformationField("粉丝", it.toString())) }
        snapshot?.visitorCount?.let { add(ProfileInformationField("访客", it.toString())) }
        add(ProfileInformationField("会员状态", "未接入"))
    }
}

fun profileListeningRankDestination(): AppDestination = AppDestination.ListeningRank

fun profilePlaylistRoute(playlist: PlaylistSummary): String =
    AppDestination.PlaylistDetail.routeFor(playlist.id)
