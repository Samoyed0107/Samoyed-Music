package com.wenking.samoyedmusic.feature.settings

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.listSaver
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.playback.GlobalPlaybackQualityPreference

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
    OnlinePlaybackQuality("在线播放音质", SettingsControlInteraction.Choice),
    SleepTimer("定时关闭", SettingsControlInteraction.Passive),
    DownloadQuality("下载音质", SettingsControlInteraction.Choice),
    DownloadLocation("下载位置", SettingsControlInteraction.Passive),
    ClearCache("清除缓存", SettingsControlInteraction.Passive),
    ThemeStyle("主题风格", SettingsControlInteraction.Passive),
    Language("语言", SettingsControlInteraction.Passive),
    AppNotificationStyle("使用 App 通知栏样式", SettingsControlInteraction.Passive),
    CarBluetoothLyrics("车载蓝牙歌词", SettingsControlInteraction.Passive),
    DesktopLyrics("桌面歌词", SettingsControlInteraction.Passive),
    LockScreenLyrics("锁屏歌词", SettingsControlInteraction.Passive),
    StatusBarLyrics("状态栏歌词", SettingsControlInteraction.Passive),
    PageLyricsFont("页面歌词字体", SettingsControlInteraction.Choice),
    PageLyricsSize("页面歌词字号", SettingsControlInteraction.Choice),
    DesktopLyricsFont("桌面歌词字体", SettingsControlInteraction.Passive),
    DesktopLyricsSize("桌面歌词字号", SettingsControlInteraction.Passive),
    AccountBinding("账号和绑定设置", SettingsControlInteraction.Navigation),
    MessageCenter("消息中心", SettingsControlInteraction.Passive),
    PrivacySettings("隐私设置", SettingsControlInteraction.Navigation),
    PermissionExplanation("应用权限说明", SettingsControlInteraction.Navigation),
    PersonalInformationCollection("个人信息收集清单", SettingsControlInteraction.Navigation),
    ThirdPartySdkSharing("第三方共享及 SDK 清单", SettingsControlInteraction.Navigation),
    VersionInformation("版本信息", SettingsControlInteraction.Navigation),
    Changelog("更新日志", SettingsControlInteraction.Navigation),
    ProjectSource("项目源码（GitHub）", SettingsControlInteraction.Passive),
    Disclaimer("免责声明", SettingsControlInteraction.Navigation),
    SimplifiedPrivacy("简版隐私说明", SettingsControlInteraction.Navigation),
}

enum class DownloadQualityPreference(val label: String, val audioQuality: AudioQuality) {
    Standard("标准音质", AudioQuality.Standard), High("高品质 / HQ", AudioQuality.HighQuality)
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

@Immutable
data class SettingsUiState(
    val selectedCategory: SettingsCategory = SettingsCategory.default,
    val playWithOtherApps: Boolean = true,
    val downloadQuality: DownloadQualityPreference = DownloadQualityPreference.Standard,
    val pageLyricsFont: LyricFontChoice = LyricFontChoice.FollowDefault,
    val pageLyricsSize: LyricSizeLevel = LyricSizeLevel.Standard,
    val playbackQualityPreference: GlobalPlaybackQualityPreference = GlobalPlaybackQualityPreference.Default,
)

fun SettingsUiState.projectPlaybackQualityPreference(
    preference: GlobalPlaybackQualityPreference,
): SettingsUiState = if (playbackQualityPreference == preference) this else copy(playbackQualityPreference = preference)

fun SettingsAction.globalPlaybackQualityPreferenceEditOrNull(): GlobalPlaybackQualityPreference? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.OnlinePlaybackQuality }
        ?.let { GlobalPlaybackQualityPreference.fromOptionId(it.optionId) }

sealed interface SettingsAction {
    data class SelectCategory(val category: SettingsCategory) : SettingsAction
    data class Toggle(val control: SettingsControl) : SettingsAction
    data class SelectChoice(val control: SettingsControl, val optionId: String) : SettingsAction
}

fun updateSettingsState(state: SettingsUiState, action: SettingsAction): SettingsUiState = when (action) {
    is SettingsAction.SelectCategory -> state.copy(selectedCategory = action.category)
    is SettingsAction.Toggle -> when (action.control) {
        SettingsControl.PlayWithOtherApps -> state.copy(playWithOtherApps = !state.playWithOtherApps)
        else -> state
    }
    is SettingsAction.SelectChoice -> selectChoice(state, action.control, action.optionId)
}

private fun selectChoice(state: SettingsUiState, control: SettingsControl, optionId: String): SettingsUiState =
    when (control) {
        SettingsControl.DownloadQuality -> enumValueOrNull<DownloadQualityPreference>(optionId)?.let { state.copy(downloadQuality = it) } ?: state
        SettingsControl.PageLyricsFont -> enumValueOrNull<LyricFontChoice>(optionId)?.let { state.copy(pageLyricsFont = it) } ?: state
        SettingsControl.PageLyricsSize -> enumValueOrNull<LyricSizeLevel>(optionId)?.let { state.copy(pageLyricsSize = it) } ?: state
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
    SettingsControl.OnlinePlaybackQuality -> GlobalPlaybackQualityPreference.entries.map { preference ->
        SettingsChoiceOption(
            id = preference.name,
            label = preference.label,
            supportingText = if (preference == GlobalPlaybackQualityPreference.Standard) {
                "向后兼容的默认在线播放请求偏好"
            } else {
                "实际可用音质与回退结果仍由播放源解析决定"
            },
        )
    }
    SettingsControl.DownloadQuality -> listOf(
        SettingsChoiceOption(DownloadQualityPreference.Standard.name, DownloadQualityPreference.Standard.label, "默认下载偏好"),
        SettingsChoiceOption(DownloadQualityPreference.High.name, DownloadQualityPreference.High.label, "在歌曲能力支持时优先使用"),
        SettingsChoiceOption("SuperQuality", "无损 / SQ", "需由歌曲能力与账号权益支持", available = false),
    )
    SettingsControl.PageLyricsFont -> LyricFontChoice.entries.map { SettingsChoiceOption(it.name, it.label) }
    SettingsControl.PageLyricsSize -> LyricSizeLevel.entries.map { SettingsChoiceOption(it.name, it.label) }
    else -> emptyList()
}

fun selectedChoiceId(state: SettingsUiState, control: SettingsControl): String? = when (control) {
    SettingsControl.OnlinePlaybackQuality -> state.playbackQualityPreference.name
    SettingsControl.DownloadQuality -> state.downloadQuality.name
    SettingsControl.PageLyricsFont -> state.pageLyricsFont.name
    SettingsControl.PageLyricsSize -> state.pageLyricsSize.name
    else -> null
}

fun settingsContentFor(state: SettingsUiState, category: SettingsCategory = state.selectedCategory): SettingsPanelContent =
    when (category) {
        SettingsCategory.Playback -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.PlayWithOtherApps,
                supportingText = "当前版本仅保留偏好展示，尚未连接实际音频焦点行为",
                toggleValue = state.playWithOtherApps),
            SettingsRowUiModel(
                SettingsControl.OnlinePlaybackQuality,
                value = state.playbackQualityPreference.label,
                supportingText = "用于后续在线播放源解析请求；实际播放音质以解析结果为准",
            ),
            unavailableRow(SettingsControl.SleepTimer),
        ))
        SettingsCategory.SoundEffects -> SettingsPanelContent.Deferred("音效", "当前版本暂不支持")
        SettingsCategory.DownloadsAndStorage -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.DownloadQuality, value = state.downloadQuality.label,
                supportingText = "当前版本仅保留默认偏好展示；实际可用音质仍由歌曲能力决定"),
            SettingsRowUiModel(SettingsControl.DownloadLocation, value = "应用专属存储",
                supportingText = "当前版本不支持更改位置"),
            unavailableRow(SettingsControl.ClearCache),
        ))
        SettingsCategory.Personalization -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.ThemeStyle, value = "浅色", supportingText = "当前运行时仅支持浅色主题"),
            SettingsRowUiModel(SettingsControl.Language, value = "简体中文", supportingText = "当前版本暂不支持切换"),
        ))
        SettingsCategory.LyricsAndSystem -> SettingsPanelContent.Rows(listOf(
            unavailableRow(SettingsControl.AppNotificationStyle),
            unavailableRow(SettingsControl.CarBluetoothLyrics),
            unavailableRow(SettingsControl.DesktopLyrics),
            unavailableRow(SettingsControl.LockScreenLyrics),
            unavailableRow(SettingsControl.StatusBarLyrics),
            SettingsRowUiModel(SettingsControl.PageLyricsFont, value = state.pageLyricsFont.label),
            SettingsRowUiModel(SettingsControl.PageLyricsSize, value = state.pageLyricsSize.label),
            unavailableRow(SettingsControl.DesktopLyricsFont),
            unavailableRow(SettingsControl.DesktopLyricsSize),
        ))
        SettingsCategory.AccountAndPrivacy -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.AccountBinding),
            unavailableRow(SettingsControl.MessageCenter),
            SettingsRowUiModel(SettingsControl.PrivacySettings),
            SettingsRowUiModel(SettingsControl.PermissionExplanation),
            SettingsRowUiModel(SettingsControl.PersonalInformationCollection),
            SettingsRowUiModel(SettingsControl.ThirdPartySdkSharing),
        ))
        SettingsCategory.About -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.VersionInformation),
            SettingsRowUiModel(SettingsControl.Changelog),
            SettingsRowUiModel(SettingsControl.ProjectSource, value = projectSourcePresentation(null).value),
            SettingsRowUiModel(SettingsControl.Disclaimer),
            SettingsRowUiModel(SettingsControl.SimplifiedPrivacy),
        ))
    }

private fun unavailableRow(control: SettingsControl): SettingsRowUiModel =
    SettingsRowUiModel(control = control, value = "当前版本暂不支持")

val SettingsUiStateSaver = listSaver<SettingsUiState, Any>(
    save = { state -> listOf(
        state.selectedCategory.ordinal,
        state.playWithOtherApps,
        state.downloadQuality.ordinal,
        state.pageLyricsFont.ordinal,
        state.pageLyricsSize.ordinal,
    ) },
    restore = { values -> SettingsUiState(
        selectedCategory = SettingsCategory.entries.getOrElse(values[0] as Int) { SettingsCategory.default },
        playWithOtherApps = values[1] as Boolean,
        downloadQuality = DownloadQualityPreference.entries.getOrElse(values[2] as Int) { DownloadQualityPreference.Standard },
        pageLyricsFont = LyricFontChoice.entries.getOrElse(values[3] as Int) { LyricFontChoice.FollowDefault },
        pageLyricsSize = LyricSizeLevel.entries.getOrElse(values[4] as Int) { LyricSizeLevel.Standard },
    ) },
)
