package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.database.MatrixCursor
import android.database.Cursor
import android.database.CursorWrapper
import android.provider.MediaStore
import com.wenking.samoyedmusic.feature.localmusic.KGM_MAGIC
import com.wenking.samoyedmusic.feature.localmusic.KUGOU_DESCRIPTOR_SIZE
import com.wenking.samoyedmusic.feature.localmusic.KgmRandomAccessSource
import com.wenking.samoyedmusic.feature.localmusic.KugouProtectedDescriptor
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerFamily
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerUnreadableReason
import com.wenking.samoyedmusic.feature.localmusic.domain.AssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationRejection
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.durationEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.evaluateEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.reconcileLocalAssets
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaStoreAudioDiscoveryAdapterTest {
    @Test
    fun mediaStoreAssetLocationProducesExactContentUriAcceptedByLocalPlaybackContext() {
        val location = mediaStoreAudioContentUri(MediaStoreAssetKey("external_primary", 7L))

        assertEquals("content://media/external_primary/audio/media/7", location)
        assertEquals(location, PlaybackSourceContext.LocalMediaLocation(location).location)
    }

    @Test
    fun concreteVolumesProduceStructuredIdentityAndIgnoreAggregateAndInternalViews() {
        val gateway = FakeGateway(
            currentVolumes = setOf(
                MediaStore.VOLUME_EXTERNAL,
                MediaStore.VOLUME_INTERNAL,
                "external_primary",
                "0123-4567",
            ),
            rowsByVolume = mapOf(
                "external_primary" to listOf(row(id = 7L)),
                "0123-4567" to listOf(row(id = 7L)),
            ),
        )

        val result = adapter(gateway).discover()

        assertEquals(
            setOf(
                MediaStoreAssetKey("external_primary", 7L),
                MediaStoreAssetKey("0123-4567", 7L),
            ),
            result.discoveredAssets.mapTo(hashSetOf()) { it.key },
        )
        assertEquals(2, result.discoveredAssets.map { it.key }.distinct().size)
        assertEquals(setOf("external_primary", "0123-4567"), gateway.queriedVolumes)
    }

    @Test
    fun contentUriUsesConcreteVolumeAndMediaStoreId() {
        val mapped = mapper().map("0123-4567", row(id = 91L))

        assertEquals(
            "content://media/0123-4567/audio/media/91",
            mapped.contentUri.value,
        )
    }

    @Test
    fun cursorMappingPreservesAvailableAndMissingMetadataTruthfully() {
        val cursor = MatrixCursor(AUDIO_PROJECTION)
        cursor.addRow(
            Array<Any?>(AUDIO_PROJECTION.size) { index ->
                val column = AUDIO_PROJECTION[index]
                when (column) {
                    MediaStore.Audio.Media._ID -> 12L
                    MediaStore.Audio.Media.TITLE -> "Cursor title"
                    MediaStore.Audio.Media.ARTIST -> MediaStore.UNKNOWN_STRING
                    MediaStore.Audio.Media.ALBUM -> null
                    MediaStore.Audio.Media.DISPLAY_NAME -> "cursor.flac"
                    MediaStore.Audio.Media.DURATION -> 61_000L
                    MediaStore.Audio.Media.MIME_TYPE -> "audio/flac"
                    MediaStore.Audio.Media.SIZE -> 4_096L
                    MediaStore.Audio.Media.RELATIVE_PATH -> "Music/Live/"
                    MediaStore.Audio.Media.IS_MUSIC -> 1
                    else -> 0
                }
            },
        )
        assertTrue(cursor.moveToFirst())

        val mapped = mapper().map("external_primary", cursor.readAudioRow())

        assertEquals("Cursor title", mapped.title)
        assertNull(mapped.artist)
        assertNull(mapped.album)
        assertEquals("cursor.flac", mapped.fileName)
        assertEquals("audio/flac", mapped.mimeType)
        assertEquals(4_096L as Long?, mapped.sizeBytes)
        assertEquals("Music/Live/", mapped.folderScope.relativePath)
        assertEquals(FolderCategory.Music, mapped.folderScope.category)
    }

    @Test
    fun malformedRequiredRowIsSkippedWithoutDiscardingNeighboringRows() {
        val cursor = MatrixCursor(AUDIO_PROJECTION)
        cursor.addRow(cursorRow(id = 1L, displayName = "first.mp3", mimeType = "audio/mpeg"))
        cursor.addRow(cursorRow(id = "not-a-long", displayName = "broken.mp3", mimeType = "audio/mpeg"))
        cursor.addRow(cursorRow(id = 3L, displayName = "third.mp3", mimeType = "audio/mpeg"))

        val rows = readAudioRows(cursor)

        assertEquals(listOf(1L, 3L), rows.rows.map(MediaStoreAudioRow::mediaStoreId))
        assertEquals(listOf(RowDiscoveryIssue.MalformedRow(1)), rows.rowIssues)
    }

    @Test
    fun malformedIdContentRemainsSuccessfulVolumeAndPreservesNeighboringRows() {
        val cursor = MatrixCursor(AUDIO_PROJECTION).apply {
            addRow(cursorRow(id = 1L, displayName = "first.mp3", mimeType = "audio/mpeg"))
            addRow(cursorRow(id = "not-a-long", displayName = "broken.mp3", mimeType = "audio/mpeg"))
            addRow(cursorRow(id = 3L, displayName = "third.mp3", mimeType = "audio/mpeg"))
        }

        val result = adapter(CursorGateway { cursor }).discover()
        val volume = result.volumes.single() as VolumeDiscoveryResult.Success

        assertEquals(listOf(1L, 3L), volume.assets.map { it.key.mediaStoreId })
        assertEquals(listOf(RowDiscoveryIssue.MalformedRow(1)), volume.rowIssues)
        assertFalse(result.volumes.any { it is VolumeDiscoveryResult.Failure })
    }

    @Test
    fun requiredGetterSecurityExceptionEscapesRowLayerAsPermissionDenied() {
        val cursor = ThrowingCursor(
            delegate = singleRowCursor(),
            failurePoint = CursorFailurePoint.RequiredIdGetter,
            failure = SecurityException("required getter denied"),
        )

        val result = adapter(CursorGateway { cursor }).discover()

        assertEquals(
            VolumeDiscoveryResult.Failure("external_primary", VolumeFailureKind.PermissionDenied),
            result.volumes.single(),
        )
    }

    @Test
    fun optionalGetterSecurityExceptionEscapesRowLayerAsPermissionDenied() {
        val cursor = ThrowingCursor(
            delegate = singleRowCursor(),
            failurePoint = CursorFailurePoint.OptionalTitleGetter,
            failure = SecurityException("optional getter denied"),
        )

        val result = adapter(CursorGateway { cursor }).discover()

        assertEquals(
            VolumeDiscoveryResult.Failure("external_primary", VolumeFailureKind.PermissionDenied),
            result.volumes.single(),
        )
    }

    @Test
    fun unexpectedGetterRuntimeExceptionEscapesRowLayerAsQueryFailed() {
        val cursor = ThrowingCursor(
            delegate = singleRowCursor(),
            failurePoint = CursorFailurePoint.RequiredIdGetter,
            failure = IllegalStateException("provider getter failure"),
        )

        val result = adapter(CursorGateway { cursor }).discover()

        assertEquals(
            VolumeDiscoveryResult.Failure("external_primary", VolumeFailureKind.QueryFailed),
            result.volumes.single(),
        )
    }

    @Test
    fun moveToNextRuntimeExceptionEscapesRowLayerAsQueryFailed() {
        val cursor = ThrowingCursor(
            delegate = singleRowCursor(),
            failurePoint = CursorFailurePoint.MoveToNext,
            failure = IllegalStateException("cursor iteration failure"),
        )

        val result = adapter(CursorGateway { cursor }).discover()

        assertEquals(
            VolumeDiscoveryResult.Failure("external_primary", VolumeFailureKind.QueryFailed),
            result.volumes.single(),
        )
    }

    @Test
    fun categoryMappingCombinesFlagsAndRelativePathWithoutCreatingFilePaths() {
        val cases = listOf(
            row(relativePath = "Music/Artist/", isMusic = true) to FolderCategory.Music,
            row(relativePath = "Download/", isMusic = true) to FolderCategory.Download,
            row(relativePath = "Podcasts/", isMusic = true) to FolderCategory.Podcasts,
            row(relativePath = "Any/", isRingtone = true) to FolderCategory.Ringtones,
            row(relativePath = "Any/", isNotification = true) to FolderCategory.Notifications,
            row(relativePath = "Any/", isAlarm = true) to FolderCategory.Alarms,
            row(relativePath = "Any/", isRecording = true) to FolderCategory.Recordings,
            row(relativePath = "Any/", isAudiobook = true) to FolderCategory.Audiobooks,
            row(relativePath = "Any/", isPodcast = true) to FolderCategory.Podcasts,
            row(relativePath = "Unclassified/Subfolder/", isMusic = false) to FolderCategory.Other,
        )

        cases.forEach { (source, expected) ->
            assertEquals(expected, classifyFolderCategory(source))
        }
        val mapped = mapper().map("external_primary", cases.first().first)
        assertEquals("Music/Artist/", mapped.folderScope.relativePath)
        assertFalse(mapped.folderScope.relativePath!!.startsWith('/'))
    }

    @Test
    fun nonmusicCategoriesRemainDiscoverableButDefaultDisabled() {
        val nonmusic = listOf(
            FolderCategory.Ringtones,
            FolderCategory.Notifications,
            FolderCategory.Alarms,
            FolderCategory.Recordings,
            FolderCategory.Audiobooks,
            FolderCategory.Podcasts,
            FolderCategory.Other,
        )

        nonmusic.forEachIndexed { index, category ->
            val source = when (category) {
                FolderCategory.Ringtones -> row(id = index.toLong(), isRingtone = true)
                FolderCategory.Notifications -> row(id = index.toLong(), isNotification = true)
                FolderCategory.Alarms -> row(id = index.toLong(), isAlarm = true)
                FolderCategory.Recordings -> row(id = index.toLong(), isRecording = true)
                FolderCategory.Audiobooks -> row(id = index.toLong(), isAudiobook = true)
                FolderCategory.Podcasts -> row(id = index.toLong(), isPodcast = true)
                FolderCategory.Other -> row(
                    id = index.toLong(),
                    relativePath = "Other/",
                    isMusic = false,
                )
                else -> error("not a nonmusic test category")
            }
            val mapped = mapper().map("external_primary", source)
            assertEquals(category, mapped.folderScope.category)
            assertFalse(FolderPolicy.Default.includes(mapped.folderScope))
        }
    }

    @Test
    fun mediaStoreDurationHonorsExactEligibilityBoundaryWithoutFallback() {
        var fallbackCalls = 0
        val mapper = mapper(durationFallback = {
            fallbackCalls++
            70_000L
        })

        val short = mapper.map("external_primary", row(id = 1L, durationMs = 59_999L))
        val accepted = mapper.map("external_primary", row(id = 2L, durationMs = 60_000L))

        assertEquals(
            DurationEligibility.Rejected(DurationRejection.TooShort(59_999L)),
            durationEligibility(short.durationMs),
        )
        assertEquals(DurationEligibility.Eligible, durationEligibility(accepted.durationMs))
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun invalidPrimaryDurationUsesAtMostOneReadOnlyFallback() {
        var fallbackCalls = 0
        val mapped = mapper(durationFallback = {
            fallbackCalls++
            60_000L
        }).map("external_primary", row(durationMs = 0L))

        assertEquals(60_000L, mapped.durationMs)
        assertEquals(1, fallbackCalls)
        assertEquals(DurationEligibility.Eligible, durationEligibility(mapped.durationMs))
    }

    @Test
    fun unresolvedDurationRemainsUnknownAndNeverBecomesEligible() {
        var fallbackCalls = 0
        val mapped = mapper(durationFallback = {
            fallbackCalls++
            null
        }).map("external_primary", row(durationMs = null))

        assertNull(mapped.durationMs)
        assertEquals(1, fallbackCalls)
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.Unknown),
            durationEligibility(mapped.durationMs),
        )
        assertFalse(evaluateEligibility(mapped).isEligible)
    }

    @Test
    fun wmaAndUnrecognizedFormatsRemainUnknownWithoutPlaybackClaims() {
        var decoderChecks = 0
        val evidence: (String) -> DecoderEvidence = {
            decoderChecks++
            DecoderEvidence.Available
        }

        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability("audio/x-ms-wma", "track.wma", evidence),
        )
        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability("audio/x-custom", "track.custom", evidence),
        )
        assertEquals(0, decoderChecks)
    }

    @Test
    fun extensionAloneNeverEstablishesSupportedPlaybackCapability() {
        var decoderChecks = 0
        val evidence: (String) -> DecoderEvidence = {
            decoderChecks++
            DecoderEvidence.Available
        }

        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability(null, "track.m4a", evidence),
        )
        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability("application/octet-stream", "track.mp3", evidence),
        )
        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability(null, "track.unknown", evidence),
        )
        assertEquals(0, decoderChecks)
    }

    @Test
    fun ordinarySupportedMimeRegressionMatrixRemainsUnchanged() {
        val cases = listOf(
            Triple("audio/mpeg", "ordinary.mp3", FormatEligibility.Supported),
            Triple("audio/flac", "ordinary.flac", FormatEligibility.Supported),
            Triple("audio/mp4", "ordinary.m4a", FormatEligibility.Supported),
            Triple("audio/ogg", "ordinary.ogg", FormatEligibility.Supported),
            Triple("audio/opus", "ordinary.opus", FormatEligibility.Supported),
            Triple("audio/wav", "ordinary.wav", FormatEligibility.Supported),
        )

        cases.forEach { (mimeType, displayName, expected) ->
            assertEquals(
                expected,
                classifyFormatCapability(mimeType, displayName) { DecoderEvidence.Available },
            )
        }
    }

    @Test
    fun supportedMimeStillUsesTruthfulDecoderEvidenceWhereRequired() {
        assertEquals(
            FormatEligibility.Supported,
            classifyFormatCapability("audio/mpeg", "track.mp3") { DecoderEvidence.Available },
        )
        assertEquals(
            FormatEligibility.Unknown,
            classifyFormatCapability("audio/mpeg", "track.mp3") { DecoderEvidence.Unknown },
        )
    }

    @Test
    fun transformedInnerFormatSniffDistinguishesSupportedStandardContainers() {
        val fixtures = listOf(
            byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0) to
                StandardAudioFormat.Mp3,
            byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) to
                StandardAudioFormat.Mp3,
            "fLaC\u0000\u0000".toByteArray() to StandardAudioFormat.Flac,
            ("OggS" + "\u0000".repeat(24) + "\u0001vorbis").toByteArray() to
                StandardAudioFormat.Vorbis,
            ("OggS" + "\u0000".repeat(24) + "OpusHead").toByteArray() to
                StandardAudioFormat.Opus,
            byteArrayOf(
                'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
                0, 0, 0, 0,
                'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(),
            ) to StandardAudioFormat.Wav,
        )

        fixtures.forEach { (prefix, expected) ->
            assertEquals(expected, sniffStandardAudioFormat(prefix))
            assertEquals(
                FormatEligibility.Supported,
                classifySniffedStandardFormat(prefix) { DecoderEvidence.Available },
            )
        }
        assertNull(sniffStandardAudioFormat("OggS unknown codec".toByteArray()))
        assertEquals(
            FormatEligibility.Unknown,
            classifySniffedStandardFormat("not audio".toByteArray()) { DecoderEvidence.Available },
        )
    }

    @Test
    fun sniffedCodecUsesTheSameDecoderEvidenceAuthorityAsMimeClassification() {
        val flac = "fLaC\u0000\u0000".toByteArray()

        assertEquals(
            FormatEligibility.Unsupported,
            classifySniffedStandardFormat(flac) { DecoderEvidence.Unavailable },
        )
        assertEquals(
            FormatEligibility.Unknown,
            classifySniffedStandardFormat(flac) { DecoderEvidence.Unknown },
        )
    }

    @Test
    fun kgmContentTruthOverridesMisleadingFlacMimeAndPreservesOriginalIdentity() {
        var ordinaryDurationFallbackCalls = 0
        val descriptor = supportedDescriptor()
        val mapped = mapper(
            durationFallback = {
                ordinaryDurationFallbackCalls++
                70_000L
            },
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(descriptor),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                )
            },
        ).map(
            "external_primary",
            row(
                id = 41L,
                displayName = "real_MQ.kgm.flac",
                mimeType = "audio/flac",
                durationMs = 61_000L,
            ),
        )

        assertEquals(MediaStoreAssetKey("external_primary", 41L), mapped.key)
        assertEquals("content://media/external_primary/audio/media/41", mapped.contentUri.value)
        assertEquals(FormatEligibility.Supported, mapped.formatEligibility)
        assertEquals(ProtectedContainerProbeResult.KugouProtected(descriptor), mapped.protectedContainerProbe)
        assertEquals(0, ordinaryDurationFallbackCalls)
    }

    @Test
    fun realKgmDiscoveryUsesTransformedMp3TruthInsteadOfMisleadingFlacMime() {
        val source = ByteArraySource(syntheticKgmV3Slot1WithMp3Prefix())
        val decoderMimes = mutableListOf<String>()
        val inspector = KugouProtectedContainerInspector(
            sourceOpener = { contentUri ->
                assertEquals(
                    "content://media/external_primary/audio/media/73",
                    contentUri.value,
                )
                source
            },
            transformedDurationProbe = { error("positive MediaStore duration should avoid metadata fallback") },
        )
        val adapter = MediaStoreAudioDiscoveryAdapter(
            gateway = FakeGateway(
                currentVolumes = setOf("external_primary"),
                rowsByVolume = mapOf(
                    "external_primary" to listOf(
                        row(
                            id = 73L,
                            displayName = "integration.kgm.flac",
                            mimeType = "audio/flac",
                            durationMs = 61_000L,
                        ),
                    ),
                ),
            ),
            assetMapper = mapper(
                decoderEvidence = { codecMime ->
                    decoderMimes += codecMime
                    DecoderEvidence.Available
                },
                protectedContainerInspector = inspector,
            ),
        )

        val discovered = adapter.discover().discoveredAssets.single()
        val protected = discovered.protectedContainerProbe as ProtectedContainerProbeResult.KugouProtected

        assertEquals(ProtectedContainerFamily.Kgm, protected.descriptor.family)
        assertEquals(ProtectedContainerCapability.SupportedV3Slot1, protected.descriptor.capability)
        assertEquals(FormatEligibility.Supported, discovered.formatEligibility)
        assertEquals(listOf("audio/mpeg"), decoderMimes)
        assertEquals("integration.kgm.flac", discovered.fileName)
        assertEquals("flac", discovered.declaredFormat)
        assertEquals("audio/flac", discovered.mimeType)
        assertTrue(source.reads.contains(0L to KUGOU_DESCRIPTOR_SIZE))
        assertTrue(source.reads.contains(1_024L to 64))
        assertTrue(source.closed)
    }

    @Test
    fun unsupportedKgmNeverFallsThroughToOrdinaryFlacClassification() {
        var ordinaryDurationFallbackCalls = 0
        val descriptor = supportedDescriptor().copy(
            cryptoSlot = 2L,
            capability = ProtectedContainerCapability.UnsupportedVariant(3L, 2L),
        )
        val mapped = mapper(
            durationFallback = {
                ordinaryDurationFallbackCalls++
                70_000L
            },
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(descriptor),
                )
            },
        ).map(
            "external_primary",
            row(
                displayName = "unsupported.kgm.flac",
                mimeType = "audio/flac",
                durationMs = null,
            ),
        )

        assertEquals(FormatEligibility.Unsupported, mapped.formatEligibility)
        assertNull(mapped.durationMs)
        assertFalse(evaluateEligibility(mapped).isEligible)
        assertEquals(0, ordinaryDurationFallbackCalls)
    }

    @Test
    fun fakeKgmExtensionWithoutProtectedMagicFallsBackToExistingStandardAuthority() {
        var inspectorCalls = 0
        val mapped = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                inspectorCalls++
                ProtectedContainerInspection(ProtectedContainerProbeResult.NotProtected)
            },
        ).map(
            "external_primary",
            row(displayName = "fake.kgm.flac", mimeType = "audio/flac"),
        )

        assertEquals(1, inspectorCalls)
        assertEquals(FormatEligibility.Supported, mapped.formatEligibility)
        assertNull(mapped.protectedContainerProbe)
    }

    @Test
    fun supportedKgmUsesTransformedMetadataDurationOnlyWhenPrimaryDurationIsInvalid() {
        val durationRequests = mutableListOf<Boolean>()
        var ordinaryDurationFallbackCalls = 0
        val inspector = ProtectedContainerInspector { _, _, _, needsDuration ->
            durationRequests += needsDuration
            ProtectedContainerInspection(
                probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                transformedPrefix = byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()),
                transformedDurationMs = if (needsDuration) 60_000L else null,
            )
        }
        val mapper = mapper(
            durationFallback = {
                ordinaryDurationFallbackCalls++
                90_000L
            },
            protectedContainerInspector = inspector,
        )

        val withPrimary = mapper.map(
            "external_primary",
            row(id = 1L, displayName = "one.kgm", durationMs = 70_000L),
        )
        val withTransformedFallback = mapper.map(
            "external_primary",
            row(id = 2L, displayName = "two.kgm", durationMs = 0L),
        )

        assertEquals(70_000L, withPrimary.durationMs)
        assertEquals(60_000L, withTransformedFallback.durationMs)
        assertEquals(listOf(false, true), durationRequests)
        assertEquals(0, ordinaryDurationFallbackCalls)
    }

    @Test
    fun supportedKgmWithUnknownTransformedDurationFailsClosed() {
        val mapped = mapper(
            durationFallback = { 90_000L },
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                    transformedDurationMs = null,
                )
            },
        ).map(
            "external_primary",
            row(displayName = "unknown-duration.kgm", durationMs = null),
        )

        assertNull(mapped.durationMs)
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.Unknown),
            durationEligibility(mapped.durationMs),
        )
        assertFalse(evaluateEligibility(mapped).isEligible)
    }

    @Test
    fun protectedSourceSecurityFailureBecomesVolumePermissionFailure() {
        val adapter = MediaStoreAudioDiscoveryAdapter(
            gateway = FakeGateway(
                currentVolumes = setOf("external_primary"),
                rowsByVolume = mapOf(
                    "external_primary" to listOf(row(displayName = "denied.kgm")),
                ),
            ),
            assetMapper = mapper(
                protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                    throw SecurityException("denied")
                },
            ),
        )

        assertEquals(
            VolumeDiscoveryResult.Failure("external_primary", VolumeFailureKind.PermissionDenied),
            adapter.discover().volumes.single(),
        )
    }

    @Test
    fun transformedMetadataOverridesMediaStorePerFieldAndPreservesIdentity() {
        val mapped = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                    transformedMetadata = TransformedAudioMetadata(
                        title = "嵐の中で輝いて",
                        artist = null,
                        album = "機動戦士ガンダム 第08MS小隊",
                    ),
                )
            },
        ).map(
            "external_primary",
            row(
                id = 93L,
                displayName = "raw_name_MQ.kgm.flac",
                title = "MediaStore title",
                artist = "MediaStore artist",
                album = "MediaStore album",
            ),
        )

        assertEquals(MediaStoreAssetKey("external_primary", 93L), mapped.key)
        assertEquals("content://media/external_primary/audio/media/93", mapped.contentUri.value)
        assertEquals("嵐の中で輝いて", mapped.title)
        assertEquals("MediaStore artist", mapped.artist)
        assertEquals("機動戦士ガンダム 第08MS小隊", mapped.album)
    }

    @Test
    fun blankOrMissingEmbeddedFieldsNeverEraseCredibleMediaStoreMetadata() {
        val mapped = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                    transformedMetadata = TransformedAudioMetadata(
                        title = "   ",
                        artist = MediaStore.UNKNOWN_STRING,
                        album = null,
                    ),
                )
            },
        ).map(
            "external_primary",
            row(
                title = "Good title",
                artist = "Good artist",
                album = "Good album",
                displayName = "fallback.kgm",
            ),
        )

        assertEquals("Good title", mapped.title)
        assertEquals("Good artist", mapped.artist)
        assertEquals("Good album", mapped.album)
    }

    @Test
    fun acceptedRetrieverParserFailureFallsBackToMediaStoreMetadataPerField() {
        val source = ByteArraySource(syntheticKgmV3Slot1WithMp3Prefix())
        val inspector = KugouProtectedContainerInspector(
            sourceOpener = { source },
            transformedDurationProbe = { error("positive MediaStore duration must remain authoritative") },
            transformedMetadataProbe = { dataSource ->
                probeTransformedMetadata(dataSource) {
                    throw RuntimeException("retriever rejected malformed embedded metadata")
                }
            },
        )

        val mapped = mapper(protectedContainerInspector = inspector).map(
            "external_primary",
            row(
                id = 94L,
                displayName = "fallback.kgm.flac",
                title = "MediaStore title",
                artist = "MediaStore artist",
                album = "MediaStore album",
                durationMs = 61_000L,
            ),
        )

        assertEquals("MediaStore title", mapped.title)
        assertEquals("MediaStore artist", mapped.artist)
        assertEquals("MediaStore album", mapped.album)
    }

    @Test
    fun exactLowercaseNullSentinelFallsBackButOtherCaseVariantsRemainLegitimateMetadata() {
        fun mapWithEmbeddedTitle(title: String) = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                    transformedMetadata = TransformedAudioMetadata(title = title),
                )
            },
        ).map(
            "external_primary",
            row(
                title = "MediaStore fallback",
                displayName = "fallback.kgm",
            ),
        )

        assertEquals("MediaStore fallback", mapWithEmbeddedTitle("null").title)
        assertEquals("Null", mapWithEmbeddedTitle("Null").title)
        assertEquals("NULL", mapWithEmbeddedTitle("NULL").title)
    }

    @Test
    fun filenameFallbackSuppliesTitleOnlyAndDoesNotInventArtistOrAlbumOrStripQualitySuffix() {
        val mapped = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(
                    probeResult = ProtectedContainerProbeResult.KugouProtected(supportedDescriptor()),
                    transformedPrefix = "fLaC\u0000\u0000".toByteArray(),
                    transformedMetadata = null,
                )
            },
        ).map(
            "external_primary",
            row(
                displayName = "Westlife - My Love_MQ.kgm.flac",
                title = null,
                artist = null,
                album = null,
            ),
        )

        assertEquals("Westlife - My Love_MQ", mapped.title)
        assertNull(mapped.artist)
        assertNull(mapped.album)
    }

    @Test
    fun ordinaryMediaStoreAudioNeverInvokesProtectedTransformedExtraction() {
        var inspectorCalls = 0
        val mapped = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                inspectorCalls++
                error("ordinary audio must not enter KGM transformed extraction")
            },
        ).map(
            "external_primary",
            row(
                displayName = "普通歌曲.mp3",
                title = "普通歌曲",
                artist = "歌手",
                album = "专辑",
            ),
        )

        assertEquals(0, inspectorCalls)
        assertEquals("普通歌曲", mapped.title)
        assertEquals("歌手", mapped.artist)
        assertEquals("专辑", mapped.album)
    }

    @Test
    fun malformedKgmCandidateRemainsIneligibleWithoutDiscardingNeighborRows() {
        val malformed = ProtectedContainerProbeResult.Unreadable(
            family = ProtectedContainerFamily.Kgm,
            reason = ProtectedContainerUnreadableReason.MalformedDescriptor,
        )
        val mapper = mapper(
            protectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
                ProtectedContainerInspection(malformed)
            },
        )
        val adapter = MediaStoreAudioDiscoveryAdapter(
            gateway = FakeGateway(
                currentVolumes = setOf("external_primary"),
                rowsByVolume = mapOf(
                    "external_primary" to listOf(
                        row(id = 1L),
                        row(id = 2L, displayName = "broken.kgm.flac", mimeType = "audio/flac"),
                        row(id = 3L),
                    ),
                ),
            ),
            assetMapper = mapper,
        )

        val volume = adapter.discover().volumes.single() as VolumeDiscoveryResult.Success

        assertEquals(listOf(1L, 2L, 3L), volume.assets.map { it.key.mediaStoreId })
        assertEquals(FormatEligibility.Unsupported, volume.assets[1].formatEligibility)
        assertEquals(malformed, volume.assets[1].protectedContainerProbe)
    }

    @Test
    fun oneVolumeFailurePreservesOtherDiscoveriesAndUnavailableVolumeTruth() {
        val gateway = FakeGateway(
            currentVolumes = setOf("external_primary", "0123-4567"),
            rowsByVolume = mapOf("external_primary" to listOf(row(id = 1L))),
            failingVolumes = setOf("0123-4567"),
        )

        val result = adapter(gateway).discover(
            previouslyKnownVolumes = setOf("external_primary", "0123-4567", "DEAD-BEEF"),
        )

        assertEquals(listOf(MediaStoreAssetKey("external_primary", 1L)), result.discoveredAssets.map { it.key })
        assertTrue(result.isPartialSuccess)
        assertTrue(result.volumes.any {
            it == VolumeDiscoveryResult.Failure("0123-4567", VolumeFailureKind.QueryFailed)
        })
        assertTrue(result.volumes.any { it == VolumeDiscoveryResult.Unavailable("DEAD-BEEF") })
        assertEquals(setOf("DEAD-BEEF"), result.unavailableVolumes)
    }

    @Test
    fun discoveryProducesCandidatesButNeverImportedMembership() {
        val discovery = adapter(
            FakeGateway(setOf("external_primary"), mapOf("external_primary" to listOf(row()))),
        ).discover()

        val reconciled = reconcileLocalAssets(discovery.discoveredAssets, emptyList())

        assertEquals(1, reconciled.candidates.size)
        assertTrue(reconciled.importedMemberships.isEmpty())
        assertEquals(
            AssetAvailability.Missing,
            reconcileLocalAssets(
                discoveredAssets = emptyList(),
                importedMemberships = listOf(ImportedMembership(MediaStoreAssetKey("external_primary", 1L))),
            ).importedAssets.single().availability,
        )
    }

    @Test
    fun manifestRequestsLegacyReadOnlyThrough32AndNeverBroadFileAccess() {
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("android.permission.READ_MEDIA_AUDIO"))
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val elements = document.getElementsByTagName("uses-permission")
        val androidNs = "http://schemas.android.com/apk/res/android"
        val legacy = (0 until elements.length).map { elements.item(it) as org.w3c.dom.Element }
            .single { it.getAttributeNS(androidNs, "name") == "android.permission.READ_EXTERNAL_STORAGE" }
        assertEquals("32", legacy.getAttributeNS(androidNs, "maxSdkVersion"))
        assertFalse(manifest.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
    }

    @Test
    fun sniffStandardAudioFormatHandlesM4aFtypAndAacAdtsAndRejectsTruncatedFrames() {
        val m4aHeader = byteArrayOf(0x00, 0x00, 0x00, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte())
        val aacAdts = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x02, 0x1F, 0xFC.toByte())
        val truncatedAdts = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x02, 0x1F)
        val truncatedFtyp = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte())
        val nonSyncBytes = byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07)

        assertEquals(StandardAudioFormat.M4a, sniffStandardAudioFormat(m4aHeader))
        assertEquals(StandardAudioFormat.Aac, sniffStandardAudioFormat(aacAdts))
        assertEquals(
            FormatEligibility.Supported,
            classifySniffedStandardFormat(m4aHeader) { mime ->
                assertEquals("audio/mp4a-latm", mime)
                DecoderEvidence.Available
            },
        )
        assertEquals(
            FormatEligibility.Supported,
            classifySniffedStandardFormat(aacAdts) { mime ->
                assertEquals("audio/mp4a-latm", mime)
                DecoderEvidence.Available
            },
        )
        assertEquals(FormatEligibility.Unsupported, classifySniffedStandardFormat(m4aHeader) { DecoderEvidence.Unavailable })
        assertNull(sniffStandardAudioFormat(truncatedAdts))
        assertNull(sniffStandardAudioFormat(truncatedFtyp))
        assertNull(sniffStandardAudioFormat(nonSyncBytes))
        assertEquals(FormatEligibility.Unknown, classifySniffedStandardFormat(truncatedAdts) { DecoderEvidence.Available })
    }

    private fun adapter(gateway: MediaStoreAudioGateway) = MediaStoreAudioDiscoveryAdapter(
        gateway = gateway,
        assetMapper = mapper(),
    )

    private fun mapper(
        durationFallback: (com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri) -> Long? = { null },
        decoderEvidence: (String) -> DecoderEvidence = { DecoderEvidence.Available },
        protectedContainerInspector: ProtectedContainerInspector = ProtectedContainerInspector { _, _, _, _ ->
            ProtectedContainerInspection(ProtectedContainerProbeResult.NotProtected)
        },
    ) = MediaStoreAssetMapper(durationFallback, decoderEvidence, protectedContainerInspector)

    private fun row(
        id: Long = 1L,
        durationMs: Long? = 180_000L,
        displayName: String? = "track-$id.mp3",
        mimeType: String? = "audio/mpeg",
        title: String? = "Title $id",
        artist: String? = "Artist",
        album: String? = "Album",
        relativePath: String? = "Music/",
        isMusic: Boolean? = true,
        isRingtone: Boolean? = false,
        isNotification: Boolean? = false,
        isAlarm: Boolean? = false,
        isRecording: Boolean? = false,
        isAudiobook: Boolean? = false,
        isPodcast: Boolean? = false,
    ) = MediaStoreAudioRow(
        mediaStoreId = id,
        title = title,
        artist = artist,
        album = album,
        displayName = displayName,
        durationMs = durationMs,
        mimeType = mimeType,
        sizeBytes = 1_024L,
        relativePath = relativePath,
        isMusic = isMusic,
        isRingtone = isRingtone,
        isNotification = isNotification,
        isAlarm = isAlarm,
        isRecording = isRecording,
        isAudiobook = isAudiobook,
        isPodcast = isPodcast,
    )

    private fun supportedDescriptor() = KugouProtectedDescriptor(
        family = ProtectedContainerFamily.Kgm,
        audioOffset = 1_024L,
        cryptoVersion = 3L,
        cryptoSlot = 1L,
        cryptoKey = ByteArray(16) { it.toByte() },
        capability = ProtectedContainerCapability.SupportedV3Slot1,
    )

    private fun syntheticKgmV3Slot1WithMp3Prefix(): ByteArray = ByteArray(1_024).also { bytes ->
        KGM_MAGIC.copyInto(bytes)
        writeUInt32LittleEndian(bytes, 0x10, 1_024L)
        writeUInt32LittleEndian(bytes, 0x14, 3L)
        writeUInt32LittleEndian(bytes, 0x18, 1L)
        ByteArray(16) { it.toByte() }.copyInto(bytes, destinationOffset = 0x2c)
    }.let { headerAndPadding ->
        headerAndPadding + "4f6e2b99b0ed19f5f259aa8018f185eb2f108a98c6e7dad69efd48158b0f8e20b589d01aa3b1f0359db1ccd73ebc500b7e33696001f4863f5e92a073dc29c3f5".hexToBytes()
    }

    private fun writeUInt32LittleEndian(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { index -> target[offset + index] = (value ushr (index * 8)).toByte() }
    }

    private fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private class ByteArraySource(
        private val bytes: ByteArray,
    ) : KgmRandomAccessSource {
        override val size: Long = bytes.size.toLong()
        val reads = mutableListOf<Pair<Long, Int>>()
        var closed = false

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            reads += position to count
            return count
        }

        override fun close() {
            closed = true
        }
    }

    private fun cursorRow(
        id: Any?,
        displayName: String?,
        mimeType: String?,
    ): Array<Any?> = Array(AUDIO_PROJECTION.size) { index ->
        when (AUDIO_PROJECTION[index]) {
            MediaStore.Audio.Media._ID -> id
            MediaStore.Audio.Media.TITLE -> "Title"
            MediaStore.Audio.Media.ARTIST -> "Artist"
            MediaStore.Audio.Media.ALBUM -> "Album"
            MediaStore.Audio.Media.DISPLAY_NAME -> displayName
            MediaStore.Audio.Media.DURATION -> 180_000L
            MediaStore.Audio.Media.MIME_TYPE -> mimeType
            MediaStore.Audio.Media.SIZE -> 1_024L
            MediaStore.Audio.Media.RELATIVE_PATH -> "Music/"
            MediaStore.Audio.Media.IS_MUSIC -> 1
            else -> 0
        }
    }

    private fun singleRowCursor(): MatrixCursor = MatrixCursor(AUDIO_PROJECTION).apply {
        addRow(cursorRow(id = 1L, displayName = "track.mp3", mimeType = "audio/mpeg"))
    }

    private enum class CursorFailurePoint {
        RequiredIdGetter,
        OptionalTitleGetter,
        MoveToNext,
    }

    private class ThrowingCursor(
        delegate: Cursor,
        private val failurePoint: CursorFailurePoint,
        private val failure: RuntimeException,
    ) : CursorWrapper(delegate) {
        private val idColumnIndex = delegate.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        private val titleColumnIndex = delegate.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)

        override fun getLong(columnIndex: Int): Long {
            if (failurePoint == CursorFailurePoint.RequiredIdGetter && columnIndex == idColumnIndex) throw failure
            return super.getLong(columnIndex)
        }

        override fun getString(columnIndex: Int): String? {
            if (failurePoint == CursorFailurePoint.OptionalTitleGetter && columnIndex == titleColumnIndex) throw failure
            return super.getString(columnIndex)
        }

        override fun moveToNext(): Boolean {
            if (failurePoint == CursorFailurePoint.MoveToNext) throw failure
            return super.moveToNext()
        }
    }

    private class CursorGateway(
        private val cursorFactory: () -> Cursor,
    ) : MediaStoreAudioGateway {
        override fun externalVolumeNames(): Set<String> = setOf("external_primary")

        override fun rows(volumeName: String): MediaStoreAudioRows = cursorFactory().use(::readAudioRows)
    }

    private class FakeGateway(
        private val currentVolumes: Set<String>,
        private val rowsByVolume: Map<String, List<MediaStoreAudioRow>>,
        private val failingVolumes: Set<String> = emptySet(),
        private val rowIssuesByVolume: Map<String, List<RowDiscoveryIssue>> = emptyMap(),
    ) : MediaStoreAudioGateway {
        val queriedVolumes = linkedSetOf<String>()

        override fun externalVolumeNames(): Set<String> = currentVolumes

        override fun rows(volumeName: String): MediaStoreAudioRows {
            queriedVolumes += volumeName
            if (volumeName in failingVolumes) error("simulated provider failure")
            return MediaStoreAudioRows(
                rows = rowsByVolume[volumeName].orEmpty(),
                rowIssues = rowIssuesByVolume[volumeName].orEmpty(),
            )
        }
    }
}
