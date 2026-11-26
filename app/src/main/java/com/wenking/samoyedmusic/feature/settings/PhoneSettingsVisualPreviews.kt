package com.wenking.samoyedmusic.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

/**
 * Preview-only visual fixtures for PHONE_E Settings across 360/393/411dp widths and 1.0/1.3/1.6 font scales,
 * plus Pad regression preview. Uses real SettingsUiState and settingsContentFor truth.
 */
@Preview(name = "Phone E Settings - Playback 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneSettingsPlaybackReferencePreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.Playback),
    )
}

@Preview(name = "Phone E Settings - Audio Deferred 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneSettingsAudioDeferredPreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.SoundEffects),
    )
}

@Preview(name = "Phone E Settings - Personalization 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneSettingsPersonalizationPreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.Personalization),
    )
}

@Preview(name = "Phone E Settings - Narrow 360dp FontScale 1.3", widthDp = 360, heightDp = 800, fontScale = 1.3f, showBackground = true)
@Composable
fun PhoneSettingsNarrowFont13Preview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.DownloadsAndStorage),
    )
}

@Preview(name = "Phone E Settings - Narrow 360dp FontScale 1.6", widthDp = 360, heightDp = 800, fontScale = 1.6f, showBackground = true)
@Composable
fun PhoneSettingsNarrowLargeFontPreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.LyricsAndSystem),
    )
}

@Preview(name = "Phone E Settings - Wide 411dp About", widthDp = 411, heightDp = 915, showBackground = true)
@Composable
fun PhoneSettingsWidePhoneAboutPreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.About),
    )
}

@Preview(name = "Pad Settings - 1280dp Regression", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
fun PadSettingsRegressionPreview() {
    PhoneSettingsPreviewShell(
        state = SettingsUiState(selectedCategory = SettingsCategory.Playback),
    )
}

@Composable
private fun PhoneSettingsPreviewShell(state: SettingsUiState) {
    MaterialTheme {
        SettingsScreen(
            state = state,
            onAction = {},
            onNavigate = {},
            onBack = {},
        )
    }
}
