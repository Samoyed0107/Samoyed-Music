package com.wenking.samoyedmusic.feature.comments

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCommentsAvatarPresentationTest {
    @Test
    fun realAvatarUrl_isNormalizedAndPresentedAsProviderRemoteImage() {
        assertEquals(
            PlayerCommentAvatarPresentation.Remote("https://img.example/avatar.jpg"),
            playerCommentAvatarPresentation("  https://img.example/avatar.jpg  ", loadFailed = false),
        )
    }

    @Test
    fun missingOrBlankAvatar_usesTruthfulLocalPlaceholder() {
        listOf<String?>(null, "", "   ").forEach { avatarUrl ->
            assertEquals(
                PlayerCommentAvatarPresentation.Placeholder,
                playerCommentAvatarPresentation(avatarUrl, loadFailed = false),
            )
        }
    }

    @Test
    fun providerAvatarLoadError_degradesToSameLocalPlaceholder() {
        assertEquals(
            PlayerCommentAvatarPresentation.Placeholder,
            playerCommentAvatarPresentation("https://img.example/avatar.jpg", loadFailed = true),
        )
    }

    @Test
    fun composableActuallyConsumesAvatarPresentationAndKeepsCommentCopyVisible() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/comments/PlayerCommentsSurface.kt").readText()
        val avatarPresentationInvocation = Regex(
            """playerCommentAvatarPresentation\s*\(\s*author\.avatarUrl\s*,\s*avatarLoadFailed\s*,?\s*\)""",
        )

        assertTrue(source.contains("PlayerCommentAvatar(comment.author)"))
        assertTrue(avatarPresentationInvocation.containsMatchIn(source))
        assertTrue(source.contains("model = presentation.url"))
        assertTrue(source.contains("onError = { avatarLoadFailed = true }"))
        assertTrue(source.contains("PlayerCommentAvatarPresentation.Placeholder"))
        // Visual styling may add fontWeight/padding; the provider-backed
        // author and body must still be displayed without fake replacements.
        assertTrue(source.contains("Text(comment.author.displayName ?: \"Anonymous\""))
        assertTrue(source.contains("comment.body?.let { Text(it,"))
    }

    @Test
    fun avatarPresentationIntroducesNoProfileOrSecondNetworkOwner() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/comments/PlayerCommentsSurface.kt").readText()

        assertFalse(source.contains("Profile"))
        assertFalse(source.contains("Repository"))
        assertFalse(source.contains("Http"))
        assertFalse(source.contains("Kugou"))
    }
}
