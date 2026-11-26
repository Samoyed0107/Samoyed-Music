package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilePadIntegrationContractTest {
    @Test
    fun registrationDateKeepsOnlyConfirmedCalendarRepresentations() {
        assertEquals("2020-01-01", profileRegistrationDateOrNull("2020-01-01"))
        assertEquals("2021", profileRegistrationDateOrNull("2021"))
        assertNull(profileRegistrationDateOrNull("1690000000")) // unverified seconds unit
        assertNull(profileRegistrationDateOrNull("1690000000000")) // unverified millis unit
        assertNull(profileRegistrationDateOrNull("2021-02-29"))
        assertNull(profileRegistrationDateOrNull("2023-09-31"))
        assertNull(profileRegistrationDateOrNull("fake"))
        assertNull(profileRegistrationDateOrNull(""))
        assertNull(profileRegistrationDateOrNull(null))
    }

    @Test
    fun profileFavoriteCardReusesVerifiedAccountStateAndCanonicalFavoritesRoute() {
        val nav = source("core/navigation/KcpNavHost.kt")
        val profile = source("feature/profile/ProfileScreen.kt")
        val music = source("feature/profile/ProfilePadMusicVisuals.kt")
        val profileRoute = nav.substringAfter("composable(AppDestination.Profile.route) {")
            .substringBefore("composable(AppDestination.ListeningRank.route)")
        assertTrue(profileRoute.contains("profileFavoriteScopeMatches("))
        assertTrue(profileRoute.contains("accountLibraryContent?.sessionGeneration"))
        assertTrue(profileRoute.contains("selectedAuthContext?.sessionGeneration"))
        assertTrue(profileRoute.contains("myMusicSummary.favoriteSongCount"))
        assertTrue(profileRoute.contains("myFavoriteArtworks.filterNotNull().filter(String::isNotBlank).take(3)"))
        assertTrue(profileRoute.contains("onFavoriteSongsClick = {"))
        assertTrue(profileRoute.contains("navController.navigate(AppDestination.Favorites.route)"))
        assertTrue(profile.contains("favoriteCount = favoriteCount,"))
        assertTrue(music.contains("if (favoriteCount != null)"))
        assertFalse(profileRoute.contains("Stage1ProfileData"))
        assertFalse(profileRoute.contains("FakeMyData"))
    }

    @Test
    fun favoriteScopeRequiresBothSameAccountAndSameSessionGeneration() {
        val alice = AccountIdentity(AccountProvider.KUGOU, "1001")
        val bob = AccountIdentity(AccountProvider.KUGOU, "1002")
        val sessionA = SessionGeneration(1)
        val sessionB = SessionGeneration(2)
        assertTrue(profileFavoriteScopeMatches(alice, sessionA, alice, sessionA))
        assertFalse(profileFavoriteScopeMatches(alice, sessionA, bob, sessionA))
        assertFalse(profileFavoriteScopeMatches(alice, sessionA, alice, sessionB))
        assertFalse(profileFavoriteScopeMatches(null, sessionA, null, sessionA))
        assertFalse(profileFavoriteScopeMatches(alice, null, alice, null))
        assertFalse(profileFavoriteScopeMatches(alice, sessionA, null, sessionA))
    }

    @Test
    fun profileHeroRespectsExistingSettingsVisibilityAndReusesG03Pill() {
        val screen = source("feature/profile/ProfileScreen.kt")
        assertTrue(screen.contains("PadLibrarySegmentedControl("))
        assertTrue(screen.contains("if (showProfileBackground) {\n                ProfileBackgroundLayer("))
        assertFalse(screen.contains("LibraryCategoryTabs(\n"))
    }

    private fun source(path: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$path")
            .readText()
            .replace("\r\n", "\n")
}
