package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState

/**
 * Visual-only preview fixtures and phone-specific visual wrappers for PHONE_A My Screen.
 * Demonstrates the 2x2 grid, compact header, identity banner, and bottom MiniPlayer clearance.
 */
@Preview(name = "Phone A My - Reference 393dp", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneMyScreenReferencePreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FAFC)),
        ) {
            val summary = MyMusicSummaryProjection(
                favoriteSongCount = 128,
                recentSongCount = 246,
                localTrackCount = 86,
                cloudUploadedCount = 42,
            )
            LibraryScreen(
                sessionState = AccountSessionState.LoggedIn,
                accountIdentity = AccountIdentity(
                    provider = AccountProvider.KUGOU,
                    nativeUserId = "88992211",
                ),
                musicSummary = summary,
            )
        }
    }
}

@Preview(name = "Phone A My - Narrow 360dp FontScale 1.6", widthDp = 360, heightDp = 800, fontScale = 1.6f, showBackground = true)
@Composable
fun PhoneMyScreenNarrowLargeFontPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8FAFC)),
        ) {
            val summary = MyMusicSummaryProjection(
                favoriteSongCount = 128,
                recentSongCount = 246,
                localTrackCount = 86,
                cloudUploadedCount = 42,
            )
            LibraryScreen(
                sessionState = AccountSessionState.LoggedIn,
                accountIdentity = AccountIdentity(
                    provider = AccountProvider.KUGOU,
                    nativeUserId = "88992211",
                ),
                musicSummary = summary,
            )
        }
    }
}

@Preview(name = "Phone A 2x2 Music Entries Grid", widthDp = 361, heightDp = 220, showBackground = true)
@Composable
fun PhoneMy2x2GridPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .width(361.dp)
                .padding(8.dp),
        ) {
            val summary = MyMusicSummaryProjection(
                favoriteSongCount = 128,
                recentSongCount = 246,
                localTrackCount = 86,
                cloudUploadedCount = 42,
            )
            MyMusicEntries(
                entries = summary.entries,
                onEntryClick = {},
            )
        }
    }
}
