package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.cloud.provider.*
import org.junit.Assert.*
import org.junit.Test

class CloudPlaybackAdmissionTest {
    private fun item(hash: String?, song: Song? = null) = CloudProviderItem(
        CloudMembershipId(AccountIdentity(AccountProvider.KUGOU, "17"), "member-42"),
        song, hash, "not-a-selector", "501", "601", null, 100, "file.mp3",
        providerTitle = "Cloud title", providerArtist = "Cloud artist", providerDurationMs = 1234,
    )
    // Reflection keeps this RED executable against the untouched base: no compile-only failure.
    private fun admit(item: CloudProviderItem): PlaybackQueueEntry? {
        val factory = runCatching { Class.forName("com.wenking.samoyedmusic.playback.CloudPlaybackQueueKt") }.getOrNull()
        return factory?.getMethod("toCloudPlaybackQueueEntryOrNull", CloudProviderItem::class.java)?.invoke(null, item) as? PlaybackQueueEntry
    }
    @Test fun identitylessValidCloudIsAdmittedWithIndependentOccurrence() {
        val input = item("A".repeat(32))
        val entry = admit(input)
        assertNotNull("Valid Cloud playback identity must admit without canonical Song", entry)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, entry!!.source)
        assertNull(entry.song)
        assertNotEquals(input.membershipId.providerKvId, entry.occurrenceId.value)
        assertNotEquals(input.providerHash, entry.occurrenceId.value)
        assertNotEquals(entry.occurrenceId, admit(input)!!.occurrenceId)
    }
    @Test fun canonicalIdentityIsRetainedOnlyAsEnrichment() {
        val song = Song("kugou:song:601", null, "Canonical title", "Artist", null, null, null, AudioQuality.HighQuality, PlaybackAccess.VipRequired)
        val entry = admit(item("B".repeat(32), song))
        assertNotNull(entry)
        assertEquals(song, entry!!.song)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, entry.source)
    }
    @Test fun malformedHashCannotBorrowCanonicalAuthorityOrStandardHash() {
        for (hash in listOf(null, "", " ", "abc", "g".repeat(32))) assertNull(admit(item(hash)))
    }
}
