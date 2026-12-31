package com.wenking.samoyedmusic.playback.oem

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.Parcel
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.hchen.superlyricapi.Publisher
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerLyricsRepository
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.TimedLyricWord
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import java.lang.reflect.Proxy
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MultiOemLyricsReliabilityTest {

    @Test
    fun superLyricDocumentBuilderHonorsDegradationFlags() {
        val richLines = richTimedLines()
        val full = checkNotNull(
            buildSuperLyricDocument(
                mediaId = "occ-1",
                title = "Song",
                artist = "Artist",
                album = "Album",
                durationMs = 120_000L,
                source = richLines,
            ),
        )
        assertNotNull(full.lines.first().words)
        assertNotNull(full.lines.first().translation)
        assertNotNull(full.lines.first().phonetic)

        val noWords = checkNotNull(
            buildSuperLyricDocument(
                mediaId = "occ-1",
                title = "Song",
                artist = "Artist",
                album = "Album",
                durationMs = 120_000L,
                source = richLines,
                includeWords = false,
                includeTranslation = true,
                includePhonetic = true,
            ),
        )
        assertNull(noWords.lines.first().words)
        assertEquals(full.lines.first().translation, noWords.lines.first().translation)
        assertEquals(full.lines.first().phonetic, noWords.lines.first().phonetic)

        val noPhonetic = checkNotNull(
            buildSuperLyricDocument(
                mediaId = "occ-1",
                title = "Song",
                artist = "Artist",
                album = "Album",
                durationMs = 120_000L,
                source = richLines,
                includeWords = false,
                includeTranslation = true,
                includePhonetic = false,
            ),
        )
        assertNull(noPhonetic.lines.first().words)
        assertEquals(full.lines.first().translation, noPhonetic.lines.first().translation)
        assertNull(noPhonetic.lines.first().phonetic)

        val lineOnly = checkNotNull(
            buildSuperLyricDocument(
                mediaId = "occ-1",
                title = "Song",
                artist = "Artist",
                album = "Album",
                durationMs = 120_000L,
                source = richLines,
                includeWords = false,
                includeTranslation = false,
                includePhonetic = false,
            ),
        )
        assertNull(lineOnly.lines.first().words)
        assertNull(lineOnly.lines.first().translation)
        assertNull(lineOnly.lines.first().phonetic)
    }

    @Test
    fun colorOsThreeTierDegradationDoesNotMutatePlayerLyrics() = runTest {
        val richLines = richTimedLines(lineCount = 6)
        val entry = queueEntry("occ-color", "ColorSong")
        val item = mediaItem(entry)

        fun encodeAndMeasureParcel(includeWords: Boolean, includeTranslation: Boolean): Pair<String, Int> {
            val payload = checkNotNull(
                ColorOsLyricPort.encode(
                    songId = entry.song!!.id,
                    title = entry.presentation.title,
                    artist = entry.presentation.artist,
                    album = entry.presentation.album,
                    durationMs = entry.presentation.durationMs,
                    generation = 2L,
                    sourceLines = richLines,
                    includeWords = includeWords,
                    includeTranslation = includeTranslation,
                ),
            )
            val patched = checkNotNull(
                ColorOsMetadataPatch.attachIfCurrent(
                    item = item,
                    liveMediaId = entry.occurrenceId.value,
                    capturedMediaId = entry.occurrenceId.value,
                    lyricInfo = payload,
                ),
            )
            return payload to measureParcelBytes(patched.mediaMetadata)
        }

        val (tier1Payload, tier1Parcel) = encodeAndMeasureParcel(includeWords = true, includeTranslation = true)
        val (tier2Payload, tier2Parcel) = encodeAndMeasureParcel(includeWords = false, includeTranslation = true)
        val (tier3Payload, tier3Parcel) = encodeAndMeasureParcel(includeWords = false, includeTranslation = false)
        val tier3Utf8 = tier3Payload.toByteArray(StandardCharsets.UTF_8).size
        assertTrue(tier1Parcel > tier2Parcel)
        assertTrue(tier2Parcel > tier3Parcel)
        assertTrue(tier3Parcel > tier3Utf8)

        // Tier 1 fits -> keeps rawLyric + translationLyric.
        run {
            val docs = mutableListOf<Pair<String?, String?>>()
            val harness = Harness(
                scope = this,
                lines = richLines,
                entry = entry,
                maxMetadataBytes = tier1Parcel,
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
            )
            harness.use { h ->
                h.publishSnapshot()
                val published = checkNotNull(docs.lastOrNull { it.second != null }?.second)
                assertEquals(tier1Payload, published)
                assertTrue(published.contains("\"rawLyric\""))
                assertTrue(published.contains("\"translationLyric\""))
                assertPlayerLyricsPreserved(h.playerLyrics, richLines)
            }
        }

        // Tier 1 too big, Tier 2 fits -> drops rawLyric, keeps translationLyric.
        run {
            val docs = mutableListOf<Pair<String?, String?>>()
            val harness = Harness(
                scope = this,
                lines = richLines,
                entry = entry,
                maxMetadataBytes = tier2Parcel,
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
            )
            harness.use { h ->
                h.publishSnapshot()
                val published = checkNotNull(docs.lastOrNull { it.second != null }?.second)
                assertEquals(tier2Payload, published)
                assertFalse(published.contains("\"rawLyric\""))
                assertTrue(published.contains("\"translationLyric\""))
                assertPlayerLyricsPreserved(h.playerLyrics, richLines)
            }
        }

        // Tier 1 & 2 too big, Tier 3 fits -> drops rawLyric and translationLyric, keeps plain lyric.
        run {
            val docs = mutableListOf<Pair<String?, String?>>()
            val harness = Harness(
                scope = this,
                lines = richLines,
                entry = entry,
                maxMetadataBytes = tier3Parcel,
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
            )
            harness.use { h ->
                h.publishSnapshot()
                val published = checkNotNull(docs.lastOrNull { it.second != null }?.second)
                assertEquals(tier3Payload, published)
                assertFalse(published.contains("\"rawLyric\""))
                assertFalse(published.contains("\"translationLyric\""))
                assertTrue(published.contains("\"lyric\""))
                assertPlayerLyricsPreserved(h.playerLyrics, richLines)
            }
        }

        // UTF-8 fits Tier 3, but parcel exceeds limit -> fails safely without publishing.
        run {
            val docs = mutableListOf<Pair<String?, String?>>()
            val harness = Harness(
                scope = this,
                lines = richLines,
                entry = entry,
                maxMetadataBytes = tier3Utf8,
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
            )
            harness.use { h ->
                h.publishSnapshot()
                assertTrue(docs.none { it.second != null })
                val countAfterFirst = docs.size
                h.publishSnapshot()
                assertEquals(countAfterFirst, docs.size)
                assertPlayerLyricsPreserved(h.playerLyrics, richLines)
            }
        }

        // Tiny limit smaller than all tiers -> no payload published and token committed against retries.
        run {
            val docs = mutableListOf<Pair<String?, String?>>()
            val harness = Harness(
                scope = this,
                lines = richLines,
                entry = entry,
                maxMetadataBytes = 10,
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
            )
            harness.use { h ->
                h.publishSnapshot()
                assertTrue(docs.none { it.second != null })
                val countAfterFirst = docs.size
                h.publishSnapshot()
                assertEquals(countAfterFirst, docs.size)
                assertPlayerLyricsPreserved(h.playerLyrics, richLines)
            }
        }
    }

    @Test
    fun nullOrMismatchedCurrentMediaItemDoesNotPoisonLastColorOsWholeToken() = runTest {
        val docs = mutableListOf<Pair<String?, String?>>()
        var superLyricCalls = 0
        val entry = queueEntry("occ-delayed", "DelayedTrack")
        Harness(
            scope = this,
            lines = richTimedLines(),
            entry = entry,
            initialMediaItem = null,
            colorOsDocumentObserver = { id, payload -> docs += id to payload },
            superLyricPublish = { _, _, _, _, _, _, _, _, _ ->
                superLyricCalls++
                Publisher.PublishResult.OK
            },
        ).use { h ->
            // Null mediaItem: ColorOS skipped without committing token; SuperLyric still publishes once.
            h.publishSnapshot()
            assertTrue(docs.none { it.second != null })
            assertEquals(1, superLyricCalls)

            // Mismatched mediaItem: ColorOS still skipped without committing token.
            h.setCurrentMediaItem(mediaItem(queueEntry("occ-other", "Other")))
            h.publishSnapshot()
            assertTrue(docs.none { it.second != null })
            assertEquals(1, superLyricCalls)

            // MediaItem catches up: ColorOS retries and succeeds; SuperLyric does not duplicate.
            h.setCurrentMediaItem(mediaItem(entry))
            h.publishSnapshot()
            assertEquals(1, docs.count { it.first == "occ-delayed" && it.second != null })
            assertEquals(1, superLyricCalls)
        }
    }

    @Test
    fun colorOsBoundedReapplyFiresOnceAndCancelsOnOccurrenceChangeOrClose() = runTest {
        // 1. Fires once after colorOsReapplyDelayMs even if extra snapshots arrive.
        run {
            val reapplied = mutableListOf<String?>()
            val entry = queueEntry("occ-reapply", "Track")
            Harness(
                scope = this,
                lines = richTimedLines(),
                entry = entry,
                colorOsReapplyDelayMs = 800L,
                colorOsDocumentReapplyObserver = { id -> reapplied += id },
            ).use { h ->
                h.publishSnapshot()
                advanceTimeBy(400L)
                runCurrent()
                h.publishSnapshot()
                advanceTimeBy(399L)
                runCurrent()
                assertEquals(emptyList<String?>(), reapplied)

                advanceTimeBy(1L)
                runCurrent()
                assertEquals(listOf("occ-reapply"), reapplied)

                advanceTimeBy(5_000L)
                runCurrent()
                assertEquals(listOf("occ-reapply"), reapplied)
            }
        }

        // 2. Cancelled on occurrence change before delay expires.
        run {
            val reapplied = mutableListOf<String?>()
            val entryA = queueEntry("occ-a", "A")
            val entryB = queueEntry("occ-b", "B")
            Harness(
                scope = this,
                lines = richTimedLines(),
                entry = entryA,
                colorOsReapplyDelayMs = 800L,
                colorOsDocumentReapplyObserver = { id -> reapplied += id },
            ).use { h ->
                h.publishSnapshot()
                advanceTimeBy(400L)
                runCurrent()
                h.switchEntry(entryB)
                advanceTimeBy(500L)
                runCurrent()
                assertEquals(emptyList<String?>(), reapplied)

                advanceTimeBy(300L)
                runCurrent()
                assertEquals(listOf("occ-b"), reapplied)
            }
        }

        // 3. Cancelled on close before delay expires.
        run {
            val reapplied = mutableListOf<String?>()
            val harness = Harness(
                scope = this,
                lines = richTimedLines(),
                entry = queueEntry("occ-close", "Close"),
                colorOsReapplyDelayMs = 800L,
                colorOsDocumentReapplyObserver = { id -> reapplied += id },
            )
            harness.publishSnapshot()
            advanceTimeBy(400L)
            runCurrent()
            harness.close()
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(emptyList<String?>(), reapplied)
        }
    }

    @Test
    fun superLyricFourTierDegradationOnPayloadTooLarge() = runTest {
        // Degrades down to tier 4 and commits on OK.
        run {
            val attempts = mutableListOf<Triple<Boolean, Boolean, Boolean>>()
            Harness(
                scope = this,
                lines = richTimedLines(),
                superLyricPublish = { _, _, _, _, _, _, words, translation, phonetic ->
                    val tier = Triple(words, translation, phonetic)
                    attempts += tier
                    if (tier == Triple(false, false, false)) Publisher.PublishResult.OK
                    else Publisher.PublishResult.PAYLOAD_TOO_LARGE
                },
            ).use { h ->
                h.publishSnapshot()
                assertEquals(
                    listOf(
                        Triple(true, true, true),
                        Triple(false, true, true),
                        Triple(false, true, false),
                        Triple(false, false, false),
                    ),
                    attempts,
                )
                h.publishSnapshot()
                assertEquals(4, attempts.size)
            }
        }

        // Final tier PAYLOAD_TOO_LARGE is terminal (commits whole token, no retries).
        run {
            var nowMs = 1_000L
            val attempts = mutableListOf<Triple<Boolean, Boolean, Boolean>>()
            Harness(
                scope = this,
                lines = richTimedLines(),
                clockMs = { nowMs },
                superLyricPublish = { _, _, _, _, _, _, words, translation, phonetic ->
                    attempts += Triple(words, translation, phonetic)
                    Publisher.PublishResult.PAYLOAD_TOO_LARGE
                },
            ).use { h ->
                h.publishSnapshot()
                assertEquals(4, attempts.size)
                nowMs += 10_000L
                h.publishSnapshot()
                assertEquals(4, attempts.size)
            }
        }
    }

    @Test
    fun superLyricRetryableVsTerminalResultsCooldownCapAndTrackSwitchReset() = runTest {
        // Terminal results commit immediately without degrading or retrying.
        for (terminal in listOf(
            Publisher.PublishResult.REJECTED,
            Publisher.PublishResult.REJECTED_NOT_REGISTERED,
            Publisher.PublishResult.REJECTED_QUOTA,
            Publisher.PublishResult.REJECTED_MALFORMED,
        )) {
            var nowMs = 1_000L
            var calls = 0
            Harness(
                scope = this,
                lines = richTimedLines(),
                clockMs = { nowMs },
                superLyricPublish = { _, _, _, _, _, _, _, _, _ ->
                    calls++
                    terminal
                },
            ).use { h ->
                h.publishSnapshot()
                assertEquals(1, calls)
                nowMs += 10_000L
                h.publishSnapshot()
                assertEquals(1, calls)
            }
        }

        // Retryable results stop tier loop, obey 2000ms cooldown and 5-attempt cap, and reset on switch.
        var nowMs = 0L
        val callsByMediaId = mutableListOf<Pair<String, Triple<Boolean, Boolean, Boolean>>>()
        val results = ArrayDeque(
            listOf(
                Publisher.PublishResult.SERVICE_UNAVAILABLE,
                Publisher.PublishResult.REJECTED_TRACK_MISMATCH,
                Publisher.PublishResult.SERVICE_UNAVAILABLE,
                Publisher.PublishResult.REJECTED_TRACK_MISMATCH,
                Publisher.PublishResult.SERVICE_UNAVAILABLE,
                Publisher.PublishResult.OK,
            ),
        )
        val entry1 = queueEntry("occ-retry-1", "Retry1")
        val entry2 = queueEntry("occ-retry-2", "Retry2")
        Harness(
            scope = this,
            lines = richTimedLines(),
            entry = entry1,
            clockMs = { nowMs },
            superLyricPublish = { mediaId, _, _, _, _, _, words, translation, phonetic ->
                callsByMediaId += mediaId to Triple(words, translation, phonetic)
                results.removeFirst()
            },
        ).use { h ->
            // Attempt 1 at t=0.
            h.publishSnapshot()
            assertEquals(1, callsByMediaId.size)

            // Cooldown (< 2000ms): skipped.
            nowMs = 1_999L
            h.publishSnapshot()
            assertEquals(1, callsByMediaId.size)

            // Attempts 2..5 at t=2000, 4000, 6000, 8000.
            nowMs = 2_000L
            h.publishSnapshot()
            nowMs = 4_000L
            h.publishSnapshot()
            nowMs = 6_000L
            h.publishSnapshot()
            nowMs = 8_000L
            h.publishSnapshot()
            assertEquals(5, callsByMediaId.size)

            // Attempt 6 skipped due to 5-attempt cap even well past cooldown.
            nowMs = 20_000L
            h.publishSnapshot()
            assertEquals(5, callsByMediaId.size)

            // Track switch immediately resets cap and cooldown.
            nowMs = 20_100L
            h.switchEntry(entry2)
            assertEquals(6, callsByMediaId.size)
            assertEquals("occ-retry-2", callsByMediaId.last().first)
            assertTrue(callsByMediaId.all { it.second == Triple(true, true, true) })

            // Once OK is returned on occ-retry-2, no further calls happen.
            nowMs = 30_000L
            h.publishSnapshot()
            assertEquals(6, callsByMediaId.size)
        }
    }

    @Test
    @Config(sdk = [29, 32, 33, 36])
    fun oemChannelExceptionsAreIsolatedAcrossAllChannels() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notifications = context.getSystemService(NotificationManager::class.java)

        // Throwing SuperLyric and ColorOS observers must not break Description or HyperOS.
        run {
            val descriptionLines = mutableListOf<Pair<String?, String?>>()
            Harness(
                scope = this,
                lines = richTimedLines(),
                manufacturer = "Xiaomi",
                colorOsLineObserver = { _, _ -> error("line observer boom") },
                colorOsDocumentObserver = { _, _ -> error("doc observer boom") },
                descriptionLineObserver = { id, line -> descriptionLines += id to line },
                colorOsDocumentReapplyObserver = { _ -> error("reapply boom") },
                colorOsReapplyDelayMs = 100L,
                superLyricPublish = { _, _, _, _, _, _, _, _, _ -> error("superlyric boom") },
            ).use { h ->
                h.publishSnapshot()
                advanceTimeBy(200L)
                runCurrent()
                assertEquals("occ-1" to "First line", descriptionLines.last())
                val hyperOsLine = notifications.activeNotifications
                    .firstOrNull { it.id == 0x53051 }?.notification?.extras
                    ?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                assertEquals("First line", hyperOsLine)
            }
        }

        // Throwing Description and ColorOS observers must not break SuperLyric or OriginOS.
        run {
            val superLyricAttempts = mutableListOf<String>()
            val docs = mutableListOf<Pair<String?, String?>>()
            Harness(
                scope = this,
                lines = richTimedLines(),
                manufacturer = "vivo",
                colorOsLineObserver = { _, _ -> error("line observer boom") },
                colorOsDocumentObserver = { id, payload -> docs += id to payload },
                descriptionLineObserver = { _, _ -> error("description boom") },
                superLyricPublish = { mediaId, _, _, _, _, _, _, _, _ ->
                    superLyricAttempts += mediaId
                    Publisher.PublishResult.OK
                },
            ).use { h ->
                h.publishSnapshot()
                assertEquals(listOf("occ-1"), superLyricAttempts)
                assertTrue(docs.any { it.first == "occ-1" && it.second != null })
                val originOsLine = notifications.activeNotifications
                    .firstOrNull { it.id == 0x53052 }?.notification?.extras
                    ?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                assertEquals("First line", originOsLine)
            }
        }
    }

    @Test
    fun seekingBeforeFirstTimestampClearsPreviousLineAndDescription() = runTest {
        val introLines = listOf(
            TimedLyricLine("Intro chorus", startPositionMs = 5_000L, lineDurationMs = 3_000L),
        )
        val lineEvents = mutableListOf<Pair<String?, String?>>()
        val descEvents = mutableListOf<Pair<String?, String?>>()
        var currentPos = 6_000L
        val context = ApplicationProvider.getApplicationContext<Context>()
        val originalManufacturer = Build.MANUFACTURER
        val entry = queueEntry("occ-intro", "IntroSong")
        val player = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getApplicationLooper" -> Looper.getMainLooper()
                "getCurrentPosition" -> currentPos
                "getPlaybackParameters" -> PlaybackParameters(1f)
                "isPlaying", "getPlayWhenReady" -> true
                "getCurrentMediaItem" -> mediaItem(entry)
                "getCurrentMediaItemIndex" -> 0
                "getPlaybackState" -> Player.STATE_READY
                "getPlayerError" -> null
                "addListener", "removeListener" -> null
                else -> error("Unexpected player call ${method.name}")
            }
        } as ExoPlayer
        val lyrics = PlayerLyrics(
            PlayerLyricsRepository { RemoteDataResult.Success(LyricsContent.Timed(introLines)) },
            this,
        )
        try {
            ShadowBuild.setManufacturer("OPPO")
            MultiOemLyricsPublisher(
                context = context,
                player = player,
                playerLyrics = lyrics,
                scope = this,
                colorOsLineObserver = { id, line -> lineEvents += id to line },
                descriptionLineObserver = { id, line -> descEvents += id to line },
            ).use { pub ->
                pub.onPlaybackSnapshot(PlaybackEngineSnapshot(listOf(entry), 0))
                runCurrent()
                assertEquals("occ-intro" to "Intro chorus", lineEvents.last())
                assertEquals("occ-intro" to "Intro chorus", descEvents.last())

                currentPos = 1_000L
                pub.onPlaybackSnapshot(PlaybackEngineSnapshot(listOf(entry), 0))
                runCurrent()
                assertEquals(null to null, lineEvents.last())
                assertEquals(null to null, descEvents.last())
            }
        } finally {
            ShadowBuild.setManufacturer(originalManufacturer)
        }
    }

    @Test
    fun throwingColorOsDocumentObserverDoesNotCommitTokenOrScheduleReapplyAndRetriesOnNextSnapshot() = runTest {
        var shouldThrow = true
        var documentPublishAttempts = 0
        val publishedDocs = mutableListOf<Pair<String?, String?>>()
        val reapplied = mutableListOf<String?>()
        val entry = queueEntry("occ-throw", "ThrowTrack")

        Harness(
            scope = this,
            lines = richTimedLines(),
            entry = entry,
            colorOsReapplyDelayMs = 800L,
            colorOsDocumentObserver = { id, payload ->
                if (payload != null) {
                    documentPublishAttempts++
                    if (shouldThrow) error("transient session metadata failure")
                    publishedDocs += id to payload
                }
            },
            colorOsDocumentReapplyObserver = { id -> reapplied += id },
        ).use { h ->
            // Initial publish throws: token is NOT committed and reapply is NOT scheduled.
            h.publishSnapshot()
            assertEquals(1, documentPublishAttempts)
            assertTrue(publishedDocs.isEmpty())

            advanceTimeBy(1_500L)
            runCurrent()
            assertTrue(reapplied.isEmpty())

            // Subsequent snapshot retries cleanly, succeeds, commits token, and schedules one reapply.
            shouldThrow = false
            h.publishSnapshot()
            assertEquals(2, documentPublishAttempts)
            assertEquals(1, publishedDocs.size)
            assertEquals("occ-throw", publishedDocs.single().first)
            assertNotNull(publishedDocs.single().second)

            advanceTimeBy(800L)
            runCurrent()
            assertEquals(listOf("occ-throw"), reapplied)

            // Token is now committed; further snapshots do not re-publish the same document.
            h.publishSnapshot()
            assertEquals(2, documentPublishAttempts)
        }
    }

    @Test
    fun superLyricResumeResetsRetryExhaustionWhileKeepingTerminalRejectionsSuppressed() = runTest {
        // 1. Retryable 5-attempt exhaustion resets cleanly when same-occurrence isPlaying goes false -> true.
        run {
            var nowMs = 0L
            var calls = 0
            val results = ArrayDeque(
                listOf(
                    Publisher.PublishResult.SERVICE_UNAVAILABLE,
                    Publisher.PublishResult.REJECTED_TRACK_MISMATCH,
                    Publisher.PublishResult.SERVICE_UNAVAILABLE,
                    Publisher.PublishResult.REJECTED_TRACK_MISMATCH,
                    Publisher.PublishResult.SERVICE_UNAVAILABLE,
                    Publisher.PublishResult.OK,
                ),
            )
            Harness(
                scope = this,
                lines = richTimedLines(),
                entry = queueEntry("occ-resume-retry", "ResumeRetry"),
                clockMs = { nowMs },
                superLyricPublish = { _, _, _, _, _, _, _, _, _ ->
                    calls++
                    results.removeFirst()
                },
            ).use { h ->
                h.publishSnapshot()
                nowMs = 2_000L
                h.publishSnapshot()
                nowMs = 4_000L
                h.publishSnapshot()
                nowMs = 6_000L
                h.publishSnapshot()
                nowMs = 8_000L
                h.publishSnapshot()
                assertEquals(5, calls)

                // Exhausted while continuously playing -> stays capped.
                nowMs = 20_000L
                h.publishSnapshot()
                assertEquals(5, calls)

                // Pause does not retry.
                h.setPlaying(false)
                nowMs = 20_100L
                h.publishSnapshot()
                assertEquals(5, calls)

                // Resume (false -> true) resets retry counter & cooldown and succeeds.
                h.setPlaying(true)
                nowMs = 20_200L
                h.publishSnapshot()
                assertEquals(6, calls)

                // Subsequent pause -> resume after OK does not duplicate publish.
                h.setPlaying(false)
                h.publishSnapshot()
                h.setPlaying(true)
                nowMs = 30_000L
                h.publishSnapshot()
                assertEquals(6, calls)
            }
        }

        // 2. Terminal REJECTED_NOT_REGISTERED remains suppressed across pause -> resume.
        run {
            var nowMs = 1_000L
            var calls = 0
            Harness(
                scope = this,
                lines = richTimedLines(),
                entry = queueEntry("occ-terminal-resume", "TerminalResume"),
                clockMs = { nowMs },
                superLyricPublish = { _, _, _, _, _, _, _, _, _ ->
                    calls++
                    Publisher.PublishResult.REJECTED_NOT_REGISTERED
                },
            ).use { h ->
                h.publishSnapshot()
                assertEquals(1, calls)

                h.setPlaying(false)
                nowMs += 5_000L
                h.publishSnapshot()
                assertEquals(1, calls)

                h.setPlaying(true)
                nowMs += 5_000L
                h.publishSnapshot()
                assertEquals(1, calls)
            }
        }
    }

    private fun assertPlayerLyricsPreserved(
        playerLyrics: PlayerLyrics,
        expectedLines: List<TimedLyricLine>,
    ) {
        val rawState = playerLyrics.materializationSnapshot().state as PlayerLyricsLoadState.Content
        val rawTimed = rawState.lyrics as LyricsContent.Timed
        assertEquals(expectedLines, rawTimed.lines)
        assertTrue(playerLyrics.displayCapabilities.translation)
        assertEquals(LyricsDisplayMode.ORIGINAL, playerLyrics.displayMode)
        playerLyrics.toggleDisplayMode(LyricsDisplayMode.TRANSLATION)
        val uiState = playerLyrics.state as PlayerLyricsLoadState.Content
        val uiTimed = uiState.lyrics as LyricsContent.Timed
        assertEquals(expectedLines.map { it.words }, uiTimed.lines.map { it.words })
        assertEquals(expectedLines.map { it.translation }, uiTimed.lines.map { it.translation })
    }

    @Suppress("DEPRECATION")
    private fun measureParcelBytes(metadata: MediaMetadata): Int {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(metadata.toBundle())
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }

    private fun richTimedLines(lineCount: Int = 2): List<TimedLyricLine> =
        (0 until lineCount).map { index ->
            val words = listOf(
                TimedLyricWord("First$index ", 0L, 600L),
                TimedLyricWord("Word$index ", 600L, 600L),
                TimedLyricWord("Extra$index", 1_200L, 800L),
            )
            TimedLyricLine(
                text = if (index == 0) "First line" else "Line number $index with long text",
                startPositionMs = index * 5_000L,
                translation = "这是一句非常长非常详细的中文翻译第${index}行",
                romanization = "yi ju hen chang hen xiang xi de luo ma yin di $index hang",
                lineDurationMs = 2_000L,
                words = words,
            )
        }

    private fun queueEntry(occurrenceId: String, title: String): PlaybackQueueEntry =
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrenceId),
            song = Song(
                id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, title).canonicalId(),
                hash = "0123456789abcdef0123456789abcdef",
                title = title,
                artist = "Artist",
                album = "Album",
                artworkUrl = "https://example.com/cover.jpg",
                durationMs = 120_000L,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = PlaybackQueueSource.RemoteCatalog,
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, title),
            ),
        )

    private fun mediaItem(entry: PlaybackQueueEntry): MediaItem =
        MediaItem.Builder()
            .setMediaId(entry.occurrenceId.value)
            .setUri("https://example.com/${entry.occurrenceId.value}.mp3")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(entry.presentation.title)
                    .setArtist(entry.presentation.artist)
                    .setAlbumTitle(entry.presentation.album)
                    .build(),
            )
            .build()

    private inner class Harness(
        private val scope: TestScope,
        private val lines: List<TimedLyricLine>,
        private var entry: PlaybackQueueEntry = queueEntry("occ-1", "TrackOne"),
        initialMediaItem: MediaItem? = mediaItem(entry),
        manufacturer: String = "OPPO",
        colorOsLineObserver: ((String?, String?) -> Unit)? = null,
        colorOsDocumentObserver: ((String?, String?) -> Unit)? = null,
        descriptionLineObserver: ((String?, String?) -> Unit)? = null,
        colorOsDocumentReapplyObserver: ((String?) -> Unit)? = null,
        superLyricPublish: (
            String, String, String, String?, Long?, List<TimedLyricLine>, Boolean, Boolean, Boolean,
        ) -> Publisher.PublishResult = { _, _, _, _, _, _, _, _, _ -> Publisher.PublishResult.OK },
        clockMs: () -> Long = { 1_000L },
        maxMetadataBytes: Int = 512 * 1024,
        colorOsReapplyDelayMs: Long = 800L,
    ) : AutoCloseable {
        private val context = ApplicationProvider.getApplicationContext<Context>()
        private val originalManufacturer = Build.MANUFACTURER
        private var currentItem: MediaItem? = initialMediaItem
        private var playing: Boolean = true
        private val player = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getApplicationLooper" -> Looper.getMainLooper()
                "getCurrentPosition" -> 0L
                "getPlaybackParameters" -> PlaybackParameters(1f)
                "isPlaying", "getPlayWhenReady" -> playing
                "getCurrentMediaItem" -> currentItem
                "getCurrentMediaItemIndex" -> 0
                "getPlaybackState" -> Player.STATE_READY
                "getPlayerError" -> null
                "addListener", "removeListener" -> null
                else -> error("Unexpected player call ${method.name}")
            }
        } as ExoPlayer

        val playerLyrics = PlayerLyrics(
            PlayerLyricsRepository { RemoteDataResult.Success(LyricsContent.Timed(lines)) },
            scope,
        )

        private val publisher: MultiOemLyricsPublisher

        init {
            ShadowBuild.setManufacturer(manufacturer)
            publisher = MultiOemLyricsPublisher(
                context = context,
                player = player,
                playerLyrics = playerLyrics,
                scope = scope,
                colorOsLineObserver = colorOsLineObserver,
                colorOsDocumentObserver = colorOsDocumentObserver,
                descriptionLineObserver = descriptionLineObserver,
                colorOsDocumentReapplyObserver = colorOsDocumentReapplyObserver,
                superLyricPublish = superLyricPublish,
                clockMs = clockMs,
                maxMetadataBytes = maxMetadataBytes,
                colorOsReapplyDelayMs = colorOsReapplyDelayMs,
            )
        }

        fun publishSnapshot() {
            publisher.onPlaybackSnapshot(PlaybackEngineSnapshot(listOf(entry), 0))
            scope.runCurrent()
        }

        fun setCurrentMediaItem(item: MediaItem?) {
            currentItem = item
        }

        fun setPlaying(value: Boolean) {
            playing = value
        }

        fun switchEntry(next: PlaybackQueueEntry) {
            entry = next
            currentItem = mediaItem(next)
            publishSnapshot()
        }

        override fun close() {
            publisher.close()
            ShadowBuild.setManufacturer(originalManufacturer)
        }
    }
}
