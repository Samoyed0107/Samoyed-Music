package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.navigation.LocalMediaPermissionRefreshState
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPermissionRecoveryPresentationTest {
    @Test
    fun localRouteOwnsObservablePermissionTruthRefresh() {
        val navigationSource = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()

        assertTrue(navigationSource.contains("LocalMediaPermissionRefreshState"))
        assertTrue(navigationSource.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(navigationSource.contains("mediaPermissionRefreshState.refresh()"))
        assertTrue(navigationSource.contains("val mediaPermissionRefreshGeneration = mediaPermissionRefreshState.generation"))
        assertTrue(navigationSource.contains("remember(context, mediaPermissionRefreshGeneration)"))
        assertTrue(navigationSource.contains("mediaPermissionRefreshState.isGranted()"))
    }

    @Test
    fun missingProjectionStaysStructurallyUnchangedWhilePermissionRefreshClearsBanner() {
        val track = permissionDeniedTrack().copy(
            audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Missing, null),
            availabilityLabel = "文件缺失",
        )

        assertPermissionRefreshClearsBannerWithoutProjectionChange(track, "文件缺失")
    }

    @Test
    fun volumeUnavailableProjectionStaysStructurallyUnchangedWhilePermissionRefreshClearsBanner() {
        val track = permissionDeniedTrack().copy(
            audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Unavailable, null),
            availabilityLabel = "存储卷不可用",
        )

        assertPermissionRefreshClearsBannerWithoutProjectionChange(track, "存储卷不可用")
    }

    @Test
    fun permissionDeniedAuthoritativeMemberShowsOneRuntimePermissionRecoveryBanner() {
        val tracks = listOf(permissionDeniedTrack())

        val presentation = localPermissionRecoveryPresentation(
            tracks = tracks,
            mediaPermissionGranted = false,
            importState = LocalImportUiState.PermissionNotRequested(),
        )

        assertEquals("需要媒体访问权限才能播放本地歌曲", presentation?.message)
        assertEquals("允许访问", presentation?.actionLabel)
        assertEquals(LocalPermissionRecoveryAction.RequestRuntimePermission, presentation?.action)
        assertEquals(tracks, listOf(permissionDeniedTrack()))
    }

    @Test
    fun permanentDenialReusesTheExistingSettingsRecoveryRoute() {
        val presentation = localPermissionRecoveryPresentation(
            tracks = listOf(permissionDeniedTrack()),
            mediaPermissionGranted = false,
            importState = LocalImportUiState.PermissionDenied(
                LocalImportPermissionDenial.Permanent,
            ),
        )

        assertEquals(LocalPermissionRecoveryAction.OpenSettings, presentation?.action)
        assertEquals("允许访问", presentation?.actionLabel)
    }

    @Test
    fun missingMemberUsesGlobalPermissionTruthWithoutChangingRowLabel() {
        val missingTrack = permissionDeniedTrack().copy(
            audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Missing, null),
            availabilityLabel = "文件缺失",
        )

        assertNull(
            localPermissionRecoveryPresentation(
                tracks = listOf(missingTrack),
                mediaPermissionGranted = true,
                importState = LocalImportUiState.FolderScope(FolderPolicy.Default),
            ),
        )
        assertTrue(
            localPermissionRecoveryPresentation(
                tracks = listOf(missingTrack),
                mediaPermissionGranted = false,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Temporary),
            ) != null,
        )
        assertEquals("文件缺失", missingTrack.availabilityLabel)
    }

    @Test
    fun volumeUnavailableMemberUsesGlobalPermissionTruthWithoutChangingRowLabel() {
        val unavailableTrack = permissionDeniedTrack().copy(
            availabilityLabel = "存储卷不可用",
        )

        assertNull(
            localPermissionRecoveryPresentation(
                tracks = listOf(unavailableTrack),
                mediaPermissionGranted = true,
                importState = LocalImportUiState.FolderScope(FolderPolicy.Default),
            ),
        )
        assertTrue(
            localPermissionRecoveryPresentation(
                tracks = listOf(unavailableTrack),
                mediaPermissionGranted = false,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Temporary),
            ) != null,
        )
        assertEquals("存储卷不可用", unavailableTrack.availabilityLabel)
    }

    @Test
    fun availableMemberUsesGlobalPermissionTruth() {
        val grantedTrack = permissionDeniedTrack().copy(
            audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Available, null),
            isPlayable = true,
            availabilityLabel = null,
        )
        val deniedTrack = grantedTrack.copy(
            isPlayable = false,
            availabilityLabel = LOCAL_MEDIA_PERMISSION_REQUIRED_LABEL,
        )

        assertNull(
            localPermissionRecoveryPresentation(
                tracks = listOf(grantedTrack),
                mediaPermissionGranted = true,
                importState = LocalImportUiState.FolderScope(FolderPolicy.Default),
            ),
        )
        assertTrue(
            localPermissionRecoveryPresentation(
                tracks = listOf(deniedTrack),
                mediaPermissionGranted = false,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Temporary),
            ) != null,
        )
        assertEquals(LOCAL_MEDIA_PERMISSION_REQUIRED_LABEL, deniedTrack.availabilityLabel)
    }

    @Test
    fun permissionDeniedWithoutAuthoritativeMembershipDoesNotShowRecovery() {
        assertNull(
            localPermissionRecoveryPresentation(
                tracks = emptyList(),
                mediaPermissionGranted = false,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Temporary),
            ),
        )
    }

    @Test
    fun nonAuthoritativeStaleRowCannotManufacturePermissionRecovery() {
        val stale = permissionDeniedTrack().copy(membershipAuthoritative = false)

        assertNull(
            localPermissionRecoveryPresentation(
                tracks = listOf(stale),
                mediaPermissionGranted = false,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Temporary),
            ),
        )
    }

    @Test
    fun grantedPermissionSuppressesStalePermissionLabel() {
        assertNull(
            localPermissionRecoveryPresentation(
                tracks = listOf(permissionDeniedTrack()),
                mediaPermissionGranted = true,
                importState = LocalImportUiState.PermissionDenied(LocalImportPermissionDenial.Permanent),
            ),
        )
    }

    @Test
    fun permissionRecoveryDoesNotChangeAuthoritativeMembershipOrRemoveLocalEligibility() {
        val track = permissionDeniedTrack()
        val library = Stage1ExternalLocalLibraryState(listOf(track))
        val before = library.externalTracks

        val presentation = localPermissionRecoveryPresentation(
            tracks = before,
            mediaPermissionGranted = false,
            importState = LocalImportUiState.PermissionNotRequested(),
        )

        assertTrue(presentation != null)
        assertEquals(before, library.externalTracks)
        assertTrue(library.findAuthoritativeExternalTrack(track.id) != null)
        assertFalse(track.isPlayable)
    }

    private fun assertPermissionRefreshClearsBannerWithoutProjectionChange(
        track: LocalExternalTrack,
        expectedRowLabel: String,
    ) {
        var androidPermissionGranted = false
        var permissionQueryCount = 0
        val refreshState = LocalMediaPermissionRefreshState {
            permissionQueryCount += 1
            androidPermissionGranted
        }
        val observer = SnapshotStateObserver { command -> command() }
        val observationScope = Any()
        var invalidations = 0
        var presentation: LocalPermissionRecoveryPresentation? = null

        fun observePresentation() {
            observer.observeReads(observationScope, { invalidations += 1 }) {
                refreshState.generation
                presentation = localPermissionRecoveryPresentation(
                    tracks = listOf(track),
                    mediaPermissionGranted = refreshState.isGranted(),
                    importState = LocalImportUiState.FolderScope(FolderPolicy.Default),
                )
            }
        }

        observer.start()
        try {
            observePresentation()
            assertNotNull(presentation)
            assertEquals(1, permissionQueryCount)

            androidPermissionGranted = true
            Snapshot.sendApplyNotifications()
            assertEquals(0, invalidations)
            assertNotNull(presentation)

            refreshState.refresh()
            Snapshot.sendApplyNotifications()
            assertTrue(invalidations > 0)

            observePresentation()
            assertNull(presentation)
            assertEquals(2, permissionQueryCount)
            assertEquals(expectedRowLabel, track.availabilityLabel)
            assertTrue(track.membershipAuthoritative)
        } finally {
            observer.stop()
        }
    }

    private fun permissionDeniedTrack() = LocalExternalTrack(
        id = "local_mediastore_v1:permission-denied",
        title = "Permission denied member",
        artist = "Artist",
        album = "Album",
        durationMs = 120_000L,
        quality = AudioQuality.Standard,
        artworkStyle = LocalArtworkStyle.Missing,
        format = "audio/mpeg",
        fileSizeLabel = null,
        addedTimeLabel = "已导入",
        localLocation = "content://media/external_primary/audio/media/1",
        audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Unavailable, null),
        mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 1L),
        membershipAuthoritative = true,
        isPlayable = false,
        availabilityLabel = LOCAL_MEDIA_PERMISSION_REQUIRED_LABEL,
    )
}
