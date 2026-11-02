package com.wenking.samoyedmusic.feature.cloud

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadAssetReader
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadAuthorityBinding
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadFingerprint
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadLocalAsset
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadMutationBoundary
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadOutcome
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadProviderCommitHint
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadReconciliationBaseline
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.cloudUploadAuthorityBinding
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudUploadRepository
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CloudUploadTask(
    val taskId: String,
    val accountNativeId: String,
    val namespaceToken: String,
    val admittedGeneration: Long,
    val asset: CloudUploadLocalAsset,
    val phase: CloudUploadPhase,
    val bytesUploaded: Long = 0L,
    val totalBytes: Long? = asset.expectedSizeBytes,
    val md5: String? = null,
    val fingerprintSizeBytes: Long? = null,
    val mutationBoundary: CloudUploadMutationBoundary? = null,
    val reconciliationBaseline: CloudUploadReconciliationBaseline? = null,
    val providerCommitHint: CloudUploadProviderCommitHint? = null,
    val failureCount: Int = 0,
    val message: String? = null,
) {
    val terminal: Boolean get() = phase in TERMINAL_UPLOAD_PHASES
}

sealed interface CloudUploadAdmissionResult {
    data class Admitted(val taskIds: List<String>) : CloudUploadAdmissionResult
    data class Rejected(val message: String) : CloudUploadAdmissionResult
}

class CloudUploadStateOwner private constructor(
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val repository: CloudUploadRepository,
    private val store: CloudUploadTaskStore,
) : ViewModel() {
    var tasks by mutableStateOf(compactPersistedUploadTasks(store.load().map(::recoverPersistedTask)))
        private set
    private val jobs = linkedMapOf<String, Job>()

    fun tasksForCurrentAuthority(): List<CloudUploadTask> {
        val context = currentContext() ?: return emptyList()
        return tasks.filter {
            it.accountNativeId == context.accountIdentity.nativeUserId &&
                it.namespaceToken == context.sessionNamespace.storageToken
        }
    }

    fun refreshAuthBinding() {
        val binding = currentContext()?.cloudUploadAuthorityBinding()
        val stale = tasks.filter { task ->
            !task.terminal && (
                binding == null ||
                    task.accountNativeId != binding.accountIdentity.nativeUserId ||
                    task.namespaceToken != binding.sessionNamespace.storageToken ||
                    task.admittedGeneration != binding.sessionGeneration.value
                )
        }
        if (stale.isEmpty()) return
        stale.forEach { task -> jobs.remove(task.taskId)?.cancel() }
        val staleIds = stale.mapTo(hashSetOf(), CloudUploadTask::taskId)
        mutate { current ->
            current.map { task ->
                if (task.taskId !in staleIds || task.terminal) {
                    task
                } else if (task.phase in setOf(CloudUploadPhase.AddingFiles, CloudUploadPhase.Reconciling)) {
                    task.copy(
                        phase = CloudUploadPhase.Ambiguous,
                        message = "账号或会话已变化；云盘提交可能已发生，请在原账号下重新检查。",
                    )
                } else {
                    task.copy(
                        phase = CloudUploadPhase.Cancelled,
                        message = "账号或会话已变化，已停止上传。",
                    )
                }
            }
        }
    }

    fun admit(candidates: List<CloudUploadCandidate>): CloudUploadAdmissionResult {
        val context = currentContext()
            ?: return CloudUploadAdmissionResult.Rejected("当前账号登录状态不可用于云盘上传。")
        if (context.sessionGeneration.namespace != context.sessionNamespace) {
            return CloudUploadAdmissionResult.Rejected("当前账号会话已发生变化，请重新进入上传页面。")
        }
        val assets = candidates.mapNotNull(::candidateToAsset)
        if (assets.size != candidates.size || assets.isEmpty()) {
            return CloudUploadAdmissionResult.Rejected("所选文件中存在当前无法读取或格式不受支持的音频。")
        }
        val duplicate = assets.any { asset ->
            hasUnresolvedMutationReservation(
                accountNativeId = context.accountIdentity.nativeUserId,
                namespaceToken = context.sessionNamespace.storageToken,
                stableAssetId = asset.stableAssetId,
            )
        }
        if (duplicate) {
            return CloudUploadAdmissionResult.Rejected("同一文件仍有待确认的上传任务，请先在上传管理中重新检查或移除该任务。")
        }
        val binding = context.cloudUploadAuthorityBinding()
        val created = assets.map { asset ->
            CloudUploadTask(
                taskId = UUID.randomUUID().toString(),
                accountNativeId = binding.accountIdentity.nativeUserId,
                namespaceToken = binding.sessionNamespace.storageToken,
                admittedGeneration = binding.sessionGeneration.value,
                asset = asset,
                phase = CloudUploadPhase.Preparing,
            )
        }
        mutate { it + created }
        created.forEach { launch(it.taskId, context, binding) }
        return CloudUploadAdmissionResult.Admitted(created.map(CloudUploadTask::taskId))
    }

    fun cancel(taskId: String) {
        val current = tasks.firstOrNull { it.taskId == taskId } ?: return
        if (current.terminal) return
        val possibleCommit =
            current.mutationBoundary == CloudUploadMutationBoundary.PossiblyCommitted ||
                current.phase in setOf(CloudUploadPhase.AddingFiles, CloudUploadPhase.Reconciling)
        if (possibleCommit) {
            // A readback already in progress is safety reconciliation, not another mutation.
            // Let it finish under the transport's bounded lifetime instead of cancelling it.
            if (current.phase != CloudUploadPhase.Reconciling) {
                jobs.remove(taskId)?.cancel()
            }
            update(taskId) {
                it.copy(
                    phase = CloudUploadPhase.Ambiguous,
                    message = "云盘成员写入可能已发生；取消后需重新检查，不能直接重试上传。",
                )
            }
        } else {
            jobs.remove(taskId)?.cancel()
            update(taskId) {
                it.copy(phase = CloudUploadPhase.Cancelled, message = "已取消上传")
            }
        }
    }

    fun dismiss(taskId: String) {
        val current = tasks.firstOrNull { it.taskId == taskId } ?: return
        if (
            current.phase !in setOf(
                CloudUploadPhase.Failed,
                CloudUploadPhase.Cancelled,
                CloudUploadPhase.Succeeded,
                CloudUploadPhase.Ambiguous,
            )
        ) return
        jobs.remove(taskId)?.cancel()
        mutate { existing -> existing.filterNot { it.taskId == taskId } }
    }

    fun retry(taskId: String): CloudUploadAdmissionResult {
        val old = tasks.firstOrNull { it.taskId == taskId }
            ?: return CloudUploadAdmissionResult.Rejected("上传任务不存在。")
        if (old.phase !in setOf(CloudUploadPhase.Failed, CloudUploadPhase.Cancelled)) {
            return CloudUploadAdmissionResult.Rejected("当前任务不能重复提交。")
        }
        val context = currentContext()
            ?: return CloudUploadAdmissionResult.Rejected("当前账号登录状态不可用于重试。")
        if (context.sessionGeneration.namespace != context.sessionNamespace) {
            return CloudUploadAdmissionResult.Rejected("当前账号会话已发生变化，请重新进入上传页面。")
        }
        if (
            old.accountNativeId != context.accountIdentity.nativeUserId ||
            old.namespaceToken != context.sessionNamespace.storageToken
        ) return CloudUploadAdmissionResult.Rejected("只能在原账号与原后端下重试该任务。")
        if (
            hasUnresolvedMutationReservation(
                accountNativeId = old.accountNativeId,
                namespaceToken = old.namespaceToken,
                stableAssetId = old.asset.stableAssetId,
                excludingTaskId = old.taskId,
            )
        ) {
            return CloudUploadAdmissionResult.Rejected("同一文件仍有待确认的云盘上传结果，请先重新检查该任务。")
        }
        val replacement = old.copy(
            admittedGeneration = context.sessionGeneration.value,
            phase = CloudUploadPhase.Preparing,
            bytesUploaded = 0L,
            md5 = null,
            fingerprintSizeBytes = null,
            mutationBoundary = null,
            reconciliationBaseline = null,
            providerCommitHint = null,
            message = null,
        )
        mutate { current -> current.map { task -> if (task.taskId == old.taskId) replacement else task } }
        launch(replacement.taskId, context, context.cloudUploadAuthorityBinding())
        return CloudUploadAdmissionResult.Admitted(listOf(replacement.taskId))
    }

    private fun hasUnresolvedMutationReservation(
        accountNativeId: String,
        namespaceToken: String,
        stableAssetId: String,
        excludingTaskId: String? = null,
    ): Boolean = tasks.any { task ->
        task.taskId != excludingTaskId &&
            (!task.terminal || task.phase == CloudUploadPhase.Ambiguous) &&
            task.accountNativeId == accountNativeId &&
            task.namespaceToken == namespaceToken &&
            task.asset.stableAssetId == stableAssetId
    }

    fun recheck(taskId: String) {
        val task = tasks.firstOrNull { it.taskId == taskId } ?: return
        if (task.phase != CloudUploadPhase.Ambiguous || task.md5 == null || task.fingerprintSizeBytes == null) return
        val context = currentContext() ?: return
        if (
            context.sessionGeneration.namespace != context.sessionNamespace ||
            task.accountNativeId != context.accountIdentity.nativeUserId ||
            task.namespaceToken != context.sessionNamespace.storageToken ||
            jobs[taskId]?.isActive == true
        ) return
        jobs[taskId] = viewModelScope.launch {
            update(taskId) { it.copy(phase = CloudUploadPhase.Reconciling, message = "正在确认上传结果") }
            val fingerprint = CloudUploadFingerprint(task.md5, task.fingerprintSizeBytes, byteArrayOf())
            when (
                val outcome = repository.reconcile(
                    context,
                    task.asset,
                    fingerprint,
                    task.reconciliationBaseline,
                    task.providerCommitHint,
                )
            ) {
                is CloudUploadOutcome.Succeeded,
                is CloudUploadOutcome.AlreadyPresent,
                -> update(taskId) {
                    it.copy(
                        phase = CloudUploadPhase.Succeeded,
                        reconciliationBaseline = null,
                        providerCommitHint = null,
                        message = "上传成功 · 已在云盘中确认",
                    )
                }
                is CloudUploadOutcome.Ambiguous -> update(taskId) {
                    it.copy(
                        phase = CloudUploadPhase.Ambiguous,
                        providerCommitHint = outcome.providerCommitHint ?: it.providerCommitHint,
                        message = outcome.message,
                    )
                }
                is CloudUploadOutcome.Failed -> update(taskId) { it.copy(phase = CloudUploadPhase.Failed, message = outcome.message) }
            }
            jobs.remove(taskId)
        }
    }

    private fun launch(
        taskId: String,
        context: AuthenticatedRequestContext,
        binding: CloudUploadAuthorityBinding,
    ) {
        if (jobs[taskId]?.isActive == true) return
        val task = tasks.firstOrNull { it.taskId == taskId } ?: return
        jobs[taskId] = viewModelScope.launch {
            try {
                if (!binding.matches(context)) {
                    update(taskId) {
                        it.copy(
                            phase = CloudUploadPhase.Failed,
                            failureCount = it.failureCount + 1,
                            message = "上传授权已变化。",
                        )
                    }
                    return@launch
                }
                val outcome = repository.upload(
                    context = context,
                    asset = task.asset,
                    onMutationBoundary = { fingerprint, baseline ->
                        persistMutationCheckpoint(taskId, fingerprint, baseline)
                    },
                    onProviderCommitHint = { hint ->
                        persistProviderCommitHint(taskId, hint)
                    },
                ) { progress ->
                    update(taskId) {
                        it.copy(
                            phase = progress.phase,
                            bytesUploaded = progress.bytesUploaded,
                            totalBytes = progress.totalBytes ?: it.totalBytes,
                            message = progressLabel(progress.phase),
                        )
                    }
                }
                when (outcome) {
                    is CloudUploadOutcome.Succeeded -> finishSuccess(taskId, outcome.fingerprint)
                    is CloudUploadOutcome.AlreadyPresent -> finishSuccess(taskId, outcome.fingerprint, "云盘中已存在相同文件")
                    is CloudUploadOutcome.Failed -> update(taskId) {
                        it.copy(
                            phase = CloudUploadPhase.Failed,
                            md5 = outcome.fingerprint?.md5 ?: it.md5,
                            fingerprintSizeBytes = outcome.fingerprint?.sizeBytes ?: it.fingerprintSizeBytes,
                            failureCount = it.failureCount + 1,
                            message = outcome.message,
                        )
                    }
                    is CloudUploadOutcome.Ambiguous -> update(taskId) {
                        it.copy(
                            phase = CloudUploadPhase.Ambiguous,
                            md5 = outcome.fingerprint.md5,
                            fingerprintSizeBytes = outcome.fingerprint.sizeBytes,
                            bytesUploaded = outcome.fingerprint.sizeBytes,
                            totalBytes = outcome.fingerprint.sizeBytes,
                            providerCommitHint = outcome.providerCommitHint ?: it.providerCommitHint,
                            failureCount = it.failureCount + 1,
                            message = outcome.message,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                update(taskId) { current ->
                    when {
                        current.phase == CloudUploadPhase.Ambiguous -> current
                        current.mutationBoundary == CloudUploadMutationBoundary.PossiblyCommitted ||
                            current.phase in setOf(CloudUploadPhase.AddingFiles, CloudUploadPhase.Reconciling) ->
                            current.copy(
                                phase = CloudUploadPhase.Ambiguous,
                                message = "云盘成员写入可能已发生；取消后需重新检查，不能直接重试上传。",
                            )
                        current.phase == CloudUploadPhase.Cancelled -> current
                        else -> current.copy(phase = CloudUploadPhase.Cancelled, message = "已取消上传")
                    }
                }
            } finally {
                jobs.remove(taskId)
            }
        }
    }

    private fun persistMutationCheckpoint(
        taskId: String,
        fingerprint: CloudUploadFingerprint,
        reconciliationBaseline: CloudUploadReconciliationBaseline,
    ): Boolean {
        val next = tasks.map { task ->
            if (task.taskId != taskId) {
                task
            } else {
                task.copy(
                    phase = CloudUploadPhase.AddingFiles,
                    bytesUploaded = fingerprint.sizeBytes,
                    totalBytes = fingerprint.sizeBytes,
                    md5 = fingerprint.md5,
                    fingerprintSizeBytes = fingerprint.sizeBytes,
                    mutationBoundary = CloudUploadMutationBoundary.PossiblyCommitted,
                    reconciliationBaseline = reconciliationBaseline,
                    message = progressLabel(CloudUploadPhase.AddingFiles),
                )
            }
        }
        if (!store.saveStrict(next)) return false
        tasks = next
        return true
    }

    private fun persistProviderCommitHint(
        taskId: String,
        providerCommitHint: CloudUploadProviderCommitHint,
    ): Boolean {
        val next = tasks.map { task ->
            if (task.taskId == taskId) task.copy(providerCommitHint = providerCommitHint) else task
        }
        if (!store.saveStrict(next)) return false
        tasks = next
        return true
    }

    private fun finishSuccess(
        taskId: String,
        fingerprint: CloudUploadFingerprint,
        message: String = "上传成功 · 已在云盘中确认",
    ) {
        update(taskId) {
            it.copy(
                phase = CloudUploadPhase.Succeeded,
                md5 = fingerprint.md5,
                fingerprintSizeBytes = fingerprint.sizeBytes,
                bytesUploaded = fingerprint.sizeBytes,
                totalBytes = fingerprint.sizeBytes,
                reconciliationBaseline = null,
                providerCommitHint = null,
                message = message,
            )
        }
    }

    private fun update(taskId: String, transform: (CloudUploadTask) -> CloudUploadTask) =
        mutate { current -> current.map { if (it.taskId == taskId) transform(it) else it } }

    private fun mutate(transform: (List<CloudUploadTask>) -> List<CloudUploadTask>) {
        tasks = transform(tasks)
        store.save(tasks)
    }

    private fun candidateToAsset(candidate: CloudUploadCandidate): CloudUploadLocalAsset? {
        val track = candidate.track
        if (!candidate.status.selectable) return null
        val location = when (track) {
            is LocalExternalTrack -> track.localLocation
            is DownloadedKugouTrack -> track.localLocation
        }?.takeIf(String::isNotBlank) ?: return null
        val extension = when (track) {
            is LocalExternalTrack -> track.format
            is DownloadedKugouTrack -> track.format
        }?.trim()?.lowercase()?.removePrefix(".")
            ?.takeIf { it in SUPPORTED_AUDIO_EXTENSIONS }
            ?: Uri.parse(location).lastPathSegment?.substringAfterLast('.', "")?.lowercase()
                ?.takeIf { it in SUPPORTED_AUDIO_EXTENSIONS }
            ?: return null
        val providerId = RemoteCatalogRef.parseCanonicalId(track.asPlaybackSong().id)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
            ?.nativeId?.toLongOrNull()?.takeIf { it > 0L }
        return CloudUploadLocalAsset(
            stableAssetId = candidate.sourceAssetId,
            contentLocation = location,
            displayName = track.title.ifBlank { "本地音频" },
            artist = track.artist,
            extension = extension,
            expectedSizeBytes = candidate.sizeBytes,
            durationMs = track.durationMs,
            providerAlbumAudioId = providerId,
        )
    }

    private fun recoverPersistedTask(task: CloudUploadTask): CloudUploadTask = when (task.phase) {
        CloudUploadPhase.Succeeded,
        CloudUploadPhase.Failed,
        CloudUploadPhase.Cancelled,
        CloudUploadPhase.Ambiguous,
        -> task
        CloudUploadPhase.AddingFiles,
        CloudUploadPhase.Reconciling,
        -> if (task.md5 != null && task.fingerprintSizeBytes != null) {
            task.copy(phase = CloudUploadPhase.Ambiguous, message = "应用恢复后需重新确认云盘同步结果")
        } else {
            task.copy(phase = CloudUploadPhase.Failed, message = "上传会话已中断，请重试")
        }
        else -> task.copy(phase = CloudUploadPhase.Failed, message = "上传会话已中断，请重试")
    }

    private fun progressLabel(phase: CloudUploadPhase): String = when (phase) {
        CloudUploadPhase.Preparing -> "正在准备"
        CloudUploadPhase.Hashing -> "正在校验文件"
        CloudUploadPhase.Authorizing -> "正在获取上传授权"
        CloudUploadPhase.Uploading -> "正在上传"
        CloudUploadPhase.Finalizing -> "正在完成文件传输"
        CloudUploadPhase.AddingFiles,
        CloudUploadPhase.Reconciling,
        -> "正在同步云盘"
        CloudUploadPhase.Succeeded -> "上传成功 · 已在云盘中确认"
        CloudUploadPhase.Failed -> "上传失败"
        CloudUploadPhase.Cancelled -> "已取消"
        CloudUploadPhase.Ambiguous -> "正在确认上传结果"
    }

    companion object {
        fun productionFactory(
            context: Context,
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val reader = AndroidCloudUploadAssetReader(appContext.contentResolver)
                    return CloudUploadStateOwner(
                        currentContext = currentContext,
                        repository = KugouCloudUploadRepository(reader),
                        store = CloudUploadTaskStore(File(appContext.filesDir, "cloud_upload_tasks_v1.json")),
                    ) as T
                }
            }
        }
    }
}

internal fun compactPersistedUploadTasks(tasks: List<CloudUploadTask>): List<CloudUploadTask> {
    val merged = linkedMapOf<Triple<String, String, String>, CloudUploadTask>()
    tasks.forEach { task ->
        val key = Triple(task.accountNativeId, task.namespaceToken, task.asset.stableAssetId)
        val inferredFailureCount = task.failureCount.coerceAtLeast(
            if (task.phase == CloudUploadPhase.Failed || task.phase == CloudUploadPhase.Ambiguous) 1 else 0,
        )
        val cumulativeFailureCount = (merged[key]?.failureCount ?: 0) + inferredFailureCount
        merged[key] = task.copy(failureCount = cumulativeFailureCount)
    }
    return merged.values.toList()
}

private class AndroidCloudUploadAssetReader(
    private val contentResolver: ContentResolver,
) : CloudUploadAssetReader {
    override suspend fun fingerprint(asset: CloudUploadLocalAsset): Result<CloudUploadFingerprint> = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openInputStream(Uri.parse(asset.contentLocation))?.use(::fingerprintStream)
                ?: error("ContentResolver returned no stream.")
        }
    }

    override suspend fun streamParts(
        asset: CloudUploadLocalAsset,
        partSizeBytes: Int,
        onPart: suspend (partNumber: Int, bytes: ByteArray, totalBytesRead: Long) -> Unit,
    ): Result<CloudUploadFingerprint> = withContext(Dispatchers.IO) {
        runCatching {
            val input = contentResolver.openInputStream(Uri.parse(asset.contentLocation))
                ?: error("ContentResolver returned no stream.")
            input.use { stream ->
                val digest = MessageDigest.getInstance("MD5")
                val tail = Tail64KiB()
                var total = 0L
                var partNumber = 1
                val buffer = ByteArray(partSizeBytes)
                while (true) {
                    var count = 0
                    while (count < buffer.size) {
                        val read = stream.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        if (read == 0) continue
                        count += read
                    }
                    if (count == 0) break
                    val part = buffer.copyOf(count)
                    digest.update(part)
                    tail.add(part)
                    total += count
                    onPart(partNumber, part, total)
                    partNumber += 1
                    if (count < buffer.size) break
                }
                if (total <= 0L) error("Empty audio file.")
                CloudUploadFingerprint(digest.digest().hex(), total, tail.bytes())
            }
        }
    }

    private fun fingerprintStream(input: java.io.InputStream): CloudUploadFingerprint {
        val digest = MessageDigest.getInstance("MD5")
        val tail = Tail64KiB()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            digest.update(buffer, 0, count)
            tail.add(buffer, count)
            total += count
        }
        if (total <= 0L) error("Empty audio file.")
        return CloudUploadFingerprint(digest.digest().hex(), total, tail.bytes())
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

private class Tail64KiB {
    private val data = ByteArray(64 * 1024)
    private var size = 0
    private var cursor = 0

    fun add(bytes: ByteArray, length: Int = bytes.size) {
        var index = 0
        while (index < length) {
            data[cursor] = bytes[index]
            cursor = (cursor + 1) % data.size
            if (size < data.size) size += 1
            index += 1
        }
    }

    fun bytes(): ByteArray {
        if (size < data.size) return data.copyOf(size)
        return ByteArray(size) { offset -> data[(cursor + offset) % data.size] }
    }
}

private class CloudUploadTaskStore(private val file: File) {
    private val gson = Gson()
    private val type = object : TypeToken<List<CloudUploadTask>>() {}.type
    private val atomicFile = AtomicFile(file)

    fun load(): List<CloudUploadTask> = runCatching {
        if (!atomicFile.baseFile.isFile) {
            emptyList()
        } else {
            atomicFile.openRead().bufferedReader().use { reader ->
                gson.fromJson<List<CloudUploadTask>>(reader, type).orEmpty()
            }
        }
    }.getOrDefault(emptyList())

    fun save(tasks: List<CloudUploadTask>) {
        runCatching { write(tasks) }
    }

    fun saveStrict(tasks: List<CloudUploadTask>): Boolean =
        runCatching { write(tasks) }.isSuccess

    private fun write(tasks: List<CloudUploadTask>) {
        atomicFile.baseFile.parentFile?.mkdirs()
        val stream = atomicFile.startWrite()
        try {
            stream.write(gson.toJson(tasks).toByteArray(Charsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            atomicFile.failWrite(stream)
            throw error
        }
    }
}

private val TERMINAL_UPLOAD_PHASES = setOf(
    CloudUploadPhase.Succeeded,
    CloudUploadPhase.Failed,
    CloudUploadPhase.Cancelled,
    CloudUploadPhase.Ambiguous,
)

private val SUPPORTED_AUDIO_EXTENSIONS = setOf(
    "mp3", "aac", "m4a", "flac", "wav", "ogg", "opus", "wma", "ape",
)
