package com.wenking.samoyedmusic.feature.settings

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.listSaver
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.download.data.mediastore.MANAGED_DOWNLOAD_RELATIVE_PATH
import com.wenking.samoyedmusic.playback.AudioEffectPreset
import com.wenking.samoyedmusic.playback.GlobalPlaybackQualityPreference
import com.wenking.samoyedmusic.playback.PlaybackAudioPreference
import com.wenking.samoyedmusic.playback.SystemLyricsPreference
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability

enum class SettingsCategory(val label: String) {
    Playback("播放"), SoundEffects("音效"), DownloadsAndStorage("下载与存储"),
    MusicService("音乐服务"), Personalization("个性化"), LyricsAndSystem("歌词与系统"),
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
    AudioEffectMode("音效模式", SettingsControlInteraction.Choice),
    SleepTimer("定时关闭", SettingsControlInteraction.Passive),
    DownloadQuality("下载音质", SettingsControlInteraction.Passive),
    DownloadLocation("下载位置", SettingsControlInteraction.Passive),
    ClearCache("清除缓存", SettingsControlInteraction.Passive),
    DefaultMusicService("默认音乐服务", SettingsControlInteraction.Choice),
    ThemeStyle("主题风格", SettingsControlInteraction.Passive),
    ShowProfileBackground("显示个人背景图", SettingsControlInteraction.Toggle),
    PlayerAppearance("播放器外观", SettingsControlInteraction.Choice),
    Language("语言", SettingsControlInteraction.Passive),
    AppNotificationStyle("使用 App 通知栏样式", SettingsControlInteraction.Passive),
    CarBluetoothLyrics("车载蓝牙歌词", SettingsControlInteraction.Toggle),
    DesktopLyrics("桌面歌词", SettingsControlInteraction.Passive),
    LockScreenLyrics("锁屏歌词", SettingsControlInteraction.Toggle),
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
    VersionInformation("版本信息", SettingsControlInteraction.Passive),
    CheckForUpdates("检查更新", SettingsControlInteraction.Navigation),
    Changelog("更新日志", SettingsControlInteraction.Navigation),
    ProjectSource("项目源码（GitHub）", SettingsControlInteraction.Navigation),
    PrivacyPolicy("隐私政策", SettingsControlInteraction.Navigation),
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
    val showProfileBackground: Boolean = true,
    // Compatibility-only until Audio Download exposes an authoritative quality owner.
    // This field is not user-editable or persisted by Settings.
    val downloadQuality: DownloadQualityPreference = DownloadQualityPreference.Standard,
    val pageLyricsFont: LyricFontChoice = LyricFontChoice.FollowDefault,
    val pageLyricsSize: LyricSizeLevel = LyricSizeLevel.Standard,
    val carBluetoothLyrics: Boolean = false,
    val lockScreenLyrics: Boolean = false,
    val playbackQualityPreference: GlobalPlaybackQualityPreference = GlobalPlaybackQualityPreference.Default,
    val defaultMusicServiceBackend: KugouBackend = KugouBackend.STANDARD,
    val playerAppearance: PlayerAppearance = PlayerAppearance.Native,
    // Compatibility field: appearance-renderer availability for the current
    // device class, now including both Pad and Phone Apple implementations.
    val applePadRendererReady: Boolean = false,
    val audioEffectPreset: AudioEffectPreset = AudioEffectPreset.OFF,
    val versionName: String = "1.0.0",
    val checkingForUpdates: Boolean = false,
)

fun SettingsUiState.projectPlayerAppearance(
    appearance: PlayerAppearance,
    available: PlayerAppearanceAvailability = PlayerAppearanceAvailability(),
): SettingsUiState = if (
    playerAppearance == appearance && applePadRendererReady == available.appleRendererReady
) this else copy(
    playerAppearance = appearance,
    applePadRendererReady = available.appleRendererReady,
)

fun SettingsAction.playerAppearanceEditOrNull(
    available: PlayerAppearanceAvailability = PlayerAppearanceAvailability(),
): PlayerAppearance? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.PlayerAppearance }
        ?.let { action -> PlayerAppearance.entries.firstOrNull { it.name == action.optionId } }
        ?.takeIf(available::permits)

internal fun SettingsUiState.projectDefaultMusicService(
    backend: KugouBackend,
): SettingsUiState = if (defaultMusicServiceBackend == backend) this else copy(defaultMusicServiceBackend = backend)

/** The visibility preference is owned by app-local durable storage, not by Settings saveable state. */
fun SettingsUiState.projectProfileBackgroundVisibility(
    visible: Boolean,
): SettingsUiState = if (showProfileBackground == visible) this else copy(showProfileBackground = visible)

fun SettingsAction.profileBackgroundVisibilityEditOrNull(current: Boolean): Boolean? =
    (this as? SettingsAction.Toggle)
        ?.takeIf { it.control == SettingsControl.ShowProfileBackground }
        ?.let { !current }

fun SettingsUiState.projectPlaybackQualityPreference(
    preference: GlobalPlaybackQualityPreference,
): SettingsUiState = if (playbackQualityPreference == preference) this else copy(playbackQualityPreference = preference)

internal fun SettingsUiState.projectPlaybackAudioPreference(
    preference: PlaybackAudioPreference,
): SettingsUiState = if (playWithOtherApps == preference.playWithOtherApps) {
    this
} else {
    copy(playWithOtherApps = preference.playWithOtherApps)
}

internal fun SettingsUiState.projectSystemLyricsPreference(
    preference: SystemLyricsPreference,
): SettingsUiState = if (
    carBluetoothLyrics == preference.carBluetoothLyrics &&
    lockScreenLyrics == preference.lockScreenLyrics
) {
    this
} else {
    copy(
        carBluetoothLyrics = preference.carBluetoothLyrics,
        lockScreenLyrics = preference.lockScreenLyrics,
    )
}

fun SettingsUiState.projectPageLyricsTypography(
    preference: PageLyricsTypographyPreference,
): SettingsUiState = if (pageLyricsTypography == preference) {
    this
} else {
    copy(pageLyricsFont = preference.font, pageLyricsSize = preference.size)
}

fun SettingsAction.globalPlaybackQualityPreferenceEditOrNull(): GlobalPlaybackQualityPreference? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.OnlinePlaybackQuality }
        ?.let { GlobalPlaybackQualityPreference.fromOptionId(it.optionId) }

internal fun SettingsAction.audioEffectPresetEditOrNull(): AudioEffectPreset? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.AudioEffectMode }
        ?.let { AudioEffectPreset.fromId(it.optionId) }

internal fun SettingsAction.defaultMusicServiceBackendEditOrNull(): KugouBackend? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.DefaultMusicService }
        ?.let { action -> KugouBackend.entries.firstOrNull { it.name == action.optionId } }

internal fun SettingsAction.playbackAudioPreferenceEditOrNull(
    current: PlaybackAudioPreference,
): PlaybackAudioPreference? =
    (this as? SettingsAction.Toggle)
        ?.takeIf { it.control == SettingsControl.PlayWithOtherApps }
        ?.let { current.copy(playWithOtherApps = !current.playWithOtherApps) }

internal fun SettingsAction.systemLyricsPreferenceEditOrNull(
    current: SystemLyricsPreference,
): SystemLyricsPreference? = when ((this as? SettingsAction.Toggle)?.control) {
    SettingsControl.CarBluetoothLyrics -> current.copy(carBluetoothLyrics = !current.carBluetoothLyrics)
    SettingsControl.LockScreenLyrics -> current.copy(lockScreenLyrics = !current.lockScreenLyrics)
    else -> null
}

fun SettingsAction.pageLyricsFontEditOrNull(): LyricFontChoice? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.PageLyricsFont }
        ?.let { enumValueOrNull<LyricFontChoice>(it.optionId) }

fun SettingsAction.pageLyricsSizeEditOrNull(): LyricSizeLevel? =
    (this as? SettingsAction.SelectChoice)
        ?.takeIf { it.control == SettingsControl.PageLyricsSize }
        ?.let { enumValueOrNull<LyricSizeLevel>(it.optionId) }

sealed interface SettingsAction {
    data class SelectCategory(val category: SettingsCategory) : SettingsAction
    data class Toggle(val control: SettingsControl) : SettingsAction
    data class SelectChoice(val control: SettingsControl, val optionId: String) : SettingsAction
}

fun updateSettingsState(state: SettingsUiState, action: SettingsAction): SettingsUiState = when (action) {
    is SettingsAction.SelectCategory -> state.copy(selectedCategory = action.category)
    is SettingsAction.Toggle -> state
    is SettingsAction.SelectChoice -> state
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

fun choiceOptionsFor(
    control: SettingsControl,
    available: PlayerAppearanceAvailability = PlayerAppearanceAvailability(),
): List<SettingsChoiceOption> = when (control) {
    SettingsControl.PlayerAppearance -> PlayerAppearance.entries.map { appearance ->
        SettingsChoiceOption(
            id = appearance.name,
            label = appearance.label,
            supportingText = if (appearance == PlayerAppearance.AppleMusic && !available.appleRendererReady) {
                "Apple 风格播放器在当前设备上尚不可用"
            } else if (appearance == PlayerAppearance.AppleMusic) {
                "使用 Apple Music 风格播放器外观"
            } else {
                "当前可用的原生播放器视觉"
            },
            available = available.permits(appearance),
        )
    }
    SettingsControl.DefaultMusicService -> listOf(
        SettingsChoiceOption(KugouBackend.STANDARD.name, "酷狗音乐"),
        SettingsChoiceOption(KugouBackend.LITE.name, "酷狗概念版"),
    )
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
    SettingsControl.AudioEffectMode -> AudioEffectPreset.entries.map { SettingsChoiceOption(it.name, it.label) }
    SettingsControl.PageLyricsFont -> LyricFontChoice.entries.map { SettingsChoiceOption(it.name, it.label) }
    SettingsControl.PageLyricsSize -> LyricSizeLevel.entries.map { SettingsChoiceOption(it.name, it.label) }
    else -> emptyList()
}

fun selectedChoiceId(state: SettingsUiState, control: SettingsControl): String? = when (control) {
    SettingsControl.PlayerAppearance -> state.playerAppearance.name
    SettingsControl.DefaultMusicService -> state.defaultMusicServiceBackend.name
    SettingsControl.OnlinePlaybackQuality -> state.playbackQualityPreference.name
    SettingsControl.AudioEffectMode -> state.audioEffectPreset.name
    SettingsControl.PageLyricsFont -> state.pageLyricsFont.name
    SettingsControl.PageLyricsSize -> state.pageLyricsSize.name
    else -> null
}

fun settingsContentFor(state: SettingsUiState, category: SettingsCategory = state.selectedCategory): SettingsPanelContent =
    when (category) {
        SettingsCategory.Playback -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.PlayWithOtherApps,
                supportingText = "开启后不主动请求音频焦点，可与其它应用同时播放；关闭后播放时请求音频焦点",
                toggleValue = state.playWithOtherApps),
            SettingsRowUiModel(
                SettingsControl.OnlinePlaybackQuality,
                value = state.playbackQualityPreference.label,
                supportingText = "用于后续在线播放源解析请求；实际播放音质以解析结果为准",
            ),
            unavailableRow(SettingsControl.SleepTimer),
        ))
        SettingsCategory.SoundEffects -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.AudioEffectMode, value = state.audioEffectPreset.label),
        ))
        SettingsCategory.DownloadsAndStorage -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(
                SettingsControl.DownloadQuality,
                value = "当前版本暂不支持",
                supportingText = "当前不支持全局下载音质偏好；下载时会从歌曲实际可用音质中选择",
            ),
            SettingsRowUiModel(
                SettingsControl.DownloadLocation,
                value = MANAGED_DOWNLOAD_RELATIVE_PATH.removeSuffix("/"),
                supportingText = "已完成音乐发布到系统媒体库；临时传输数据保留在应用专属存储；当前位置不可更改",
            ),
            unavailableRow(SettingsControl.ClearCache),
        ))
        SettingsCategory.MusicService -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(
                SettingsControl.DefaultMusicService,
                value = when (state.defaultMusicServiceBackend) {
                    KugouBackend.STANDARD -> "酷狗音乐"
                    KugouBackend.LITE -> "酷狗概念版"
                },
                supportingText = "用于后续未绑定的歌曲搜索；不会切换账号、迁移登录状态或改变已有结果",
            ),
        ))
        SettingsCategory.Personalization -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.ThemeStyle, value = "浅色", supportingText = "当前运行时仅支持浅色主题"),
            SettingsRowUiModel(
                SettingsControl.ShowProfileBackground,
                toggleValue = state.showProfileBackground,
            ),
            SettingsRowUiModel(
                SettingsControl.PlayerAppearance,
                value = state.playerAppearance.label,
                supportingText = "切换播放器外观；不会改变正在播放的歌曲或队列",
            ),
            SettingsRowUiModel(SettingsControl.Language, value = "简体中文", supportingText = "当前版本暂不支持切换"),
        ))
        SettingsCategory.LyricsAndSystem -> SettingsPanelContent.Rows(listOf(
            unavailableRow(SettingsControl.AppNotificationStyle),
            SettingsRowUiModel(
                SettingsControl.CarBluetoothLyrics,
                supportingText = "媒体音频当前输出至蓝牙设备时，将实时歌词投射至共享媒体会话标题与副标题（同步影响锁屏、控制中心与车载/蓝牙显示）",
                toggleValue = state.carBluetoothLyrics,
            ),
            unavailableRow(SettingsControl.DesktopLyrics),
            SettingsRowUiModel(
                SettingsControl.LockScreenLyrics,
                supportingText = "播放时将实时歌词投射至共享媒体会话标题与副标题，在锁屏、控制中心媒体卡片及已连接媒体设备显示",
                toggleValue = state.lockScreenLyrics,
            ),
            unavailableRow(SettingsControl.StatusBarLyrics),
            SettingsRowUiModel(SettingsControl.PageLyricsFont, value = state.pageLyricsFont.label),
            SettingsRowUiModel(SettingsControl.PageLyricsSize, value = state.pageLyricsSize.label),
            unavailableRow(SettingsControl.DesktopLyricsFont),
            unavailableRow(SettingsControl.DesktopLyricsSize),
        ))
        SettingsCategory.AccountAndPrivacy -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.AccountBinding),
            unavailableRow(SettingsControl.MessageCenter),
        ))
        SettingsCategory.About -> SettingsPanelContent.Rows(listOf(
            SettingsRowUiModel(SettingsControl.VersionInformation, value = state.versionName),
            SettingsRowUiModel(
                SettingsControl.CheckForUpdates,
                value = if (state.checkingForUpdates) "检查中…" else null,
            ),
            SettingsRowUiModel(SettingsControl.Changelog),
            SettingsRowUiModel(SettingsControl.ProjectSource, value = "GitHub"),
            SettingsRowUiModel(SettingsControl.PrivacyPolicy),
            SettingsRowUiModel(SettingsControl.Disclaimer),
        ))
    }

private fun unavailableRow(control: SettingsControl): SettingsRowUiModel =
    SettingsRowUiModel(control = control, value = "当前版本暂不支持")

private val legacySettingsCategoryOrder = listOf(
    SettingsCategory.Playback,
    SettingsCategory.SoundEffects,
    SettingsCategory.DownloadsAndStorage,
    SettingsCategory.Personalization,
    SettingsCategory.LyricsAndSystem,
    SettingsCategory.AccountAndPrivacy,
    SettingsCategory.About,
)

val SettingsUiStateSaver = listSaver<SettingsUiState, Any>(
    save = { state -> listOf("v2", state.selectedCategory.name) },
    restore = { values ->
        val selectedCategory = when {
            values.size == 1 && values[0] is Int ->
                legacySettingsCategoryOrder.getOrNull(values[0] as Int) ?: SettingsCategory.default
            values.size == 2 && values[0] == "v2" && values[1] is String ->
                (values[1] as String)
                ?.let { name -> SettingsCategory.entries.firstOrNull { it.name == name } }
                ?: SettingsCategory.default
            else -> SettingsCategory.default
        }
        SettingsUiState(
            selectedCategory = selectedCategory,
        )
    },
)
