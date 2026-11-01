package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

class CloudDownloadModelsTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "42")
    private val generation = SessionGeneration(
        value = 7L,
        namespace = KugouSessionNamespace.LITE,
        runtimeIncarnation = RuntimeSessionIncarnation(9L),
    )

    @Test
    fun rawCloudFile_buildsProviderFileIdentityWithoutCatalogSong() {
        val item = CloudProviderItem(
            membershipId = CloudMembershipId(account, "kv-17", KugouSessionNamespace.LITE),
            canonicalSong = null,
            providerHash = "0123456789abcdef0123456789abcdef",
            providerStandardHash = null,
            audioId = "701",
            albumAudioId = null,
            rawFlag = "1",
            sizeBytes = 1234L,
            fileName = "raw upload.mp3",
            providerTitle = "Raw upload",
            providerArtist = null,
        )
        val snapshot = CloudReadSnapshot(account, generation, 1L, listOf(item))

        val intent = cloudDownloadIntent(KugouBackend.LITE, snapshot, item)
        val request = requireNotNull(intent).requestIdentity

        assertNull(request.songRef)
        assertNotNull(request.nativeCloud)
        assertEquals(AudioQuality.Unknown, request.requestedQuality)
        assertTrue(request.sourceKey.contains("kv-17"))
        assertTrue(request.stableId.contains("0123456789abcdef0123456789abcdef"))
    }

    @Test
    fun sameMembership_differentSessionGeneration_hasSameOwnershipButDifferentAttemptIdentity() {
        val item = CloudProviderItem(
            membershipId = CloudMembershipId(account, "kv-17", KugouSessionNamespace.LITE),
            canonicalSong = null,
            providerHash = "0123456789abcdef0123456789abcdef",
            providerStandardHash = null,
            audioId = null,
            albumAudioId = null,
            rawFlag = null,
            sizeBytes = 1234L,
            fileName = "a.flac",
        )
        val first = requireNotNull(cloudDownloadIntent(
            KugouBackend.LITE,
            CloudReadSnapshot(account, generation, 1L, listOf(item)),
            item,
        )).requestIdentity
        val second = requireNotNull(cloudDownloadIntent(
            KugouBackend.LITE,
            CloudReadSnapshot(account, generation.copy(value = generation.value + 1), 1L, listOf(item)),
            item,
        )).requestIdentity

        assertEquals(first.ownershipKey, second.ownershipKey)
        assertFalse(first.stableId == second.stableId)
    }

    @Test
    fun namespaceMismatch_isNotDownloadable() {
        val item = CloudProviderItem(
            membershipId = CloudMembershipId(account, "kv-17", KugouSessionNamespace.STANDARD),
            canonicalSong = null,
            providerHash = "0123456789abcdef0123456789abcdef",
            providerStandardHash = null,
            audioId = null,
            albumAudioId = null,
            rawFlag = null,
            sizeBytes = 1234L,
            fileName = "a.mp3",
        )
        val snapshot = CloudReadSnapshot(account, generation, 1L, listOf(item))

        assertNull(cloudDownloadIntent(KugouBackend.LITE, snapshot, item))
    }
}
