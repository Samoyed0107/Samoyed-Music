package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.TopLevelNavigation
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState

/**
 * Visual-only preview fixtures for PHONE_A My Screen across 360/393/411dp and fontScale 1.0/1.3/1.6.
 */
@Preview(name = "Phone A My - Reference 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneMyScreenReferencePreview() {
    PhoneMyPreviewShell()
}

@Preview(name = "Phone A My - Narrow 360dp FontScale 1.3", widthDp = 360, heightDp = 800, fontScale = 1.3f, showBackground = true)
@Composable
fun PhoneMyScreenNarrowFont13Preview() {
    PhoneMyPreviewShell()
}

@Preview(name = "Phone A My - Narrow 360dp FontScale 1.6", widthDp = 360, heightDp = 800, fontScale = 1.6f, showBackground = true)
@Composable
fun PhoneMyScreenNarrowLargeFontPreview() {
    PhoneMyPreviewShell()
}

@Preview(name = "Phone A My - Wide Phone 411dp", widthDp = 411, heightDp = 915, showBackground = true)
@Composable
fun PhoneMyScreenWidePhonePreview() {
    PhoneMyPreviewShell()
}

@Preview(name = "Phone A 2x2 Music Entries Grid", widthDp = 361, heightDp = 220, showBackground = true)
@Composable
fun PhoneMy2x2GridPreview() {
    MaterialTheme {
        Column(
            modifier = Modifier
                .width(361.dp)
                .padding(8.dp),
        ) {
            val summary = previewMySummary()
            MyMusicEntries(
                entries = summary.entries,
                onEntryClick = {},
            )
        }
    }
}

@Composable
private fun PhoneMyPreviewShell() {
    MaterialTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FCFF)),
        ) {
            TopLevelNavigation(
                currentDestination = AppDestination.Library,
                onDestinationSelected = {},
                onSearch = {},
                onRecognition = {},
                onSettings = {},
            )
            LibraryScreen(
                sessionState = AccountSessionState.LoggedIn,
                accountIdentity = AccountIdentity(
                    provider = AccountProvider.KUGOU,
                    nativeUserId = "88992211",
                ),
                musicSummary = previewMySummary(),
                ownedPlaylists = previewOwnedPlaylists(),
                savedPlaylists = previewSavedPlaylists(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun previewMySummary(): MyMusicSummaryProjection = MyMusicSummaryProjection(
    favoriteSongCount = 128,
    recentSongCount = 246,
    localTrackCount = 86,
    cloudUploadedCount = 42,
)

private fun previewOwnedPlaylists(): List<PlaylistSummary> = listOf(
    PlaylistSummary(
        id = "favorite-moments",
        title = "我喜欢的音乐",
        songCount = 120,
        description = "云深听雨喜好",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.OwnedWritable,
    ),
    PlaylistSummary(
        id = "night-cycle",
        title = "夜晚旅行",
        songCount = 56,
        description = "夜深人静的陪伴",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.OwnedWritable,
    ),
    PlaylistSummary(
        id = "on-the-way",
        title = "通勤路上",
        songCount = 42,
        description = "轻松出行",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.OwnedWritable,
    ),
    PlaylistSummary(
        id = "focus-study",
        title = "安静学习",
        songCount = 67,
        description = "专注提升",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.OwnedWritable,
    ),
)

private fun previewSavedPlaylists(): List<PlaylistSummary> = listOf(
    PlaylistSummary(
        id = "light-music",
        title = "轻音乐放松站",
        songCount = 58,
        description = "舒缓治愈",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.ReadOnly,
    ),
    PlaylistSummary(
        id = "chinese-romance",
        title = "纯音乐疗愈馆",
        songCount = 41,
        description = "净化心灵",
        origin = PlaylistOrigin.PersonalLibrary,
        writeOwnership = PlaylistWriteOwnership.ReadOnly,
    ),
)
