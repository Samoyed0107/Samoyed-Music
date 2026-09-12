package com.wenking.samoyedmusic.feature.entitydetail

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDetailRemoteIntegrationContractTest {
    @Test
    fun remoteRouteUsesA6Destination_withoutFakeFallback_andPlayAllUsesPublishedCompleteList() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/entitydetail/AlbumDetailScreen.kt").readText()
        val destination = File("src/main/java/com/wenking/samoyedmusic/feature/entitydetail/RemoteAlbumDetailDestination.kt").readText()

        assertTrue(nav.contains("resolveAlbumDetailRouteSource(albumId)"))
        assertTrue(nav.contains("is AlbumDetailRouteSource.Remote -> RemoteAlbumDetailDestination("))
        assertFalse(destination.contains("FakeEntityDetailCatalog.album"))
        assertTrue(screen.contains("onPlayQueue(detail.songs, 0)"))
        assertTrue(screen.contains("remoteAlbumCollectionCapabilities()"))
    }
}
