package com.wenking.samoyedmusic.feature.settings

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.listSaver
import com.wenking.samoyedmusic.core.model.AudioQuality

enum class SettingsCategory(val label: String) {
    Playback("播放"), SoundEffects("音效"), DownloadsAndStorage("下载与存储"),
    Personalization("个性化"), LyricsAndSystem("歌词与系统"),
    AccountAndPrivacy("账户与隐私"), About("关于");

    companion object {
        val frozenOrder: List<SettingsCategory> = entries
        val default: SettingsCategory = Playback
    }
}

enum class SettingsControlInteraction { Passive, Toggle, Choice, Action, Navigation }

enum class SettingsControl(val title: String, val interaction: SettingsControlInteraction) {
    PlayWithOtherApps("与其它应用同时播放", SettingsControlInteraction.Toggle),
    SleepTimer("定时关闭", SettingsControlInteraction.Choice),
    DownloadQuality("下载音质", SettingsControlInteraction.Choice),
    DownloadLocation("下载位置", SettingsControlInteraction.Passive),
    ClearCache("清除缓存", SettingsControlInteraction.Action),
    ThemeStyle("主题风格", SettingsControlInteraction.Choice),
    Language("语言", SettingsControlInteraction.Passive),
    AppNotificationStyle("使用 App 通知栏样式", SettingsControlInteraction.Toggle),
    CarBluetoothLyrics("车载蓝牙歌词", SettingsControlInteraction.Toggle),
    DesktopLyrics("桌面歌词", SettingsControlInteraction.Toggle),
    LockScreenLyrics("锁屏歌词", SettingsControlInteraction.Toggle),
    StatusBarLyrics("状态栏歌词", SettingsControlInteraction.Passive),
    PageLyricsFont("页面歌词字体", SettingsControlInteraction.Choice),
    PageLyricsSize("页面歌词字号", SettingsControlInteraction.Choice),
    DesktopLyricsFont("桌面歌词字体", SettingsControlInteraction.Choice),
    DesktopLyricsSize("桌面歌词字号", SettingsControlInteraction.Choice),
    AccountBinding("账号和绑定设置", SettingsControlInteraction.Navigation),
    MessageCenter("消息中心", SettingsControlInteraction.Navigation),
    PrivacySettings("隐私设置", SettingsControlInteraction.Navigation),
    PermissionExplanation("应用权限说明", SettingsControlInteraction.Navigation),
    PersonalInformationCollection("个人信息收集清单", SettingsControlInteraction.Navigation),
    ThirdPartySdkSharing("第三方共享及 SDK 清单", SettingsControlInteraction.Navigation),
    VersionInformation("版本信息", SettingsControlInteraction.Navigation),
    Changelog("更新日志", SettingsControlInteraction.Navigation),
    ProjectSource("项目源码（GitHub）", SettingsControlInteraction.Navigation),
    Disclaimer("免责声明", SettingsControlInteraction.Navigation),
    SimplifiedPrivacy("简版隐私说明", SettingsControlInteraction.Navigation),
}

enum class SleepTimerOption(val label: String) {
    Off("未开启"), ThirtyMinutes("30 分钟后"), SixtyMinutes("60 分钟后")
}

enum class DownloadQualityPreference(val label: String, val audioQuality: AudioQuality) {
    Standard("标准音质", AudioQuality.Standard), High("高品质 / HQ", AudioQuality.HighQuality)
}

enum class ThemePreference(val label: String) {
    Light("浅色"), FollowSystem("跟随系统"), Dark("深色")
}

enum class LyricFontChoice(val label: String) {
    FollowDefault("跟随默认"), SystemSans("系统默认"),
    SystemSerif("系统衬线"), SystemMonospace("系统等宽")
}

enum class LyricSizeLevel(val label: String) {
    Tiny("极小"), VerySmall("很小"), Small("小"), Standard("标准"),
    Large("大"), VeryLarge("很大"), Huge("极大")
}

data class PageLyricsTypographyPreference(
    val font: LyricFontChoice,
    val size: LyricSizeLevel,
)

val SettingsUiState.pageLyricsTypography: PageLyricsTypographyPreference
    get() = PageLyricsTypographyPreference(pageLyricsFont, pageLyricsSize)

enum class SettingsChoiceAnchorPolicy {
    TriggerLocal,
}

object SettingsPanelLayoutContract {
    const val rightContentScrollable: Boolean = true
    const val oneActiveChoiceAtATime: Boolean = true
    val choiceAnchorPolicy: SettingsChoiceAnchorPolicy = SettingsChoiceAnchorPolicy.TriggerLocal
}

enum class CacheClearState { Idle, Confirmation, Clearing, Completed }

@Immutable
data class SettingsUiState(
    val selectedCategory: SettingsCategory = SettingsCategory.default,
    val playWithOtherApps: Boolean = true,
    val sleepTimer: SleepTimerOption = SleepTimerOption.Off,
    val downloadQuality: DownloadQualityPreference = DownloadQualityPreference.Standard,
    val cacheBytes: Long = 128L * 1024L * 1024L,
    val cacheClearState: CacheClearState = CacheClearState.Idle,
    val theme: ThemePreference = ThemePreference.Light,
    val useAppNotificationStyle: Boolean = true,
    val carBluetoothLyrics: Boolean = false,
    val desktopLyrics: Boolean = false,
    val lockScreenLyrics: Boolean = true,
    val pageLyricsFont: LyricFontChoice = LyricFontChoice.FollowDefault,
    val pageLyricsSize: LyricSizeLevel = LyricSizeLevel.Standard,
    val desktopLyricsFont: LyricFontChoice = LyricFontChoice.FollowDefault,
    val desktopLyricsSize: LyricSizeLevel = LyricSizeLevel.Standard,
)

sealed interface SettingsAction {
    data class SelectCategory(val category: SettingsCategory) : SettingsAction
    data class Toggle(val control: SettingsControl) : SettingsAction
    data class SelectChoice(val control: SettingsControl, val optionId: String) : SettingsAction
    data object RequestCacheClear : SettingsAction
    data object ConfirmCacheClear : SettingsAction
    data object CompleteCacheClear : SettingsAction
    data object DismissCacheClear : SettingsAction
}

fun updateSettingsState(state: SettingsUiState, action: SettingsAction): SettingsUiState = when (action) {
    is SettingsAction.SelectCategory -> state.copy(selectedCategory = action.category)
    is SettingsAction.Toggle -> when (action.control) {
        SettingsControl.PlayWithOtherApps -> state.copy(playWithOtherApps = !state.playWithOtherApps)
        SettingsControl.AppNotificationStyle ->
            state.copy(useAppNotificationStyle = !state.useAppNotificationStyle)
        SettingsControl.CarBluetoothLyrics ->
            state.copy(carBluetoothLyrics = !state.carBluetoothLyrics)
        SettingsControl.DesktopLyrics -> state.copy(desktopLyrics = !state.desktopLyrics)
        SettingsControl.LockScreenLyrics -> state.copy(lockScreenLyrics = !state.lockScreenLyrics)
        else -> state
    }
    is SettingsAction.SelectChoice -> selectChoice(state, action.control, action.optionId)
    SettingsAction.RequestCacheClear -> state.copy(cacheClearState = CacheClearState.Confirmation)
    SettingsAction.ConfirmCacheClear -> state.copy(cacheClearState = CacheClearState.Clearing)
    SettingsAction.CompleteCacheClear -> state.copy(cacheBytes = 0L, cacheClearState = CacheClearState.Completed)
    SettingsAction.DismissCacheClear -> state.copy(cacheClearState = CacheClearState.Idle)
}

private fun selectChoice(state: SettingsUiState, control: SettingsControl, optionId: String): SettingsUiState =
    when (control) {
        SettingsControl.SleepTimer -> enumValueOrNull<SleepTimerOption>(optionId)?.let { state.copy(sleepTimer = it) } ?: state
        SettingsControl.DownloadQuality -> enumValueOrNull<DownloadQualityPreference>(optionId)?.let { state.copy(downloadQuality = it) } ?: state
        SettingsControl.ThemeStyle -> enumValueOrNull<ThemePreference>(optionId)
            ?.takeIf { it == ThemePreference.Light }?.let { state.copy(theme = it) } ?: state
        SettingsControl.PageLyricsFont -> enumValueOrNull<LyricFontChoice>(optionId)?.let { state.copy(pageLyricsFont = it) } ?: state
        SettingsControl.PageLyricsSize -> enumValueOrNull<LyricSizeLevel>(optionId)?.let { state.copy(pageLyricsSize = it) } ?: state
        SettingsControl.DesktopLyricsFont -> enumValueOrNull<LyricFontChoice>(optionId)?.let { state.copy(desktopLyricsFont = it) } ?: state
        SettingsControl.DesktopLyricsSize -> enumValueOrNull<LyricSizeLevel>(optionId)?.let { state.copy(desktopLyricsSize = it) } ?: state
        else -> state
    }

private inline fun <reified T : Enum<T>> enumValueOrNull(name: String): T? =
    enumValues<T>().firstOrNull { it.name == name }

sealed interface SettingsPanelContent {
    data class Rows(val rows: List<SettingsRowUiModel>) : SettingsPanelContent
    data class Deferred(val title: String, val message: String) : SettingsPanelContent
}

@Immutable
data class SettingsRowUiModel(
    val control: SettingsControl,
    val value: String? = null,
    val supportingText: String? = null,
    val toggleValue: Boolean? = null,
) {
    val title: String = control.title
    val interaction: SettingsControlInteraction = control.interaction
}

@Immutable
data class SettingsChoiceOption(
    val id: String,
    val label: String,
    val supportingText: String? = null,
    val available: Boolean = true,
)

fun choiceOptionsFor(control: SettingsControl): List<SettingsChoiceOption> = when (control) {
    SettingsControl.SleepTimer -> SleepTimerOption.entries.map { SettingsChoiceOption(it.name, it.label) }
    SettingsControl.DownloadQuality -> listOf(
        SettingsChoiceOption(DownloadQualityPreference.Standard.name, DownloadQualityPreference.Standard.label, "默认下载偏好"),
        SettingsChoiceOption(DownloadQualityPreference.High.name, DownloadQualityPreference.High.label, "在歌曲能力支持时优先使用"),
        SettingsChoiceOption("SuperQuality", "无损 / SQ", "需由歌曲能力与账号权益支持", available = false),
    )
    SettingsControl.ThemeStyle -> listOf(
        SettingsChoiceOption(ThemePreference.Light.name, ThemePreference.Light.label),
        SettingsChoiceOption(ThemePreference.FollowSystem.name, ThemePreference.FollowSystem.label, "后续版本", available = false),
        SettingsChoiceOption(ThemePreference.Dark.name, ThemePreference.Dark.label, "后续版本", available = false),
    )
    SettingsControl.PageLyricsFont, SettingsControl.DesktopLyricsFont ->
        LyricFontChoice.entries.map { SettingsChoiceOption(it.name, it.label) }
    SettingsControl.PageLyricsSize, SettingsControl.DesktopLyricsSize ->
        LyricSizeLevel.entries.map { SettingsChoiceOption(it.name, it.label) }
    else -> emptyList()
}

fun selectedChoiceId(state: SettingsUiState, control: SettingsControl): String? = when (control) {
    SettingsControl.SleepTimer -> state.sleepTimer.name
    SettingsControl.DownloadQuality -> state.downloadQuality.name
    SettingsControl.ThemeStyle -> state.theme.name
    SettingsControl.PageLyricsFont -> state.pageLyricsFont.name
    SettingsControl.PageLyricsSize -> state.pageLyricsSize.name
    SettingsControl.DesktopLyricsFont -> state.desktopLyricsFont.name
    SettingsControl.DesktopLyricsSize -> state.desktopLyricsSize.name
    else -> null
}

fun settingsContentFor(state: SettingsUiState, category: SettingsCategory = state.selectedCategory): SettingsPanelContent =
    when (category) {
        SettingsCategory.Playback -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.PlayWithOtherApps,
                supportingText = "本机偏好；实际音频焦点将在播放服务接入后生效",
                toggleValue = state.playWithOtherApps),
            SettingsRowUiModel(SettingsControl.SleepTimer, value = state.sleepTimer.label,
                supportingText = "记录关闭计划；当前未连接播放停止执行"),
        ))
        SettingsCategory.SoundEffects -> SettingsPanelContent.Deferred("音效", "当前版本暂不支持")
        SettingsCategory.DownloadsAndStorage -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.DownloadQuality, value = state.downloadQuality.label,
                supportingText = "仅作为默认下载偏好；实际可用音质由歌曲能力决定"),
            SettingsRowUiModel(SettingsControl.DownloadLocation, value = "应用专属存储",
                supportingText = "当前版本不支持更改位置"),
            SettingsRowUiModel(SettingsControl.ClearCache, value = cacheValueLabel(state),
                supportingText = "仅清理本页展示的演示数据"),
        ))
        SettingsCategory.Personalization -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.ThemeStyle, value = state.theme.label),
            SettingsRowUiModel(SettingsControl.Language, value = "简体中文", supportingText = "后续版本支持切换"),
        ))
        SettingsCategory.LyricsAndSystem -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.AppNotificationStyle,
                supportingText = "仅记录本机偏好；当前未连接系统通知样式",
                toggleValue = state.useAppNotificationStyle),
            SettingsRowUiModel(SettingsControl.CarBluetoothLyrics,
                supportingText = "仅记录本机偏好；当前未连接车载或蓝牙歌词能力",
                toggleValue = state.carBluetoothLyrics),
            SettingsRowUiModel(SettingsControl.DesktopLyrics,
                supportingText = "仅记录本机偏好；当前未连接桌面歌词显示能力",
                toggleValue = state.desktopLyrics),
            SettingsRowUiModel(SettingsControl.LockScreenLyrics,
                supportingText = "仅记录本机偏好；当前未连接锁屏歌词显示能力",
                toggleValue = state.lockScreenLyrics),
            SettingsRowUiModel(SettingsControl.StatusBarLyrics,
                value = "当前版本暂不支持"),
            SettingsRowUiModel(SettingsControl.PageLyricsFont, value = state.pageLyricsFont.label),
            SettingsRowUiModel(SettingsControl.PageLyricsSize, value = state.pageLyricsSize.label),
            SettingsRowUiModel(SettingsControl.DesktopLyricsFont, value = state.desktopLyricsFont.label),
            SettingsRowUiModel(SettingsControl.DesktopLyricsSize, value = state.desktopLyricsSize.label),
        ))
        SettingsCategory.AccountAndPrivacy -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.AccountBinding),
            SettingsRowUiModel(SettingsControl.MessageCenter, supportingText = "账号消息 · 演示内容"),
            SettingsRowUiModel(SettingsControl.PrivacySettings),
            SettingsRowUiModel(SettingsControl.PermissionExplanation),
            SettingsRowUiModel(SettingsControl.PersonalInformationCollection),
            SettingsRowUiModel(SettingsControl.ThirdPartySdkSharing),
        ))
        SettingsCategory.About -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.VersionInformation),
            SettingsRowUiModel(SettingsControl.Changelog),
            SettingsRowUiModel(SettingsControl.ProjectSource),
            SettingsRowUiModel(SettingsControl.Disclaimer),
            SettingsRowUiModel(SettingsControl.SimplifiedPrivacy),
        ))
    }

private fun cacheValueLabel(state: SettingsUiState): String = when (state.cacheClearState) {
    CacheClearState.Clearing -> "正在清理…"
    CacheClearState.Completed -> "已清理"
    CacheClearState.Idle, CacheClearState.Confirmation -> formatCacheSize(state.cacheBytes)
}

internal fun formatCacheSize(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes % (1024L * 1024L) == 0L -> "${bytes / (1024L * 1024L)} MB"
    else -> "$bytes B"
}

val SettingsUiStateSaver = listSaver<SettingsUiState, Any>(
    save = { state -> listOf(
        state.selectedCategory.ordinal, state.playWithOtherApps, state.sleepTimer.ordinal,
        state.downloadQuality.ordinal, state.cacheBytes, state.cacheClearState.ordinal,
        state.theme.ordinal, state.useAppNotificationStyle, state.carBluetoothLyrics,
        state.desktopLyrics, state.lockScreenLyrics, state.pageLyricsFont.ordinal,
        state.pageLyricsSize.ordinal, state.desktopLyricsFont.ordinal, state.desktopLyricsSize.ordinal,
    ) },
    restore = { values -> SettingsUiState(
        selectedCategory = SettingsCategory.entries.getOrElse(values[0] as Int) { SettingsCategory.default },
        playWithOtherApps = values[1] as Boolean,
        sleepTimer = SleepTimerOption.entries.getOrElse(values[2] as Int) { SleepTimerOption.Off },
        downloadQuality = DownloadQualityPreference.entries.getOrElse(values[3] as Int) { DownloadQualityPreference.Standard },
        cacheBytes = values[4] as Long,
        cacheClearState = CacheClearState.entries.getOrElse(values[5] as Int) { CacheClearState.Idle },
        theme = ThemePreference.entries.getOrElse(values[6] as Int) { ThemePreference.Light },
        useAppNotificationStyle = values[7] as Boolean,
        carBluetoothLyrics = values[8] as Boolean,
        desktopLyrics = values[9] as Boolean,
        lockScreenLyrics = values[10] as Boolean,
        pageLyricsFont = LyricFontChoice.entries.getOrElse(values[11] as Int) { LyricFontChoice.FollowDefault },
        pageLyricsSize = LyricSizeLevel.entries.getOrElse(values[12] as Int) { LyricSizeLevel.Standard },
        desktopLyricsFont = LyricFontChoice.entries.getOrElse(values[13] as Int) { LyricFontChoice.FollowDefault },
        desktopLyricsSize = LyricSizeLevel.entries.getOrElse(values[14] as Int) { LyricSizeLevel.Standard },
    ) },
)
