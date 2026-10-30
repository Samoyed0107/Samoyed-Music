package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmissionOutcome
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class LiteCdCampaignDiagnosticsTest {
    private val sensitive = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val alternate = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    @Test fun downloadBoundaryRecordsTypedStagesAndCountsWithoutSensitiveProviderData() {
        val lines = mutableListOf<String>()
        LiteCdCampaignDiagnostics.clearForTesting()
        LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
        try {
            val id = LiteCdCampaignDiagnostics.nextDownloadAttempt()
            LiteCdCampaignDiagnostics.downloadStart(id, AudioQuality.Standard, 1, true)
            LiteCdCampaignDiagnostics.downloadStage(id, "PREPARE",
                LiteCdCampaignDiagnostics.prepareCode(
                    DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)))
            LiteCdCampaignDiagnostics.downloadStage(id, "CONTROLLER", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadStage(id, "TRANSFER", "NOT_ENTERED")
            LiteCdCampaignDiagnostics.downloadEnd(id, ManagedDownloadBatchResult(1, 0, 0, 0, 1, 0, 0))
            assertTrue(lines.any { it.contains("event=DOWNLOAD_CONFIRM") && it.contains("quality=STANDARD") })
            assertTrue(lines.any { it.contains("stage=PREPARE result=ACCESS_RESTRICTED") })
            assertTrue(lines.any { it.contains("stage=TRANSFER result=NOT_ENTERED") })
            assertTrue(lines.any { it.contains("event=DOWNLOAD_BATCH_END") && it.contains("not_requestable=1") })
            assertEquals("ADMITTED", LiteCdCampaignDiagnostics.admissionCode(ManagedDownloadAdmissionOutcome.Admitted))
            assertEquals("FAILED", LiteCdCampaignDiagnostics.admissionCode(ManagedDownloadAdmissionOutcome.Failed(sensitive)))
            assertFalse(lines.joinToString().contains(sensitive))
        } finally { LiteCdCampaignDiagnostics.clearForTesting() }
    }

    @Test fun closedDownloadAndFreeDetailsNeverExposeUnboundedProviderData() {
        val lines = mutableListOf<String>()
        LiteCdCampaignDiagnostics.clearForTesting()
        LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
        try {
            LiteCdCampaignDiagnostics.downloadProof("ENTITLEMENT_PERMIT", "DENIED")
            LiteCdCampaignDiagnostics.downloadProof("unexpected ${sensitive}", "unknown ${alternate}")
            LiteCdCampaignDiagnostics.freeUnavailableStatus(3, listOf(0))
            LiteCdCampaignDiagnostics.freeUnavailableStatus(500000, listOf(20018))
            assertTrue(lines.any { it.contains("stage=ENTITLEMENT_PERMIT result=DENIED") })
            assertTrue(lines.any { it.contains("stage=UNKNOWN result=OTHER") })
            assertTrue(lines.any { it.contains("event=FREE_UNAVAILABLE_STATUS status=STATUS_3 error=ZERO") })
            assertTrue(lines.any { it.contains("status=STATUS_OTHER error=CODE_20018") })
            assertFalse(lines.joinToString().contains(sensitive))
            assertFalse(lines.joinToString().contains(alternate))
        } finally { LiteCdCampaignDiagnostics.clearForTesting() }
    }

    @Test fun downloadTupleAndEntitlementHttpRemainClosedAndBounded() {
        val lines = mutableListOf<String>()
        LiteCdCampaignDiagnostics.clearForTesting()
        LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
        try {
            LiteCdCampaignDiagnostics.downloadPrivilegeTuple(AudioQuality.Standard, 1, 10, 12, 3)
            LiteCdCampaignDiagnostics.downloadEntitlementHttp(429)
            assertTrue(lines.any {
                it.contains("event=DOWNLOAD_PRIVILEGE_TUPLE") &&
                    it.contains("quality=STANDARD") &&
                    it.contains("status=1") &&
                    it.contains("privilege=10") &&
                    it.contains("fail_process=12") &&
                    it.contains("pay_type=3")
            })
            assertTrue(lines.any {
                it.contains("event=DOWNLOAD_ENTITLEMENT_HTTP") &&
                    it.contains("http_status=429") &&
                    it.contains("category=RATE_LIMITED")
            })
            assertFalse(lines.joinToString().contains(sensitive))
            assertFalse(lines.joinToString().contains(alternate))
        } finally { LiteCdCampaignDiagnostics.clearForTesting() }
    }

    @Test fun freeFailureClassificationDoesNotPromoteUnavailableToShortPath() {
        val lines = mutableListOf<String>()
        LiteCdCampaignDiagnostics.clearForTesting()
        LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
        try {
            LiteCdCampaignDiagnostics.freePathDecision(
                RemotePlaybackSourceFailure.Unavailable("SECRET_URL_OR_STATUS"),
                playbackAccessVip = false, eligible = false,
                hasShortResolver = true, sessionCurrent = true)
            assertTrue(lines.single().contains("free_failure=UNAVAILABLE"))
            assertTrue(lines.single().contains("eligible=false"))
            assertTrue(lines.single().contains("next=FREE_TERMINAL"))
            assertFalse(lines.single().contains("SECRET_URL_OR_STATUS"))
        } finally { LiteCdCampaignDiagnostics.clearForTesting() }
    }

    private fun entry(mixId: String, hash: String) = listOf(
        Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, mixId).canonicalId(),
            hash = hash, title = "fixture", artist = "fixture", album = null, artworkUrl = null,
            durationMs = 120_000L, quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Unresolved, providerAlbumId = "99",
            providerAlbumAudioId = "123",
        ),
    ).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()

    @Test fun selectedFavoriteSearchIdentityIsOnlyAnEqualityRelationship() {
        val lines = mutableListOf<String>()
        LiteCdCampaignDiagnostics.clearForTesting()
        LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
        try {
            LiteCdCampaignDiagnostics.playbackSelection("FAVORITES", entry("901", sensitive))
            LiteCdCampaignDiagnostics.playbackSelection("SEARCH", entry("901", alternate))
            val relation = lines.single { it.contains("event=FAVORITE_SEARCH_IDENTITY") }
            assertTrue(relation.contains("native_mix_song=SAME"))
            assertTrue(relation.contains("base_hash=DIFFERENT"))
            assertTrue(relation.contains("album_audio_id=SAME"))
            assertFalse(lines.joinToString().contains(sensitive))
            assertFalse(lines.joinToString().contains(alternate))
            LiteCdCampaignDiagnostics.clearForTesting()
            lines.clear()
            LiteCdCampaignDiagnostics.setObserverForTesting { lines += it }
            LiteCdCampaignDiagnostics.playbackSelection("FAVORITES", entry("902", sensitive))
            LiteCdCampaignDiagnostics.playbackSelection("SEARCH", entry("903", sensitive))
            assertTrue(lines.any { it.contains("native_mix_song=DIFFERENT") })
        } finally { LiteCdCampaignDiagnostics.clearForTesting() }
    }
}
