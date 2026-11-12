package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.profile.provider.ProfileState

// =========================================================================
// PREVIEW-ONLY VISUAL FIXTURES — NOT PRODUCTION RUNTIME DATA
// =========================================================================

private val PreviewAccountIdentity = AccountIdentity(
    provider = AccountProvider.KUGOU,
    nativeUserId = "1967952318",
)

private val PreviewProfileState = ProfileState.Content(
    snapshot = ProfileProviderSnapshot(
        accountIdentity = PreviewAccountIdentity,
        nickname = "哈哈哈哈哈哈哈哈",
        avatarUrl = null,
        backgroundUrl = null,
        staticBackgroundUrl = null,
    ),
    sessionGeneration = SessionGeneration(1),
)

@Preview(name = "ProfilePad_Hero_MusicTab_Preview", widthDp = 1024, heightDp = 640, showBackground = true)
@Composable
private fun ProfilePadHeroMusicTabPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(KcpSpacing.lg),
        ) {
            ProfileScreen(
                sessionState = AccountSessionState.LoggedIn,
                accountIdentity = PreviewAccountIdentity,
                profileState = PreviewProfileState,
                listeningRankState = ListeningRankState.Idle,
                publicPlaylists = null,
                capabilityAccess = MyCapabilityAccess.Available,
                onBack = {},
                onLoginRequested = {},
                onListeningRankClick = {},
                onPlaylistClick = {},
                showProfileBackground = true,
            )
        }
    }
}

@Preview(name = "ProfilePad_Hero_BackgroundOff_Preview", widthDp = 1024, heightDp = 640, showBackground = true)
@Composable
private fun ProfilePadHeroBackgroundOffPreview() {
    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(KcpSpacing.lg),
        ) {
            ProfileScreen(
                sessionState = AccountSessionState.LoggedIn,
                accountIdentity = PreviewAccountIdentity,
                profileState = PreviewProfileState,
                listeningRankState = ListeningRankState.Idle,
                publicPlaylists = null,
                capabilityAccess = MyCapabilityAccess.Available,
                onBack = {},
                onLoginRequested = {},
                onListeningRankClick = {},
                onPlaylistClick = {},
                showProfileBackground = false,
            )
        }
    }
}
