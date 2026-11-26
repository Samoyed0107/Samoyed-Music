package com.wenking.samoyedmusic.feature.comments

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentsC4PlayerIntegrationTest {
    @Test
    fun standardAndImmersivePlayersShareCommentsEntry() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt").readText()

        assertTrue(standard.contains("commentsEnabled: Boolean"))
        assertTrue(standard.contains("onComments: () -> Unit"))
        assertTrue(immersive.contains("commentsEnabled: Boolean"))
        assertTrue(immersive.contains("onComments: () -> Unit"))
        assertTrue(nav.contains("resolveCommentsTarget("))
        assertTrue(nav.contains("downloadLibrary::commentIdentityForManagedPlayback"))
        assertTrue(nav.contains("onComments = onPlayerComments"))
    }

    @Test
    fun commentsUsesRightSidePaneAndHasNoWriteControls() {
        val surface = File("src/main/java/com/wenking/samoyedmusic/feature/comments/PlayerCommentsSurface.kt").readText()
        assertTrue(surface.contains("BoxWithConstraints"))
        assertTrue(surface.contains("Alignment.CenterEnd"))
        assertTrue(surface.contains("KcpGlassSurface"))
        assertTrue(surface.contains("maxWidth * 0.38f"))
        assertFalse(surface.contains("ModalBottomSheet"))
        listOf("onPostComment", "onDeleteComment", "onLikeComment", "onReplyComment", "TextField(").forEach {
            assertFalse(surface.contains(it))
        }
    }

    @Test
    fun rootOwnsMutuallyExclusiveQueueAndCommentsPane() {
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        assertTrue(app.contains("internal enum class PlayerSidePane { None, Queue, Comments }"))
        assertTrue(app.contains("playerSidePaneBackAction(playerSidePane, commentsFloorOpen)"))
        assertTrue(app.contains("playerSidePane = PlayerSidePane.Queue"))
        assertTrue(app.contains("playerSidePane = PlayerSidePane.Comments"))
        assertTrue(app.contains("isOpen = playerSidePane == PlayerSidePane.Queue"))
        assertTrue(app.contains("enabled = playerSidePane != PlayerSidePane.None"))
        assertFalse(app.contains("var isQueueOpen by"))
    }

    @Test
    fun commentsCurrentnessUsesOccurrenceQualifiedTarget() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val owner = File("src/main/java/com/wenking/samoyedmusic/feature/comments/PlayerCommentsStateOwner.kt").readText()
        assertTrue(nav.contains("playerCommentsOwner.state.target == playerCommentsTarget"))
        assertTrue(owner.contains("target == targetSnapshot"))
        assertTrue(owner.contains("CommentsTarget"))
        assertFalse(nav.contains("playerCommentsOwner.state.songId"))
    }
}
