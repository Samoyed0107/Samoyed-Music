package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouRemotePlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouSourceDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouSourceEvidence
import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPurchasedCloudCoexistenceIntegrationTest {
    @Test
    fun baselineFreeSuccessIsTerminalWhileCloudSourceStillUsesItsIndependentContext() = runBlocking {
        var purchasedLookups = 0
        val standard = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                RemoteDataResult.Success(
                    KugouPrivilegeEvidence(
                        playbackAccess = PlaybackAccess.Free,
                        qualityHashes = mapOf(AudioQuality.Standard to HASH),
                        qualityPlaybackAccesses = listOf(
                            KugouQualityPlaybackAccessEvidence(
                                AudioQuality.Standard,
                                PlaybackAccess.Free,
                                HASH,
                            ),
                        ),
                    ),
                )
            },
            sourceDataSource = KugouSourceDataSource { hash, _ ->
                RemoteDataResult.Success(fullSource(hash))
            },
            purchasedPlaybackEvidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                purchasedLookups++
                error("Baseline success is terminal and must not query Purchased evidence")
            },
        )

        val baseline = standard.resolve(standardRequest())
        assertTrue(baseline is RemotePlaybackSourceResult.Success)
        assertEquals(0, purchasedLookups)

        val account = AccountIdentity(AccountProvider.KUGOU, "42")
        val standardContext = context(account, KugouSessionNamespace.STANDARD, 7)
        val liteContext = context(
            account = account,
            namespace = KugouSessionNamespace.LITE,
            generation = 9,
            response = AuthenticatedResponse(
                200,
                """{"status":1,"error_code":0,"data":{"url":"https://media.example.test/cloud.mp3"}}""",
            ),
        )
        val cloudSource = cloudSource(account, KugouSessionNamespace.LITE)

        assertSame(
            liteContext,
            playbackServiceCloudContext(cloudSource, standardContext, liteContext),
        )

        val cloudResult = KugouCloudPlaybackSourceRepository(
            expectedNamespace = KugouSessionNamespace.LITE,
            requestFactory = ::liteCloudPlaybackRequest,
            isCurrent = { true },
        ).resolve(liteContext, cloudSource)

        assertEquals(
            "https://media.example.test/cloud.mp3",
            (cloudResult as CloudPlaybackSourceResult.Success).source.uri,
        )
        assertEquals(0, purchasedLookups)
    }

    @Test
    fun cloudContextNeverBorrowsWrongAccountOrBackendNamespace() {
        val account = AccountIdentity(AccountProvider.KUGOU, "42")
        val other = AccountIdentity(AccountProvider.KUGOU, "43")
        val source = cloudSource(account, KugouSessionNamespace.LITE)
        val standard = context(account, KugouSessionNamespace.STANDARD, 1)
        val wrongLiteAccount = context(other, KugouSessionNamespace.LITE, 2)

        assertNull(playbackServiceCloudContext(source, standard, wrongLiteAccount))

        val matchingLite = context(account, KugouSessionNamespace.LITE, 3)
        val standardSource = cloudSource(account, KugouSessionNamespace.STANDARD)
        assertNull(playbackServiceCloudContext(standardSource, null, matchingLite))
    }

    private fun standardRequest() = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.CanonicalCatalog(
            catalogRef = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "9001",
            ),
            albumAudioId = "222",
            albumId = "444",
        ),
        fileHash = HASH,
        playbackAccess = PlaybackAccess.Free,
        requestedQuality = AudioQuality.Standard,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.STANDARD),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
        qualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL,
    )

    private fun fullSource(hash: String) = KugouSourceEvidence(
        status = 1,
        errcode = 0,
        errorCode = 0,
        error = null,
        urls = listOf("https://fsandroid.kugou.com/$hash.mp3"),
        backupUrls = emptyList(),
        extName = "mp3",
        timeLength = 210_000,
        bitRate = 320_000,
        fileSize = 123_456,
        hash = hash,
        privilegeStatus = null,
        qualityMarker = null,
        failProcess = emptyList(),
        hasHashOffset = false,
    )

    private fun context(
        account: AccountIdentity,
        namespace: KugouSessionNamespace,
        generation: Long,
        response: AuthenticatedResponse = AuthenticatedResponse(500, "unused"),
    ) = AuthenticatedRequestContext(
        accountIdentity = account,
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        executor = { response },
        sessionNamespace = namespace,
    )

    private fun cloudSource(
        account: AccountIdentity,
        namespace: KugouSessionNamespace,
    ) = PlaybackSourceContext.PrivateMusicCloudResolution(
        membershipId = CloudMembershipId(
            accountIdentity = account,
            providerKvId = "kv-7",
            sessionNamespace = namespace,
        ),
        sourceRef = CloudPlaybackSourceRef(
            providerHash = "cd".repeat(16),
            audioId = "701",
            albumAudioId = "801",
            fileName = "cloud.mp3",
        ),
    )

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
    }
}
