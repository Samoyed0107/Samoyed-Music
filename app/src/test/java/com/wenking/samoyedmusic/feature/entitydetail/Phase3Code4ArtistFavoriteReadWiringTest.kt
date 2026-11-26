package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowFailure
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwnerState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowRelationState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowTarget
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3Code4ArtistFavoriteReadWiringTest {
    private val target = requireNotNull(
        ArtistFollowTarget.from(
            RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Artist,
                "3520",
            ),
        ),
    )

    @Test
    fun realArtistRelationMapsToTruthfulFavoritePresentation() {
        assertEquals(
            ArtistFavoriteReadPresentation.Followed,
            artistFavoriteReadPresentation(
                hasReadAuthority = true,
                target = target,
                ownerState = ArtistFollowOwnerState.Relation(target, ArtistFollowRelationState.Followed),
            ),
        )
        assertEquals(
            ArtistFavoriteReadPresentation.NotFollowed,
            artistFavoriteReadPresentation(
                hasReadAuthority = true,
                target = target,
                ownerState = ArtistFollowOwnerState.Relation(target, ArtistFollowRelationState.NotFollowed),
            ),
        )
    }

    @Test
    fun unknownLoadingAndUnavailableNeverCollapseToNotFollowed() {
        assertEquals(
            ArtistFavoriteReadPresentation.Loading,
            artistFavoriteReadPresentation(true, target, ArtistFollowOwnerState.Idle),
        )
        assertEquals(
            ArtistFavoriteReadPresentation.Unknown,
            artistFavoriteReadPresentation(
                true,
                target,
                ArtistFollowOwnerState.Failed(target, ArtistFollowFailure.UnknownPreRead),
            ),
        )
        assertEquals(
            ArtistFavoriteReadPresentation.Unavailable,
            artistFavoriteReadPresentation(false, target, ArtistFollowOwnerState.Idle),
        )
    }

    @Test
    fun productionRemoteArtistRouteUsesRealOwnerAndOneTapWithoutDebugConfirmationGate() {
        val nav = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()
        val remoteStart = nav.indexOf(
            "is ArtistDetailRouteSource.Remote -> RemoteArtistDetailDestination(",
        )
        val deferredStart = nav.indexOf(
            "is ArtistDetailRouteSource.DeferredFake -> ArtistDetailScreen(",
            startIndex = remoteStart,
        )
        assertTrue(remoteStart >= 0)
        assertTrue(deferredStart > remoteStart)
        val remoteRoute = nav.substring(remoteStart, deferredStart)
        assertTrue(remoteRoute.contains("favoriteOwner = artistFollowOwner"))
        assertTrue(remoteRoute.contains("favoriteContext = artistFollowContext"))
        assertFalse(remoteRoute.contains("favoriteState."))

        val destination = File(
            "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/RemoteArtistDetailDestination.kt",
        ).readText()
        assertTrue(destination.contains("favoriteOwner.refresh(favoriteTarget)"))
        assertFalse(destination.contains("BuildConfig.DEBUG"))
        assertFalse(destination.contains("确认关注歌手"))
        assertFalse(destination.contains("执行真实操作"))
        assertTrue(destination.contains("favoriteOwner?.follow(target)"))
        assertTrue(destination.contains("favoriteOwner?.unfollow(target)"))
        assertTrue(destination.contains("ArtistFavoriteReadPresentation.Unknown"))
        assertTrue(destination.contains("val canInteract = favoriteContext != null"))

        val owner = File(
            "src/main/java/com/wenking/samoyedmusic/feature/account/artist/ArtistFollowOwner.kt",
        ).readText()
        assertFalse(owner.contains("writeRepository = if (com.wenking.samoyedmusic.BuildConfig.DEBUG)"))
        assertTrue(owner.contains("writeRepository = KugouArtistFollowRepository(readRepository, isContextCurrent, backend)"))
        assertTrue(owner.contains("KugouArtistFollowReadRepository(isContextCurrent, backend)"))
        assertTrue(owner.contains("fun productionReadOnlyFactory("))
    }
}
