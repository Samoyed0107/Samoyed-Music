package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerCapability
import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult
import com.wenking.samoyedmusic.feature.localmusic.isKugouProtectedContainerCandidate
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScope
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

object MediaStoreAudioPermissionContract {
    val requiredPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun isGranted(context: Context): Boolean = ContextCompat.checkSelfPermission(
        context,
        requiredPermission,
    ) == PackageManager.PERMISSION_GRANTED
}

class MediaStoreAudioDiscoveryAdapter internal constructor(
    private val gateway: MediaStoreAudioGateway,
    private val assetMapper: MediaStoreAssetMapper,
) {
    constructor(context: Context) : this(
        gateway = AndroidMediaStoreAudioGateway(context.contentResolver, context),
        assetMapper = MediaStoreAssetMapper(
            durationFallback = AndroidDurationFallback(context),
            decoderEvidence = ::androidDecoderEvidence,
            protectedContainerInspector = KugouProtectedContainerInspector(
                sourceOpener = { contentUri ->
                    AndroidKgmRandomAccessSource.open(context.contentResolver, contentUri)
                },
                transformedDurationProbe = ::androidTransformedDuration,
                transformedMetadataProbe = ::androidTransformedMetadata,
            ),
        ),
    )

    fun discover(previouslyKnownVolumes: Set<String> = emptySet()): MediaStoreDiscoveryResult {
        val knownConcreteVolumes = previouslyKnownVolumes.filterTo(linkedSetOf(), ::isConcreteExternalVolume)
        val currentVolumes = try {
            gateway.externalVolumeNames().filterTo(linkedSetOf(), ::isConcreteExternalVolume)
        } catch (_: RuntimeException) {
            return MediaStoreDiscoveryResult(
                knownConcreteVolumes.sorted().map { volume ->
                    VolumeDiscoveryResult.Failure(volume, VolumeFailureKind.QueryFailed)
                },
            )
        }

        val results = currentVolumes.sorted().map { volumeName ->
            try {
                val volumeRows = gateway.rows(volumeName)
                VolumeDiscoveryResult.Success(
                    volumeName = volumeName,
                    assets = volumeRows.rows.map { row -> assetMapper.map(volumeName, row) },
                    rowIssues = volumeRows.rowIssues,
                )
            } catch (_: SecurityException) {
                VolumeDiscoveryResult.Failure(volumeName, VolumeFailureKind.PermissionDenied)
            } catch (_: RuntimeException) {
                VolumeDiscoveryResult.Failure(volumeName, VolumeFailureKind.QueryFailed)
            }
        }.toMutableList<VolumeDiscoveryResult>()

        (knownConcreteVolumes - currentVolumes).sorted().mapTo(results) { volumeName ->
            VolumeDiscoveryResult.Unavailable(volumeName)
        }
        return MediaStoreDiscoveryResult(results)
    }
}

internal interface MediaStoreAudioGateway {
    fun externalVolumeNames(): Set<String>
    fun rows(volumeName: String): MediaStoreAudioRows
}

internal class AndroidMediaStoreAudioGateway(
    private val contentResolver: ContentResolver,
    private val context: Context,
) : MediaStoreAudioGateway {
    override fun externalVolumeNames(): Set<String> = MediaStore.getExternalVolumeNames(context)

    override fun rows(volumeName: String): MediaStoreAudioRows {
        val collectionUri = MediaStore.Audio.Media.getContentUri(volumeName)
        val cursor = checkNotNull(
            contentResolver.query(collectionUri, AUDIO_PROJECTION, null, null, null),
        ) { "MediaStore audio query returned no cursor for $volumeName" }
        return cursor.use(::readAudioRows)
    }
}

internal class MediaStoreAssetMapper(
    private val durationFallback: (ContentUri) -> Long?,
    private val decoderEvidence: (String) -> DecoderEvidence,
    private val protectedContainerInspector: ProtectedContainerInspector =
        ProtectedContainerInspector { _, _, _, _ ->
            ProtectedContainerInspection(ProtectedContainerProbeResult.NotProtected)
        },
) {
    fun map(volumeName: String, row: MediaStoreAudioRow): DiscoveredAsset {
        val key = MediaStoreAssetKey(volumeName, row.mediaStoreId)
        val contentUri = ContentUri(
            mediaStoreAudioContentUri(key),
        )
        val hasPositivePrimaryDuration = row.durationMs != null && row.durationMs > 0L
        val protectedInspection = if (isKugouProtectedContainerCandidate(row.displayName)) {
            protectedContainerInspector.inspect(
                contentUri = contentUri,
                displayName = row.displayName,
                knownSize = row.sizeBytes,
                needsDuration = !hasPositivePrimaryDuration,
            )
        } else {
            null
        }
        val protectedProbe = protectedInspection?.probeResult
        val durationMs = when {
            hasPositivePrimaryDuration -> row.durationMs
            protectedProbe == null || protectedProbe == ProtectedContainerProbeResult.NotProtected ->
                durationFallback(contentUri)?.takeIf { it > 0L } ?: row.durationMs
            protectedProbe is ProtectedContainerProbeResult.KugouProtected &&
                protectedProbe.descriptor.capability == ProtectedContainerCapability.SupportedV3Slot1 ->
                protectedInspection?.transformedDurationMs?.takeIf { it > 0L } ?: row.durationMs
            else -> row.durationMs
        }
        val formatEligibility = when (protectedProbe) {
            null, ProtectedContainerProbeResult.NotProtected -> classifyFormatCapability(
                mimeType = row.mimeType,
                displayName = row.displayName,
                decoderEvidence = decoderEvidence,
            )
            is ProtectedContainerProbeResult.KugouProtected -> when (
                protectedProbe.descriptor.capability
            ) {
                ProtectedContainerCapability.SupportedV3Slot1 ->
                    protectedInspection?.transformedPrefix?.let { prefix ->
                        classifySniffedStandardFormat(prefix, decoderEvidence)
                    } ?: FormatEligibility.Unknown
                else -> FormatEligibility.Unsupported
            }
            is ProtectedContainerProbeResult.Unreadable -> FormatEligibility.Unsupported
        }
        val transformedMetadata = protectedInspection
            ?.takeIf {
                protectedProbe is ProtectedContainerProbeResult.KugouProtected &&
                    protectedProbe.descriptor.capability == ProtectedContainerCapability.SupportedV3Slot1
            }
            ?.transformedMetadata
        return DiscoveredAsset(
            key = key,
            contentUri = contentUri,
            durationMs = durationMs,
            folderScope = FolderScope(
                category = classifyFolderCategory(row),
                relativePath = row.relativePath,
            ),
            formatEligibility = formatEligibility,
            declaredFormat = row.displayName
                ?.substringAfterLast('.', missingDelimiterValue = "")
                ?.takeIf(String::isNotBlank),
            mimeType = row.mimeType,
            sizeBytes = row.sizeBytes,
            title = credibleMetadata(transformedMetadata?.title)
                ?: credibleMetadata(row.title)
                ?: conservativeFilenameTitle(row.displayName),
            artist = credibleMetadata(transformedMetadata?.artist)
                ?: credibleMetadata(row.artist),
            album = credibleMetadata(transformedMetadata?.album)
                ?: credibleMetadata(row.album),
            fileName = row.displayName,
            protectedContainerProbe = protectedProbe
                ?.takeUnless { it == ProtectedContainerProbeResult.NotProtected },
        )
    }
}

internal fun interface ProtectedContainerInspector {
    fun inspect(
        contentUri: ContentUri,
        displayName: String?,
        knownSize: Long?,
        needsDuration: Boolean,
    ): ProtectedContainerInspection
}

internal data class ProtectedContainerInspection(
    val probeResult: ProtectedContainerProbeResult,
    val transformedPrefix: ByteArray? = null,
    val transformedDurationMs: Long? = null,
    val transformedMetadata: TransformedAudioMetadata? = null,
)

private fun credibleMetadata(value: String?): String? {
    val trimmed = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (trimmed == MediaStore.UNKNOWN_STRING || trimmed == "null") return null
    return value
}

private fun conservativeFilenameTitle(displayName: String?): String? {
    val fileName = credibleMetadata(displayName) ?: return null
    val suffix = KNOWN_TITLE_SUFFIXES.firstOrNull { fileName.endsWith(it, ignoreCase = true) }
    return credibleMetadata(if (suffix == null) fileName else fileName.dropLast(suffix.length))
}

private val KNOWN_TITLE_SUFFIXES = listOf(
    ".kgm.flac",
    ".kgm",
    ".mp3",
    ".flac",
    ".m4a",
    ".aac",
    ".ogg",
    ".opus",
    ".wav",
)

private class AndroidDurationFallback(context: Context) : (ContentUri) -> Long? {
    private val applicationContext = context.applicationContext

    override fun invoke(contentUri: ContentUri): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(applicationContext, Uri.parse(contentUri.value))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}

private fun androidDecoderEvidence(codecMime: String): DecoderEvidence = try {
    val present = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codecInfo ->
        !codecInfo.isEncoder && codecInfo.supportedTypes.any { it.equals(codecMime, ignoreCase = true) }
    }
    if (present) DecoderEvidence.Available else DecoderEvidence.Unavailable
} catch (_: RuntimeException) {
    DecoderEvidence.Unknown
}

private fun isConcreteExternalVolume(volumeName: String): Boolean =
    volumeName != MediaStore.VOLUME_INTERNAL && volumeName != MediaStore.VOLUME_EXTERNAL

internal val AUDIO_PROJECTION = arrayOf(
    MediaStore.Audio.Media._ID,
    MediaStore.Audio.Media.TITLE,
    MediaStore.Audio.Media.ARTIST,
    MediaStore.Audio.Media.ALBUM,
    MediaStore.Audio.Media.DISPLAY_NAME,
    MediaStore.Audio.Media.DURATION,
    MediaStore.Audio.Media.MIME_TYPE,
    MediaStore.Audio.Media.SIZE,
    MediaStore.Audio.Media.RELATIVE_PATH,
    MediaStore.Audio.Media.IS_MUSIC,
    MediaStore.Audio.Media.IS_RINGTONE,
    MediaStore.Audio.Media.IS_NOTIFICATION,
    MediaStore.Audio.Media.IS_ALARM,
    MediaStore.Audio.Media.IS_AUDIOBOOK,
    MediaStore.Audio.Media.IS_PODCAST,
).let { common ->
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) common + MediaStore.Audio.Media.IS_RECORDING
    else common
}

internal fun readAudioRows(source: Cursor): MediaStoreAudioRows {
    val rows = mutableListOf<MediaStoreAudioRow>()
    val rowIssues = mutableListOf<RowDiscoveryIssue>()
    while (source.moveToNext()) {
        try {
            rows += source.readAudioRow()
        } catch (error: SecurityException) {
            throw error
        } catch (_: MalformedMediaStoreRowException) {
            rowIssues += RowDiscoveryIssue.MalformedRow(source.position)
        }
    }
    return MediaStoreAudioRows(rows, rowIssues)
}

private class MalformedMediaStoreRowException : RuntimeException()

internal fun Cursor.readAudioRow(): MediaStoreAudioRow = MediaStoreAudioRow(
    mediaStoreId = getRequiredLong(MediaStore.Audio.Media._ID),
    title = getNullableMetadataString(MediaStore.Audio.Media.TITLE),
    artist = getNullableMetadataString(MediaStore.Audio.Media.ARTIST),
    album = getNullableMetadataString(MediaStore.Audio.Media.ALBUM),
    displayName = getNullableMetadataString(MediaStore.Audio.Media.DISPLAY_NAME),
    durationMs = getNullableLong(MediaStore.Audio.Media.DURATION),
    mimeType = getNullableMetadataString(MediaStore.Audio.Media.MIME_TYPE),
    sizeBytes = getNullableLong(MediaStore.Audio.Media.SIZE)?.takeIf { it >= 0L },
    relativePath = getNullableMetadataString(MediaStore.Audio.Media.RELATIVE_PATH),
    isMusic = getNullableBoolean(MediaStore.Audio.Media.IS_MUSIC),
    isRingtone = getNullableBoolean(MediaStore.Audio.Media.IS_RINGTONE),
    isNotification = getNullableBoolean(MediaStore.Audio.Media.IS_NOTIFICATION),
    isAlarm = getNullableBoolean(MediaStore.Audio.Media.IS_ALARM),
    isRecording = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getNullableBoolean(MediaStore.Audio.Media.IS_RECORDING)
    } else null,
    isAudiobook = getNullableBoolean(MediaStore.Audio.Media.IS_AUDIOBOOK),
    isPodcast = getNullableBoolean(MediaStore.Audio.Media.IS_PODCAST),
)

private fun Cursor.getRequiredLong(columnName: String): Long {
    val index = getColumnIndexOrThrow(columnName)
    return when (getType(index)) {
        Cursor.FIELD_TYPE_INTEGER -> getLong(index)
        Cursor.FIELD_TYPE_STRING -> getString(index)?.toLongOrNull()
            ?: throw MalformedMediaStoreRowException()
        Cursor.FIELD_TYPE_NULL -> throw MalformedMediaStoreRowException()
        else -> throw MalformedMediaStoreRowException()
    }
}

private fun Cursor.getNullableLong(columnName: String): Long? {
    val index = getColumnIndex(columnName)
    if (index < 0) return null
    return when (getType(index)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> getLong(index)
        Cursor.FIELD_TYPE_STRING -> getString(index)?.toLongOrNull()
        else -> null
    }
}

private fun Cursor.getNullableBoolean(columnName: String): Boolean? =
    getNullableLong(columnName)?.let { it != 0L }

private fun Cursor.getNullableMetadataString(columnName: String): String? {
    val index = getColumnIndex(columnName)
    if (index < 0) return null
    if (getType(index) != Cursor.FIELD_TYPE_STRING) return null
    return getString(index)?.takeUnless { it.isBlank() || it == MediaStore.UNKNOWN_STRING }
}
