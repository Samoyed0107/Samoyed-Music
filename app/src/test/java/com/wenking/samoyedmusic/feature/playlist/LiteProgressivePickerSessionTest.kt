package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import com.wenking.samoyedmusic.feature.download.DownloadTierCapabilityResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteProgressivePickerSessionTest {
    private val accountA = AccountIdentity(AccountProvider.KUGOU, "42")
    private val accountB = AccountIdentity(AccountProvider.KUGOU, "43")
    private val generation7 = SessionGeneration(7, KugouSessionNamespace.LITE)
    private val generation8 = SessionGeneration(8, KugouSessionNamespace.LITE)
    private val song = Song(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001").canonicalId(),
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "Song",
        "Artist",
        null,
        null,
        210_000,
        AudioQuality.HiRes,
        PlaybackAccess.Free,
    )

    @Test
    fun noSessionOrStandardBackendCannotProduceLiteAuthority() {
        assertNull(liteDownloadAuthorityGenerationOrNull(KugouBackend.LITE, null))
        assertNull(liteDownloadAuthorityGenerationOrNull(KugouBackend.STANDARD, context(accountA, generation7)))
    }

    @Test
    fun currentAuthorityRejectsSessionGenerationChangeAndAccountAtoBtoA() {
        val expected = requireNotNull(
            liteDownloadAuthorityGenerationOrNull(KugouBackend.LITE, context(accountA, generation7)),
        )
        assertTrue(isCurrentLiteDownloadAuthorityGeneration(expected, KugouBackend.LITE, context(accountA, generation7)))
        assertFalse(isCurrentLiteDownloadAuthorityGeneration(expected, KugouBackend.LITE, context(accountA, generation8)))
        assertFalse(isCurrentLiteDownloadAuthorityGeneration(expected, KugouBackend.LITE, context(accountB, generation8)))
        assertFalse(isCurrentLiteDownloadAuthorityGeneration(expected, KugouBackend.LITE, context(accountA, generation8)))
        assertFalse(isCurrentLiteDownloadAuthorityGeneration(expected, KugouBackend.STANDARD, context(accountA, generation7)))
    }

    @Test
    fun earlyAvailableTierIsVisibleButNotConfirmableUntilBatchTerminalSuccess() {
        val result = mapOf(
            AudioQuality.Standard to DownloadTierCapabilityResult.Available(
                DownloadQualityCapability(AudioQuality.Standard, song.hash!!, DownloadAccess.Free),
            ),
        )
        val pending = liteProgressiveQualityOptions(song, result, DownloadQualityDurableState(), batchTerminalSuccess = false)
        val terminal = liteProgressiveQualityOptions(song, result, DownloadQualityDurableState(), batchTerminalSuccess = true)
        assertFalse(pending.first { it.quality == AudioQuality.Standard }.enabled)
        assertTrue(terminal.first { it.quality == AudioQuality.Standard }.enabled)
    }

    @Test
    fun ordinaryTierFailureDoesNotPoisonAnotherValidTierAfterTerminalSuccess() {
        val result = mapOf(
            AudioQuality.Standard to DownloadTierCapabilityResult.Available(
                DownloadQualityCapability(AudioQuality.Standard, song.hash!!, DownloadAccess.Free),
            ),
            AudioQuality.HighQuality to DownloadTierCapabilityResult.Failed(RemoteDataError.Network),
        )
        val options = liteProgressiveQualityOptions(song, result, DownloadQualityDurableState(), batchTerminalSuccess = true)
        assertTrue(options.first { it.quality == AudioQuality.Standard }.enabled)
        assertFalse(options.first { it.quality == AudioQuality.HighQuality }.enabled)
        assertTrue(options.first { it.quality == AudioQuality.HighQuality }.unavailableReason!!.contains("可重试"))
    }

    @Test
    fun terminalSuccessEndsUnreportedTierCheckingWithoutAuthorizingIt() {
        val options = liteProgressiveQualityOptions(
            song,
            mapOf(
                AudioQuality.Standard to DownloadTierCapabilityResult.Available(
                    DownloadQualityCapability(AudioQuality.Standard, song.hash!!, DownloadAccess.Free),
                ),
            ),
            DownloadQualityDurableState(),
            batchTerminalSuccess = true,
        )
        val hiRes = options.first { it.quality == AudioQuality.HiRes }
        assertFalse(hiRes.enabled)
        assertFalse(hiRes.unavailableReason!!.contains("正在验证"))
    }

    private fun context(
        account: AccountIdentity,
        generation: SessionGeneration,
    ) = AuthenticatedRequestContext(
        accountIdentity = account,
        sessionGeneration = generation,
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "{}") },
        sessionNamespace = KugouSessionNamespace.LITE,
    )
}
