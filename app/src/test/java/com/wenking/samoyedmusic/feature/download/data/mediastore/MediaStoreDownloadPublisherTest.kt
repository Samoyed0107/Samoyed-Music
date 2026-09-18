package com.wenking.samoyedmusic.feature.download.data.mediastore

import android.provider.MediaStore
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPublicationRequest
import com.wenking.samoyedmusic.feature.download.ValidatedDownloadArtifact
import com.wenking.samoyedmusic.feature.download.managedDownloadDisplayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaStoreDownloadPublisherTest {
    @Test
    fun publicationValuesUsePrimaryMusicPathAndPendingScopedStorageContract() {
        val request = publicationRequest()
        val values = mediaStorePendingValues(request)

        assertEquals("Music/Samoyed Music/Downloads/", values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("audio/mpeg", values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals(1, values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertEquals(1, values.getAsInteger(MediaStore.Audio.Media.IS_MUSIC))
        assertEquals("Song", values.getAsString(MediaStore.Audio.Media.TITLE))
        assertEquals("Artist", values.getAsString(MediaStore.Audio.Media.ARTIST))
        assertEquals("Album", values.getAsString(MediaStore.Audio.Media.ALBUM))
    }

    @Test
    fun displayNameIsSanitizedDeterministicPresentationEvidenceNotIdentity() {
        val first = publicationRequest().copy(
            presentation = ManagedDownloadPresentationMetadata("Bad:/Song?", "A*rtist", null, null, 120_000L),
        )
        val second = first.copy(presentation = first.presentation.copy(title = "Different title"))

        val firstName = managedDownloadDisplayName(first)
        val repeated = managedDownloadDisplayName(first)
        val secondName = managedDownloadDisplayName(second)

        assertEquals(firstName, repeated)
        assertTrue(firstName.endsWith(".mp3"))
        assertFalse(firstName.contains('/'))
        assertFalse(firstName.contains('?'))
        assertFalse(firstName.contains('*'))
        assertTrue(firstName != secondName)
        assertEquals(first.managedDownloadId, second.managedDownloadId)
    }

    private fun publicationRequest(): ManagedDownloadPublicationRequest {
        val identity = DownloadRequestIdentity(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
            AudioQuality.Standard,
            HASH,
        )
        val partial = DownloadPartialDescriptor(
            identity,
            HASH,
            AudioQuality.Standard,
            AudioQuality.Standard,
            DownloadContainerFamily.Mp3,
            "mp3",
            8L,
            8L,
        )
        return ManagedDownloadPublicationRequest(
            managedDownloadId = identity.stableId,
            artifact = ValidatedDownloadArtifact(
                requestIdentity = identity,
                requestedQuality = AudioQuality.Standard,
                resolvedQuality = AudioQuality.Standard,
                providerRenditionHash = HASH,
                providerHashIsVerifiedChecksum = false,
                containerFamily = DownloadContainerFamily.Mp3,
                extension = "mp3",
                mimeType = "audio/mpeg",
                expectedFileSize = 8L,
                byteSize = 8L,
                partialDescriptor = partial,
            ),
            presentation = ManagedDownloadPresentationMetadata("Song", "Artist", "Album", null, 120_000L),
        )
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
