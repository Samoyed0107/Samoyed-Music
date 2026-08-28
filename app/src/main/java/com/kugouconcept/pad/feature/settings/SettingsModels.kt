package com.kugouconcept.pad.feature.settings

enum class SettingsCategory(val label: String) {
    Playback("播放"),
    SoundEffects("音效"),
    DownloadsAndStorage("下载与存储"),
    Personalization("个性化"),
    LyricsAndSystem("歌词与系统"),
    AccountAndPrivacy("账户与隐私"),
    About("关于"),
    ;

    companion object {
        val frozenOrder: List<SettingsCategory> = entries
        val default: SettingsCategory = Playback
    }
}

enum class SettingsControlInteraction {
    Passive,
    Toggle,
    Choice,
    Action,
}

enum class SettingsControl(
    val title: String,
    val interaction: SettingsControlInteraction,
) {
    PlayWithOtherApps("与其它应用同时播放", SettingsControlInteraction.Toggle),
    SleepTimer("定时关闭", SettingsControlInteraction.Choice),
    DownloadQuality("下载音质", SettingsControlInteraction.Choice),
    DownloadLocation("下载位置", SettingsControlInteraction.Passive),
    ClearCache("清除缓存", SettingsControlInteraction.Action),
    ThemeStyle("主题风格", SettingsControlInteraction.Passive),
    AppNotificationStyle("使用 App 通知栏样式", SettingsControlInteraction.Toggle),
    CarBluetoothLyrics("车载蓝牙歌词", SettingsControlInteraction.Toggle),
    DesktopLyrics("桌面歌词", SettingsControlInteraction.Toggle),
    LockScreenLyrics("锁屏歌词", SettingsControlInteraction.Toggle),
    StatusBarLyrics("状态栏歌词", SettingsControlInteraction.Passive),
    AccountBinding("账号和绑定设置", SettingsControlInteraction.Passive),
    PrivacySettings("隐私设置", SettingsControlInteraction.Passive),
    PermissionExplanation("应用权限说明", SettingsControlInteraction.Passive),
    PersonalInformationCollection("个人信息收集清单", SettingsControlInteraction.Passive),
    ThirdPartySdkSharing("第三方共享及 SDK 清单", SettingsControlInteraction.Passive),
    AboutConcept("关于酷狗概念版", SettingsControlInteraction.Passive),
    VersionInformation("版本信息", SettingsControlInteraction.Passive),
    UserAgreement("用户协议", SettingsControlInteraction.Passive),
    PrivacyPolicy("隐私政策", SettingsControlInteraction.Passive),
}

enum class FakeSleepTimer(val label: String) {
    Off("未开启"),
    ThirtyMinutes("30 分钟后"),
    SixtyMinutes("60 分钟后"),
    ;

    fun next(): FakeSleepTimer = entries[(ordinal + 1) % entries.size]
}

enum class FakeDownloadQuality(val label: String) {
    Standard("标准音质"),
    High("高品质"),
    ;

    fun next(): FakeDownloadQuality = entries[(ordinal + 1) % entries.size]
}

data class SettingsUiState(
    val selectedCategory: SettingsCategory = SettingsCategory.default,
    val playWithOtherApps: Boolean = true,
    val sleepTimer: FakeSleepTimer = FakeSleepTimer.Off,
    val downloadQuality: FakeDownloadQuality = FakeDownloadQuality.Standard,
    val cacheBytes: Long = 128L * 1024L * 1024L,
    val useAppNotificationStyle: Boolean = true,
    val carBluetoothLyrics: Boolean = false,
    val desktopLyrics: Boolean = false,
    val lockScreenLyrics: Boolean = true,
)

sealed interface SettingsAction {
    data class SelectCategory(val category: SettingsCategory) : SettingsAction
    data class ActivateControl(val control: SettingsControl) : SettingsAction
}

fun updateSettingsState(
    state: SettingsUiState,
    action: SettingsAction,
): SettingsUiState = when (action) {
    is SettingsAction.SelectCategory -> state.copy(selectedCategory = action.category)
    is SettingsAction.ActivateControl -> when (action.control) {
        SettingsControl.PlayWithOtherApps -> state.copy(
            playWithOtherApps = !state.playWithOtherApps,
        )

        SettingsControl.SleepTimer -> state.copy(sleepTimer = state.sleepTimer.next())
        SettingsControl.DownloadQuality -> state.copy(
            downloadQuality = state.downloadQuality.next(),
        )

        SettingsControl.ClearCache -> state.copy(cacheBytes = 0L)
        SettingsControl.AppNotificationStyle -> state.copy(
            useAppNotificationStyle = !state.useAppNotificationStyle,
        )

        SettingsControl.CarBluetoothLyrics -> state.copy(
            carBluetoothLyrics = !state.carBluetoothLyrics,
        )

        SettingsControl.DesktopLyrics -> state.copy(desktopLyrics = !state.desktopLyrics)
        SettingsControl.LockScreenLyrics -> state.copy(
            lockScreenLyrics = !state.lockScreenLyrics,
        )

        SettingsControl.DownloadLocation,
        SettingsControl.ThemeStyle,
        SettingsControl.StatusBarLyrics,
        SettingsControl.AccountBinding,
        SettingsControl.PrivacySettings,
        SettingsControl.PermissionExplanation,
        SettingsControl.PersonalInformationCollection,
        SettingsControl.ThirdPartySdkSharing,
        SettingsControl.AboutConcept,
        SettingsControl.VersionInformation,
        SettingsControl.UserAgreement,
        SettingsControl.PrivacyPolicy,
        -> state
    }
}

sealed interface SettingsPanelContent {
    data class Rows(val rows: List<SettingsRowUiModel>) : SettingsPanelContent

    data class Deferred(
        val title: String,
        val message: String,
    ) : SettingsPanelContent
}

data class SettingsRowUiModel(
    val control: SettingsControl,
    val value: String? = null,
    val toggleValue: Boolean? = null,
) {
    val title: String = control.title
    val interaction: SettingsControlInteraction = control.interaction
}

fun settingsContentFor(
    state: SettingsUiState,
    category: SettingsCategory = state.selectedCategory,
): SettingsPanelContent = when (category) {
    SettingsCategory.Playback -> SettingsPanelContent.Rows(
        listOf(
            SettingsRowUiModel(
                SettingsControl.PlayWithOtherApps,
                toggleValue = state.playWithOtherApps,
            ),
            SettingsRowUiModel(SettingsControl.SleepTimer, value = state.sleepTimer.label),
        ),
    )

    SettingsCategory.SoundEffects -> SettingsPanelContent.Deferred(
        title = "音效功能将在后续版本提供",
        message = "当前版本专注基础播放体验",
    )

    SettingsCategory.DownloadsAndStorage -> SettingsPanelContent.Rows(
        listOf(
            SettingsRowUiModel(
                SettingsControl.DownloadQuality,
                value = state.downloadQuality.label,
            ),
            SettingsRowUiModel(
                SettingsControl.DownloadLocation,
                value = "应用专属存储",
            ),
            SettingsRowUiModel(
                SettingsControl.ClearCache,
                value = formatFakeCacheSize(state.cacheBytes),
            ),
        ),
    )

    SettingsCategory.Personalization -> SettingsPanelContent.Rows(
        listOf(SettingsRowUiModel(SettingsControl.ThemeStyle, value = "跟随系统")),
    )

    SettingsCategory.LyricsAndSystem -> SettingsPanelContent.Rows(
        listOf(
            SettingsRowUiModel(
                SettingsControl.AppNotificationStyle,
                toggleValue = state.useAppNotificationStyle,
            ),
            SettingsRowUiModel(
                SettingsControl.CarBluetoothLyrics,
                toggleValue = state.carBluetoothLyrics,
            ),
            SettingsRowUiModel(
                SettingsControl.DesktopLyrics,
                toggleValue = state.desktopLyrics,
            ),
            SettingsRowUiModel(
                SettingsControl.LockScreenLyrics,
                toggleValue = state.lockScreenLyrics,
            ),
            SettingsRowUiModel(
                SettingsControl.StatusBarLyrics,
                value = "后续版本提供",
            ),
        ),
    )

    SettingsCategory.AccountAndPrivacy -> SettingsPanelContent.Rows(
        listOf(
            SettingsRowUiModel(SettingsControl.AccountBinding),
            SettingsRowUiModel(SettingsControl.PrivacySettings),
            SettingsRowUiModel(SettingsControl.PermissionExplanation),
            SettingsRowUiModel(SettingsControl.PersonalInformationCollection),
            SettingsRowUiModel(SettingsControl.ThirdPartySdkSharing),
        ),
    )

    SettingsCategory.About -> SettingsPanelContent.Rows(
        listOf(
            SettingsRowUiModel(SettingsControl.AboutConcept),
            SettingsRowUiModel(SettingsControl.VersionInformation),
            SettingsRowUiModel(SettingsControl.UserAgreement),
            SettingsRowUiModel(SettingsControl.PrivacyPolicy),
        ),
    )
}

internal fun formatFakeCacheSize(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes % (1024L * 1024L) == 0L -> "${bytes / (1024L * 1024L)} MB"
    else -> "$bytes B"
}
