package com.wenking.samoyedmusic.feature.video.download

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class VideoDownloadRenditionOptionsTest {
    private val videoRef = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = RemoteCatalogEntityKind.Video,
        nativeId = "video-1",
    )

    @Test
    fun singleH264RenditionBecomesOneExact720pOption() {
        val rendition = rendition(width = 1280, height = 720, providerHash = "h264-720")

        val options = VideoDownloadRenditionOptions.project(videoRef, listOf(rendition))

        assertEquals(listOf("720p"), options.map { it.label })
        assertSame(rendition, options.single().rendition)
    }

    @Test
    fun multipleNormalResolutionsUseResolutionLabelsInCanonicalOrder() {
        val options = VideoDownloadRenditionOptions.project(
            videoRef,
            listOf(
                rendition(width = 480, height = 270, providerHash = "h264-270"),
                rendition(width = 1280, height = 720, providerHash = "h264-720"),
                rendition(width = 1920, height = 1080, providerHash = "h264-1080"),
            ),
        )

        assertEquals(listOf("1080p", "720p", "270p"), options.map { it.label })
        assertEquals(listOf("h264-1080", "h264-720", "h264-270"), options.map { it.rendition.providerHash })
    }

    @Test
    fun h265IsAdmittedWithH264PreferredAtEqualDimensions() {
        val h264 = rendition(codecFamily = "AVC_H264", providerHash = "h264-720")
        val h265 = rendition(codecFamily = "HEVC_H265", providerHash = "h265-720")

        assertEquals(
            listOf("h264-720"),
            VideoDownloadRenditionOptions.project(videoRef, listOf(h264, h265)).map { it.rendition.providerHash },
        )
        assertEquals(
            listOf("h265-720"),
            VideoDownloadRenditionOptions.project(videoRef, listOf(h265)).map { it.rendition.providerHash },
        )
    }

    @Test
    fun missingHashInvalidDimensionsAndWrongVideoRefAreExcluded() {
        val otherVideoRef = videoRef.copy(nativeId = "video-2")

        val options = VideoDownloadRenditionOptions.project(
            videoRef,
            listOf(
                rendition(providerHash = null),
                rendition(width = 0, providerHash = "zero-width"),
                rendition(height = 0, providerHash = "zero-height"),
                rendition(videoRef = otherVideoRef, providerHash = "wrong-video"),
            ),
        )

        assertTrue(options.isEmpty())
    }

    @Test
    fun sameExactDimensionsChooseHigherPositiveBitrate() {
        val lowerBitrate = rendition(providerHash = "lower-bitrate", bitrate = 1_000_000L, filesize = 99L)
        val higherBitrate = rendition(providerHash = "higher-bitrate", bitrate = 2_000_000L, filesize = 1L)

        val option = VideoDownloadRenditionOptions.project(videoRef, listOf(lowerBitrate, higherBitrate)).single()

        assertSame(higherBitrate, option.rendition)
    }

    @Test
    fun bitrateTieChoosesLargerPositiveDeclaredFilesize() {
        val smaller = rendition(providerHash = "smaller", bitrate = 2_000_000L, filesize = 50L)
        val larger = rendition(providerHash = "larger", bitrate = 2_000_000L, filesize = 100L)

        val option = VideoDownloadRenditionOptions.project(videoRef, listOf(smaller, larger)).single()

        assertSame(larger, option.rendition)
    }

    @Test
    fun remainingTieUsesProviderTierThenProviderHashInAscendingLexicalOrder() {
        val highTier = rendition(providerTier = "hd", providerHash = "z-hash")
        val lowTierHashZ = rendition(providerTier = "fhd", providerHash = "z-hash")
        val lowTierHashA = rendition(providerTier = "fhd", providerHash = "a-hash")

        val option = VideoDownloadRenditionOptions.project(videoRef, listOf(highTier, lowTierHashZ, lowTierHashA)).single()

        assertSame(lowTierHashA, option.rendition)
    }

    @Test
    fun duplicateIdenticalProviderHashRecordsCanonicalizeToOneEquivalentValue() {
        val first = rendition(providerHash = "same-hash")
        val duplicate = first.copy()

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(first, duplicate))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(duplicate, first))

        assertEquals(listOf(ExactRenditionOption("720p", first)), forward)
        assertEquals(forward, reversed)
    }

    @Test
    fun duplicateHashPrefersHigherBitrateRegardlessOfInputOrder() {
        val weaker = rendition(providerHash = "same-hash", bitrate = 1_000_000L, filesize = 500L)
        val stronger = rendition(providerHash = "same-hash", bitrate = 2_000_000L, filesize = 1L)

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(weaker, stronger))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(stronger, weaker))

        assertSame(stronger, forward.single().rendition)
        assertEquals(forward, reversed)
    }

    @Test
    fun duplicateHashBitrateTiePrefersLargerFilesizeRegardlessOfInputOrder() {
        val smaller = rendition(providerHash = "same-hash", bitrate = 2_000_000L, filesize = 100L)
        val larger = rendition(providerHash = "same-hash", bitrate = 2_000_000L, filesize = 200L)

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(smaller, larger))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(larger, smaller))

        assertSame(larger, forward.single().rendition)
        assertEquals(forward, reversed)
    }

    @Test
    fun duplicateHashEquivalentContainerSemanticsUseStableStructuralTieBreak() {
        val upper = rendition(providerHash = "same-hash", containerFamily = "MP4")
        val lower = rendition(providerHash = "same-hash", containerFamily = "mp4")

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(lower, upper))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(upper, lower))

        assertSame(upper, forward.single().rendition)
        assertEquals(forward, reversed)
    }

    @Test
    fun duplicateHashWithConflictingContainerSemanticsFailsClosed() {
        val mp4 = rendition(providerHash = "same-hash", containerFamily = "mp4")
        val m4v = rendition(providerHash = "same-hash", containerFamily = "m4v")

        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(mp4, m4v)).isEmpty())
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(m4v, mp4)).isEmpty())
    }

    @Test
    fun duplicateHashWithConflictingExactDimensionsFailsClosed() {
        val hd = rendition(providerHash = "same-hash", width = 1280, height = 720)
        val fhd = rendition(providerHash = "same-hash", width = 1920, height = 1080)

        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(hd, fhd)).isEmpty())
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(fhd, hd)).isEmpty())
    }

    @Test
    fun semanticHashCaseAliasesReconcileAsOneGroup() {
        val upper = rendition(providerHash = "ABC", bitrate = 1_000_000L)
        val lower = rendition(providerHash = "abc", bitrate = 2_000_000L)

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(upper, lower))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(lower, upper))

        assertSame(lower, forward.single().rendition)
        assertSame(lower, reversed.single().rendition)
    }

    @Test
    fun semanticHashWhitespaceAndCaseAliasesReconcileAsOneGroup() {
        val spaced = rendition(providerHash = " ABC ", filesize = 100L)
        val canonical = rendition(providerHash = "abc", filesize = 200L)

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(spaced, canonical))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(canonical, spaced))

        assertSame(canonical, forward.single().rendition)
        assertSame(canonical, reversed.single().rendition)
    }

    @Test
    fun semanticHashAliasesWithConflictingContainersFailClosed() {
        val mp4 = rendition(providerHash = "ABC", containerFamily = "mp4")
        val m4v = rendition(providerHash = " abc ", containerFamily = "m4v")

        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(mp4, m4v)).isEmpty())
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(m4v, mp4)).isEmpty())
    }

    @Test
    fun semanticHashAliasesWithConflictingDimensionsFailClosed() {
        val hd = rendition(providerHash = "ABC", width = 1280, height = 720)
        val fhd = rendition(providerHash = " abc ", width = 1920, height = 1080)

        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(hd, fhd)).isEmpty())
        assertTrue(VideoDownloadRenditionOptions.project(videoRef, listOf(fhd, hd)).isEmpty())
    }

    @Test
    fun compatibleSemanticHashAliasesChooseSameExactRepresentativeUnderReversal() {
        val spaced = rendition(providerHash = " ABC ")
        val lower = rendition(providerHash = "abc")

        assertReversalSelectsSameExactRendition(spaced, lower)
    }

    @Test
    fun bitrateNullAndExplicitZeroChooseSameExactRepresentativeUnderReversal() {
        val absent = rendition(providerHash = "same-hash", bitrate = null)
        val explicitZero = rendition(providerHash = "same-hash", bitrate = 0L)

        assertReversalSelectsSameExactRendition(absent, explicitZero)
    }

    @Test
    fun filesizeNullAndExplicitZeroChooseSameExactRepresentativeUnderReversal() {
        val absent = rendition(providerHash = "same-hash", filesize = null)
        val explicitZero = rendition(providerHash = "same-hash", filesize = 0L)

        assertReversalSelectsSameExactRendition(absent, explicitZero)
    }

    @Test
    fun nullableNumericStructuralTieBreakDoesNotDependOnEncounterOrderWhenPriorFieldsTie() {
        val bitrateAbsent = rendition(
            providerHash = "same-hash",
            bitrate = null,
            filesize = 0L,
            providerTier = "hd",
            containerFamily = "mp4",
        )
        val bitrateZero = bitrateAbsent.copy(bitrate = 0L)
        assertReversalSelectsSameExactRendition(bitrateAbsent, bitrateZero)

        val filesizeAbsent = rendition(
            providerHash = "same-hash",
            bitrate = 0L,
            filesize = null,
            providerTier = "hd",
            containerFamily = "mp4",
        )
        val filesizeZero = filesizeAbsent.copy(filesize = 0L)
        assertReversalSelectsSameExactRendition(filesizeAbsent, filesizeZero)
    }

    @Test
    fun normalizedHashAliasesDoNotSurviveAsIndependentDimensionCandidates() {
        val hdAlias = rendition(providerHash = "ABC", width = 1280, height = 720)
        val fhdAlias = rendition(providerHash = " abc ", width = 1920, height = 1080)
        val independent = rendition(providerHash = "independent", width = 640, height = 360)

        val options = VideoDownloadRenditionOptions.project(
            videoRef,
            listOf(hdAlias, independent, fhdAlias),
        )

        assertEquals(listOf(independent), options.map { it.rendition })
    }

    @Test
    fun reconciliationStructuralOrderSeparatesEveryRemainingDifferentiatingField() {
        val base = rendition(
            providerHash = "ABC",
            bitrate = 0L,
            filesize = 0L,
            providerTier = "hd",
            containerFamily = "mp4",
        )
        val adversarialPairs = listOf(
            base to base.copy(providerTier = "sd"),
            base.copy(bitrate = null) to base,
            base.copy(filesize = null) to base,
            base to base.copy(providerHash = "abc"),
            base.copy(containerFamily = null) to base,
            base to base.copy(containerFamily = "MP4"),
        )

        adversarialPairs.forEach { (first, second) ->
            assertTrue(first != second)
            assertReversalSelectsSameExactRendition(first, second)
        }
    }

    @Test
    fun differentHashesAtSameDimensionsRemainDeterministicAfterHashCanonicalization() {
        val zHash = rendition(providerHash = "z-hash", bitrate = 2_000_000L, filesize = 100L)
        val aHash = rendition(providerHash = "a-hash", bitrate = 2_000_000L, filesize = 100L)
        val zDuplicate = zHash.copy()

        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(zHash, aHash, zDuplicate))
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(zDuplicate, aHash, zHash))

        assertSame(aHash, forward.single().rendition)
        assertEquals(forward, reversed)
    }

    @Test
    fun sameHeightDifferentWidthsRemainSeparateAndUseDimensionLabelsOnCollision() {
        val narrow = rendition(width = 1280, height = 720, providerHash = "1280x720")
        val wide = rendition(width = 1440, height = 720, providerHash = "1440x720")

        val options = VideoDownloadRenditionOptions.project(videoRef, listOf(narrow, wide))

        assertEquals(listOf("1440×720", "1280×720"), options.map { it.label })
        assertEquals(listOf("1440x720", "1280x720"), options.map { it.rendition.providerHash })
    }

    @Test
    fun duplicateStandardLabelsAreDisambiguatedWithoutMergingExactRenditions() {
        val standard = rendition(width = 1280, height = 720, providerHash = "standard-720")
        val alternate = rendition(width = 960, height = 720, providerHash = "alternate-720")

        val options = VideoDownloadRenditionOptions.project(videoRef, listOf(standard, alternate))

        assertEquals(listOf("1280×720", "960×720"), options.map { it.label })
        assertSame(standard, options.single { it.rendition === standard }.rendition)
        assertSame(alternate, options.single { it.rendition === alternate }.rendition)
    }

    @Test
    fun inputOrderingDoesNotChangeOptionsOrSelectedRepresentative() {
        val choices = listOf(
            rendition(width = 1280, height = 720, bitrate = 1L, filesize = 1L, providerHash = "lower"),
            rendition(width = 1280, height = 720, bitrate = 2L, filesize = 1L, providerHash = "higher"),
            rendition(width = 1920, height = 1080, providerHash = "1080"),
        )

        val original = VideoDownloadRenditionOptions.project(videoRef, choices)
        val reversed = VideoDownloadRenditionOptions.project(videoRef, choices.reversed())

        assertEquals(original, reversed)
        assertEquals(listOf("1080", "higher"), original.map { it.rendition.providerHash })
    }

    @Test
    fun projectorHasNoSourceResolutionDependency() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/VideoDownloadRenditionOptions.kt",
        ).readText()

        assertTrue(source.contains("isNullOrBlank"))
        assertTrue(source.contains("VideoRendition"))
        assertTrue("VideoSourceRepository" !in source)
        assertTrue("downurl" !in source)
        assertTrue("backupdownurl" !in source)
        assertTrue(!source.contains("cdn", ignoreCase = true))
        assertTrue(!source.contains("resolve", ignoreCase = true))
        assertTrue("VideoDownloadTransferRuntime" !in source)
        assertTrue("videoContainerMapping" !in source)
        assertTrue(!source.contains("effective size", ignoreCase = true))
    }

    private fun assertReversalSelectsSameExactRendition(first: VideoRendition, second: VideoRendition) {
        val forward = VideoDownloadRenditionOptions.project(videoRef, listOf(first, second)).single()
        val reversed = VideoDownloadRenditionOptions.project(videoRef, listOf(second, first)).single()

        assertSame(forward.rendition, reversed.rendition)
        assertTrue(forward.rendition === first || forward.rendition === second)
    }

    private fun rendition(
        videoRef: RemoteCatalogRef = this.videoRef,
        codecFamily: String = "AVC_H264",
        providerTier: String? = "hd",
        width: Int? = 1280,
        height: Int? = 720,
        bitrate: Long? = 2_000_000L,
        filesize: Long? = 100L,
        providerHash: String? = "hash",
        containerFamily: String? = null,
    ) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = codecFamily,
        providerTier = providerTier,
        width = width,
        height = height,
        bitrate = bitrate,
        filesize = filesize,
        providerHash = providerHash,
        containerFamily = containerFamily,
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoDownloadRenditionChooserBehaviorTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun selectionIsExclusiveAndOnlyExplicitConfirmSubmitsExactRenditionOnce() {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "chooser-video")
        val options = VideoDownloadRenditionOptions.project(ref, listOf(
            rendition(ref, 1920, 1080, "hash-1080"),
            rendition(ref, 1280, 720, "hash-720"),
        ))
        val submitted = mutableListOf<ExactRenditionOption>()
        composeRule.setContent {
            VideoDownloadRenditionChooser(options = options, onSelect = { submitted += it }, onDismiss = {})
        }

        composeRule.onNodeWithText("下载").assertIsNotEnabled()
        composeRule.onNodeWithText("1080p").assertIsNotSelected()
        composeRule.onNodeWithText("720p").assertIsNotSelected()

        composeRule.onNodeWithText("1080p").performClick()
        composeRule.onNodeWithText("1080p").assertIsSelected()
        composeRule.onNodeWithText("720p").assertIsNotSelected()
        assertEquals(emptyList<ExactRenditionOption>(), submitted)

        composeRule.onNodeWithText("720p").performClick()
        composeRule.onNodeWithText("1080p").assertIsNotSelected()
        composeRule.onNodeWithText("720p").assertIsSelected()
        assertEquals(emptyList<ExactRenditionOption>(), submitted)

        composeRule.onNodeWithText("下载").performClick()
        assertEquals(listOf(options.single { it.label == "720p" }), submitted)
    }

    private fun rendition(ref: RemoteCatalogRef, width: Int, height: Int, hash: String) = VideoRendition(
        videoRef = ref,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = width,
        height = height,
        bitrate = 1_000_000L,
        filesize = 8L,
        providerHash = hash,
        containerFamily = "mp4",
    )
}
