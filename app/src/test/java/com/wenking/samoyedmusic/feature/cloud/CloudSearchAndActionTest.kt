package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.MyCapability
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.resolveMyCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalAudioAssetCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSearchAndActionTest {
    @Test
    fun cloudUsesExistingAccountGateRatherThanTreatingLoggedOutAsError() {
        val loggedOut = resolveMyCapability(AccountSessionState.LoggedOut, MyCapability.PrivateMusicCloud)
        val loggedIn = resolveMyCapability(AccountSessionState.LoggedIn, MyCapability.PrivateMusicCloud)

        assertTrue(loggedOut is MyCapabilityAccess.LoginRequired)
        assertEquals(MyCapabilityAccess.Available, loggedIn)
        assertTrue(CloudContentPresentation.Error != CloudContentPresentation.Loading)
    }

    @Test
    fun dedicatedSearchScopesNeverLeakLocalCandidateStatusIntoUploadedResults() {
        val uploaded = song("uploaded", "Shared title")
        val local = local("local", "Shared title", LocalBackingFileAvailability.Missing)
        val state = Stage1CloudLibraryState(
            listOf(CloudSongMembership("cloud-seed:uploaded", uploaded, null)),
        )

        val cloudResults = cloudSearchResults("Shared", CloudSearchScope.UploadedCloud, state, listOf(local))
        val localResults = cloudSearchResults("Shared", CloudSearchScope.LocalBackupCandidates, state, listOf(local))

        assertEquals(listOf(uploaded.id), cloudResults.map { it.song.id })
        assertTrue(cloudResults.all { it.isUploadedCloudResult && it.candidateStatus == null })
        assertEquals(listOf(local.asPlaybackSong().id), localResults.map { it.song.id })
        assertEquals(CloudUploadCandidateStatus.MissingFile, localResults.single().candidateStatus)
        assertFalse(localResults.single().isUploadedCloudResult)
    }

    @Test
    fun cloudActionsStaySafeAndReuseSharedMultiTargetEntryWhileDownloadToLocalIsDisabled() {
        val request = cloudSongActionRequest(song("cloud-song", "Cloud song"))
        val actions = songActionsFor(request, isFavorite = false)
        val downloadToLocal = actions.single { it.id == SongActionId.DownloadToLocal }

        assertEquals(SongActionContext.CloudLibrary, request.context)
        assertTrue(actions.any { it.id == SongActionId.PlayNext })
        assertTrue(actions.any { it.id == SongActionId.Favorite })
        assertTrue(actions.any { it.id == SongActionId.AddToPlaylist })
        assertTrue(actions.any { it.id == SongActionId.Share })
        assertTrue(actions.any { it.id == SongActionId.SongInfo })
        assertFalse(downloadToLocal.enabled)
        assertEquals("下载到本地", downloadToLocal.label)
        assertEquals("当前版本暂不支持", downloadToLocal.supportingText)
        assertNull(request.sourceRemoval)
    }

    private fun local(id: String, title: String, availability: LocalBackingFileAvailability) = LocalExternalTrack(
        id = id,
        title = title,
        artist = "Local Artist",
        album = "Local Album",
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        artworkStyle = LocalArtworkStyle.Missing,
        format = "MP3",
        fileSizeLabel = "",
        addedTimeLabel = "Today",
        localLocation = "Music/$id.mp3",
        audioAssetCapability = LocalAudioAssetCapability(availability, null),
    )

    private fun song(id: String, title: String) = Song(
        id = id,
        hash = "hash-$id",
        title = title,
        artist = "Cloud Artist",
        album = "Cloud Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
    )
}
