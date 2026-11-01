package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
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
    fun cloudSearchUsesOnlyProviderBackedMetadataAndPreservesIdentitylessRows() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "u")
        val canonical = song("uploaded", "Shared title").copy(
            artist = "CANONICAL_ARTIST_SEARCH_SENTINEL",
            album = "CANONICAL_ALBUM_SEARCH_SENTINEL",
            providerAlbumAudioId = "98765432123456789",
        )
        val identityless = CloudProviderItem(
            membershipId = CloudMembershipId(identity, "kv-file"),
            canonicalSong = null,
            providerHash = "SHOULD-NOT-BE-SEARCHED",
            providerStandardHash = "STANDARD_HASH_NOT_SEARCHABLE_SENTINEL",
            audioId = "12345",
            albumAudioId = "98765432123456789",
            rawFlag = "Shared raw flag",
            sizeBytes = null,
            fileName = "Shared recording.m4a",
            providerTitle = "Provider title",
            providerArtist = "Provider artist",
            providerAlbum = "Provider album",
            providerDurationMs = 215_000L,
            providerBitrateRaw = "INTERNAL-BITRATE",
        )
        val canonicalItem = identityless.copy(
            membershipId = CloudMembershipId(identity, "kv-song"),
            canonicalSong = canonical,
            providerHash = null,
            audioId = null,
            rawFlag = null,
            fileName = null,
            providerTitle = null,
            providerArtist = null,
            providerAlbum = null,
            providerDurationMs = null,
            providerBitrateRaw = null,
        )
        val state = CloudReadState.Content(
            CloudReadSnapshot(identity, SessionGeneration(2), 2, listOf(identityless, canonicalItem)),
        )

        assertEquals(listOf("kv-file", "kv-song"), cloudReadSearchResults("Shared", state).map { it.membershipId.providerKvId })
        assertEquals(listOf("kv-file"), cloudReadSearchResults("Provider title", state).map { it.membershipId.providerKvId })
        assertEquals(listOf("kv-file"), cloudReadSearchResults("Provider artist", state).map { it.membershipId.providerKvId })
        assertEquals(listOf("kv-file"), cloudReadSearchResults("Provider album", state).map { it.membershipId.providerKvId })
        assertEquals(listOf("kv-song"), cloudReadSearchResults("CANONICAL_ARTIST_SEARCH_SENTINEL", state).map { it.membershipId.providerKvId })
        assertEquals(listOf("kv-song"), cloudReadSearchResults("CANONICAL_ALBUM_SEARCH_SENTINEL", state).map { it.membershipId.providerKvId })
        assertTrue(cloudReadSearchResults("SHOULD-NOT-BE-SEARCHED", state).isEmpty())
        assertTrue(cloudReadSearchResults("STANDARD_HASH_NOT_SEARCHABLE_SENTINEL", state).isEmpty())
        assertTrue(cloudReadSearchResults("12345", state).isEmpty())
        assertTrue(cloudReadSearchResults("98765432123456789", state).isEmpty())
        assertTrue(cloudReadSearchResults("raw flag", state).isEmpty())
        assertTrue(cloudReadSearchResults("INTERNAL-BITRATE", state).isEmpty())
        assertTrue(cloudReadSearchResults("kv-file", state).isEmpty())
    }

    @Test
    fun identitylessMembershipUsesProviderPresentationMetadata() {
        val item = identitylessPresentationItem()

        assertEquals("Provider title", cloudProviderDisplayName(item))
        assertEquals("Provider artist", cloudProviderDisplayArtist(item))
        assertEquals("Provider album", cloudProviderDisplayAlbum(item))
        assertEquals(215_000L, cloudProviderDisplayDurationMs(item))
        assertEquals("3:35", cloudProviderDurationLabel(item))
    }

    @Test
    fun unknownDurationRendersTruthfulUnknownRatherThanBlankOrZero() {
        assertEquals("--:--", cloudProviderDurationLabel(identitylessPresentationItem().copy(providerDurationMs = null)))
    }

    @Test
    fun providerTitlePrecedesFilenameFallback() {
        val item = identitylessPresentationItem()
        assertEquals("Provider title", cloudProviderDisplayName(item))
        assertEquals("provider-file.mp3", cloudProviderDisplayName(item.copy(providerTitle = null)))
    }

    @Test
    fun cloudActionsUseSharedMenuWithOriginalDownloadAndCloudRemovalOverrides() {
        val request = cloudSongActionRequest(
            song("cloud-song", "Cloud song"),
            onCloudDownload = {},
            onCloudRemove = {},
        )
        val actions = songActionsFor(request, isFavorite = false)
        val downloadToLocal = actions.single { it.id == SongActionId.CloudDownloadOriginal }
        val removeFromCloud = actions.single { it.id == SongActionId.RemoveFromCloud }

        assertEquals(SongActionContext.CloudLibrary, request.context)
        assertFalse(actions.any { it.id == SongActionId.PlayNext })
        assertTrue(actions.any { it.id == SongActionId.Favorite })
        assertTrue(actions.any { it.id == SongActionId.AddToPlaylist })
        assertFalse(actions.any { it.id == SongActionId.Share })
        assertTrue(actions.any { it.id == SongActionId.SongInfo })
        assertTrue(downloadToLocal.enabled)
        assertEquals("下载到本地", downloadToLocal.label)
        assertTrue(removeFromCloud.destructive)
        assertEquals("从云盘移除", removeFromCloud.label)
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

    private fun identitylessPresentationItem() = CloudProviderItem(
        membershipId = CloudMembershipId(AccountIdentity(AccountProvider.KUGOU, "presentation-user"), "presentation-kv"),
        canonicalSong = null,
        providerHash = "internal-hash",
        providerStandardHash = "internal-standard-hash",
        audioId = "internal-audio-id",
        albumAudioId = null,
        rawFlag = "internal-flag",
        sizeBytes = null,
        fileName = "provider-file.mp3",
        providerTitle = "Provider title",
        providerArtist = "Provider artist",
        providerAlbum = "Provider album",
        providerDurationMs = 215_000L,
        providerBitrateRaw = "4",
    )
}
