package com.wenking.samoyedmusic.feature.cloud

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmissionOutcome
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.LocalCloudUploadRestriction
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.localmusic.sourceAwareAssetId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState

const val cloudDemoDisclosure = "演示模式"
const val cloudCapacityDisclosure = "演示数据"
const val cloudDownloadToLocalUnavailableReason =
    "此处为普通歌曲音质下载；云盘原文件请使用上一层“下载原文件”。"

data class CloudDownloadMenuPresentation(
    val label: String,
    val enabled: Boolean,
)

fun cloudDownloadMenuPresentation(
    phase: ManagedDownloadActivePhase?,
    completed: Boolean,
    submitting: Boolean,
): CloudDownloadMenuPresentation {
    if (completed) return CloudDownloadMenuPresentation("已下载原文件", enabled = false)
    if (submitting) return CloudDownloadMenuPresentation("准备下载", enabled = false)
    return when (phase) {
        null -> CloudDownloadMenuPresentation("下载原文件", enabled = true)
        ManagedDownloadActivePhase.Starting -> CloudDownloadMenuPresentation("准备下载", enabled = false)
        ManagedDownloadActivePhase.Transferring -> CloudDownloadMenuPresentation("原文件下载中", enabled = false)
        ManagedDownloadActivePhase.Paused -> CloudDownloadMenuPresentation("原文件下载已暂停", enabled = false)
        ManagedDownloadActivePhase.Resuming -> CloudDownloadMenuPresentation("正在继续下载", enabled = false)
        ManagedDownloadActivePhase.FailedTransfer -> CloudDownloadMenuPresentation("原文件下载失败", enabled = false)
        ManagedDownloadActivePhase.FailedPublication -> CloudDownloadMenuPresentation("文件保存失败", enabled = false)
        ManagedDownloadActivePhase.Publishing -> CloudDownloadMenuPresentation("正在保存文件", enabled = false)
    }
}

fun cloudDownloadAdmissionFeedback(outcome: ManagedDownloadAdmissionOutcome): String? = when (outcome) {
    ManagedDownloadAdmissionOutcome.Admitted -> null
    ManagedDownloadAdmissionOutcome.AlreadyDownloaded -> "该云盘原文件已下载。"
    ManagedDownloadAdmissionOutcome.AlreadyManaged -> "该云盘原文件已有下载任务。"
    ManagedDownloadAdmissionOutcome.NotReady -> "下载状态仍在恢复，请稍后重试。"
    ManagedDownloadAdmissionOutcome.NotRequestable -> "当前云盘原文件暂不可下载。"
    is ManagedDownloadAdmissionOutcome.Failed -> "原文件下载暂时无法开始，请稍后重试。"
}

@Stable
class CloudDownloadSubmissionState {
    private var submittingIds by mutableStateOf<Set<String>>(emptySet())

    fun tryBegin(managedDownloadId: String): Boolean {
        if (managedDownloadId in submittingIds) return false
        submittingIds = submittingIds + managedDownloadId
        return true
    }

    fun finish(managedDownloadId: String) {
        submittingIds = submittingIds - managedDownloadId
    }

    fun isSubmitting(managedDownloadId: String): Boolean = managedDownloadId in submittingIds
}

enum class CloudContentPresentation {
    Loading,
    Content,
    Empty,
    Error,
}

fun cloudReadItems(state: CloudReadState): List<CloudProviderItem> =
    (state as? CloudReadState.Content)?.snapshot?.orderedItems.orEmpty()

fun cloudMembershipCount(state: CloudReadState): Int? {
    val providerTotal = when (state) {
        is CloudReadState.Content -> state.snapshot.providerTotal
        is CloudReadState.Empty -> state.snapshot.providerTotal
        else -> return null
    }
    return providerTotal.takeIf { it <= Int.MAX_VALUE.toLong() }?.toInt()
}

fun cloudProviderDisplayName(item: CloudProviderItem): String =
    item.canonicalSong?.title?.takeIf(String::isNotBlank)
        ?: item.providerTitle?.takeIf(String::isNotBlank)
        ?: item.fileName?.takeIf(String::isNotBlank)
        ?: ""

fun cloudProviderDisplayArtist(item: CloudProviderItem): String =
    item.canonicalSong?.artist?.takeIf(String::isNotBlank)
        ?: item.providerArtist?.takeIf(String::isNotBlank)
        ?: ""

fun cloudProviderDisplayAlbum(item: CloudProviderItem): String =
    item.canonicalSong?.album?.takeIf(String::isNotBlank)
        ?: item.providerAlbum?.takeIf(String::isNotBlank)
        ?: ""

fun cloudProviderDisplayDurationMs(item: CloudProviderItem): Long? =
    item.canonicalSong?.durationMs?.takeIf { it > 0L }
        ?: item.providerDurationMs?.takeIf { it > 0L }

fun cloudReadSearchResults(query: String, state: CloudReadState): List<CloudProviderItem> {
    val normalized = query.trim()
    if (normalized.isEmpty()) return emptyList()
    return cloudReadItems(state).filter { item ->
        val song = item.canonicalSong
        listOfNotNull(
            item.fileName,
            item.providerTitle,
            item.providerArtist,
            item.providerAlbum,
            song?.title,
            song?.artist,
            song?.album,
        )
            .any { metadata -> metadata.contains(normalized, ignoreCase = true) }
    }
}

data class CloudSongMembership(
    val sourceAssetId: String,
    val song: Song,
    val sizeBytes: Long?,
) {
    init {
        require(sourceAssetId.isNotBlank())
        require(sizeBytes == null || sizeBytes >= 0L)
    }
}

enum class CloudUploadCandidateStatus(
    val label: String,
    val selectable: Boolean,
) {
    Eligible("可选择", true),
    VipRestricted("VIP歌曲", false),
    MissingFile("文件不存在", false),
    FileUnavailable("文件不可用", false),
    AlreadyUploaded("已上传", false),
}

data class CloudUploadCandidate(
    val sourceAssetId: String,
    val track: LocalDownloadTrack,
    val status: CloudUploadCandidateStatus,
) {
    val song: Song get() = track.asPlaybackSong()
    val sizeBytes: Long? get() = track.audioAssetCapability.sizeBytes
    val sourceLabel: String get() = when (track) {
        is LocalExternalTrack -> "外部本地"
        is DownloadedKugouTrack -> "酷狗下载"
    }
}

data class CloudUploadPickerState(
    val candidates: List<CloudUploadCandidate>,
    val selectedAssetIds: Set<String> = emptySet(),
) {
    val eligibleAssetIds: Set<String>
        get() = candidates.filter { it.status.selectable }.mapTo(linkedSetOf()) { it.sourceAssetId }

    val selectedCandidates: List<CloudUploadCandidate>
        get() = candidates.filter { it.sourceAssetId in selectedAssetIds && it.status.selectable }

    val selectedCount: Int get() = selectedCandidates.size
    val confirmEnabled: Boolean get() = selectedCount > 0
    val allEligibleSelected: Boolean
        get() = eligibleAssetIds.isNotEmpty() && selectedAssetIds.containsAll(eligibleAssetIds)

    val selectedKnownSizeBytes: Long?
        get() = selectedCandidates.mapNotNull(CloudUploadCandidate::sizeBytes)
            .takeIf(List<Long>::isNotEmpty)
            ?.sum()

    val selectedUnknownSizeCount: Int
        get() = selectedCandidates.count { it.sizeBytes == null }
}

data class CloudCapacityProjection(
    val usedBytes: Long,
    val totalBytes: Long,
    val containsUnknownSizeMembership: Boolean,
) {
    init {
        require(totalBytes > 0L)
        require(usedBytes in 0L..totalBytes)
    }

    val usedFraction: Float get() = (usedBytes.toDouble() / totalBytes.toDouble()).toFloat()
}

data class CloudUploadResult(
    val uploadedCount: Int,
    val ignoredCount: Int,
    val totalMembershipCount: Int,
)

@Stable
class Stage1CloudLibraryState(
    initialMembership: List<CloudSongMembership>,
    private val baseUsedBytes: Long = 164_000_000L,
    private val totalCapacityBytes: Long = 60_000_000_000L,
    initialPresentation: CloudContentPresentation = CloudContentPresentation.Content,
) {
    private var membershipByAssetId by mutableStateOf(
        initialMembership.distinctBy(CloudSongMembership::sourceAssetId)
            .associateByTo(linkedMapOf(), CloudSongMembership::sourceAssetId),
    )

    var presentation by mutableStateOf(initialPresentation)
        private set

    var pickerState by mutableStateOf<CloudUploadPickerState?>(null)
        private set

    var lastUploadResult by mutableStateOf<CloudUploadResult?>(null)
        private set

    val uploadedMembership: List<CloudSongMembership>
        get() = membershipByAssetId.values.toList()

    val uploadedAssetIds: Set<String>
        get() = membershipByAssetId.keys

    val capacity: CloudCapacityProjection
        get() {
            val knownMembershipBytes = uploadedMembership.mapNotNull(CloudSongMembership::sizeBytes).sum()
            return CloudCapacityProjection(
                usedBytes = (baseUsedBytes + knownMembershipBytes).coerceIn(0L, totalCapacityBytes),
                totalBytes = totalCapacityBytes,
                containsUnknownSizeMembership = uploadedMembership.any { it.sizeBytes == null },
            )
        }

    fun showLoading() {
        presentation = CloudContentPresentation.Loading
    }

    fun showContent() {
        presentation = CloudContentPresentation.Content
    }

    fun showEmpty() {
        presentation = CloudContentPresentation.Empty
    }

    fun showError() {
        presentation = CloudContentPresentation.Error
    }

    fun openUploadPicker(localTracks: List<LocalDownloadTrack>, preselectAllEligible: Boolean) {
        val candidates = cloudUploadCandidates(localTracks, uploadedAssetIds)
        pickerState = CloudUploadPickerState(
            candidates = candidates,
            selectedAssetIds = if (preselectAllEligible) {
                candidates.filter { it.status.selectable }.mapTo(linkedSetOf()) { it.sourceAssetId }
            } else {
                emptySet()
            },
        )
    }

    /**
     * Production upload admission is based on the real local file. A paid/catalog projection
     * is not a reason to reject bytes that are already present and readable on the device.
     */
    fun openProductionUploadPicker(localTracks: List<LocalDownloadTrack>, preselectAllEligible: Boolean) {
        val candidates = cloudUploadCandidates(localTracks, emptySet()).map { candidate ->
            if (candidate.status == CloudUploadCandidateStatus.VipRestricted) {
                candidate.copy(status = CloudUploadCandidateStatus.Eligible)
            } else {
                candidate
            }
        }
        pickerState = CloudUploadPickerState(
            candidates = candidates,
            selectedAssetIds = if (preselectAllEligible) {
                candidates.filter { it.status.selectable }.mapTo(linkedSetOf()) { it.sourceAssetId }
            } else {
                emptySet()
            },
        )
    }

    fun toggleUploadCandidate(sourceAssetId: String) {
        val current = pickerState ?: return
        if (current.candidates.none { it.sourceAssetId == sourceAssetId && it.status.selectable }) return
        pickerState = current.copy(
            selectedAssetIds = current.selectedAssetIds.toMutableSet().apply {
                if (!add(sourceAssetId)) remove(sourceAssetId)
            },
        )
    }

    fun toggleSelectAllEligible() {
        val current = pickerState ?: return
        pickerState = current.copy(
            selectedAssetIds = if (current.allEligibleSelected) emptySet() else current.eligibleAssetIds,
        )
    }

    fun cancelUploadPicker() {
        pickerState = null
    }

    fun confirmUpload(): CloudUploadResult {
        val current = pickerState ?: return CloudUploadResult(0, 0, membershipByAssetId.size)
        val selected = current.selectedCandidates
        val before = membershipByAssetId.size
        val updated = LinkedHashMap(membershipByAssetId)
        selected.forEach { candidate ->
            if (candidate.sourceAssetId !in updated) {
                updated[candidate.sourceAssetId] = CloudSongMembership(
                    sourceAssetId = candidate.sourceAssetId,
                    song = candidate.song,
                    sizeBytes = candidate.sizeBytes,
                )
            }
        }
        membershipByAssetId = updated
        pickerState = null
        presentation = CloudContentPresentation.Content
        val uploaded = updated.size - before
        return CloudUploadResult(
            uploadedCount = uploaded,
            ignoredCount = selected.size - uploaded,
            totalMembershipCount = updated.size,
        ).also { lastUploadResult = it }
    }


    fun clearUploadResult() {
        lastUploadResult = null
    }
}

fun cloudUploadCandidates(
    localTracks: List<LocalDownloadTrack>,
    uploadedAssetIds: Set<String>,
): List<CloudUploadCandidate> = localTracks
    .distinctBy(LocalDownloadTrack::sourceAwareAssetId)
    .map { track ->
        val sourceAssetId = track.sourceAwareAssetId()
        val status = when {
            sourceAssetId in uploadedAssetIds -> CloudUploadCandidateStatus.AlreadyUploaded
            track.audioAssetCapability.cloudUploadRestriction == LocalCloudUploadRestriction.VipRestricted -> {
                CloudUploadCandidateStatus.VipRestricted
            }
            track.audioAssetCapability.backingFileAvailability == LocalBackingFileAvailability.Missing -> {
                CloudUploadCandidateStatus.MissingFile
            }
            track.audioAssetCapability.backingFileAvailability == LocalBackingFileAvailability.Unavailable -> {
                CloudUploadCandidateStatus.FileUnavailable
            }
            else -> CloudUploadCandidateStatus.Eligible
        }
        CloudUploadCandidate(sourceAssetId, track, status)
    }

enum class CloudSearchScope(val label: String) {
    UploadedCloud("已上传云盘"),
    LocalBackupCandidates("本地可备份"),
}

data class CloudSearchResult(
    val sourceAssetId: String,
    val song: Song,
    val candidateStatus: CloudUploadCandidateStatus?,
) {
    val isUploadedCloudResult: Boolean get() = candidateStatus == null
}

fun cloudSearchResults(
    query: String,
    scope: CloudSearchScope,
    state: Stage1CloudLibraryState,
    localTracks: List<LocalDownloadTrack>,
): List<CloudSearchResult> {
    val normalized = query.trim()
    if (normalized.isEmpty()) return emptyList()
    return when (scope) {
        CloudSearchScope.UploadedCloud -> state.uploadedMembership.map { membership ->
            CloudSearchResult(membership.sourceAssetId, membership.song, candidateStatus = null)
        }
        CloudSearchScope.LocalBackupCandidates -> cloudUploadCandidates(localTracks, state.uploadedAssetIds)
            .map { candidate ->
                CloudSearchResult(candidate.sourceAssetId, candidate.song, candidate.status)
            }
    }.filter { result ->
        result.song.title.contains(normalized, ignoreCase = true) ||
            result.song.artist.contains(normalized, ignoreCase = true)
    }
}

fun defaultStage1CloudLibraryState(localTracks: List<LocalDownloadTrack>): Stage1CloudLibraryState {
    val firstEligible = cloudUploadCandidates(localTracks, emptySet()).firstOrNull { it.status.selectable }
    val membership = buildList {
        addAll(Stage1CloudDemoData.remoteMembership)
        firstEligible?.let { candidate ->
            add(CloudSongMembership(candidate.sourceAssetId, candidate.song, candidate.sizeBytes))
        }
    }
    return Stage1CloudLibraryState(membership)
}

object Stage1CloudDemoData {
    val remoteMembership: List<CloudSongMembership> = listOf(
        membership("cloud-seed:night-flight", "cloud-night-flight", "夜航", "周末信号", "微光电台", 271_000L, 28_600_000L),
        membership("cloud-seed:sunny-day", "cloud-sunny-day", "晴天 日语版", "三浦祐太朗", "Sunny Days", 246_000L, 9_200_000L),
        membership("cloud-seed:keyword", "cloud-keyword", "关键词", "林俊杰", "关键词", 235_000L, null),
    )

    private fun membership(
        sourceAssetId: String,
        songId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        sizeBytes: Long?,
    ) = CloudSongMembership(
        sourceAssetId = sourceAssetId,
        song = Song(
            id = songId,
            hash = "demo-$songId-hash",
            title = title,
            artist = artist,
            album = album,
            artworkUrl = null,
            durationMs = durationMs,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        ),
        sizeBytes = sizeBytes,
    )
}

fun formatCloudBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.1f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
