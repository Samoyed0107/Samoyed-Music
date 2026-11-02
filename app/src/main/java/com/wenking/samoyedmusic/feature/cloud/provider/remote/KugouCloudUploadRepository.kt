package com.wenking.samoyedmusic.feature.cloud.provider.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_ADD_FILES_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_ADD_FILES_URL
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_CLIENT_PART_SIZE_BYTES
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_AUTH_URL
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_INITIATE_URL
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_PART_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadResult
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadAssetReader
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadFingerprint
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadLocalAsset
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadOutcome
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadProgress
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadProviderCommitHint
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadReconciliationBaseline
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.cloudUploadAuthorityBinding
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal class KugouCloudUploadRepository(
    private val assetReader: CloudUploadAssetReader,
    private val readRepository: CloudReadRepository = BackendCloudReadRepository(),
    private val postMutationDelay: suspend (attempt: Int) -> Unit = { attempt ->
        delay(POST_MUTATION_READBACK_DELAYS_MS[attempt])
    },
) : CloudUploadRepository {
    override suspend fun upload(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        onMutationBoundary: (CloudUploadFingerprint, CloudUploadReconciliationBaseline) -> Boolean,
        onProviderCommitHint: (CloudUploadProviderCommitHint) -> Boolean,
        onProgress: (CloudUploadProgress) -> Unit,
    ): CloudUploadOutcome {
        if (context.sessionGeneration.namespace != context.sessionNamespace) {
            return CloudUploadOutcome.Failed("上传授权已失效。")
        }
        onProgress(CloudUploadProgress(CloudUploadPhase.Hashing, totalBytes = asset.expectedSizeBytes))
        val fingerprint = assetReader.fingerprint(asset).getOrElse {
            return CloudUploadOutcome.Failed("无法读取本地音频文件。")
        }
        if (asset.expectedSizeBytes != null && asset.expectedSizeBytes != fingerprint.sizeBytes) {
            return CloudUploadOutcome.Failed("本地文件在上传准备期间发生了变化。", fingerprint)
        }
        val pre = when (val read = readRepository.load(context)) {
            is CloudReadResult.Success -> read.snapshot
            is CloudReadResult.Failure -> return CloudUploadOutcome.Failed("无法读取当前云盘状态，未开始上传。", fingerprint)
        }
        exactMembership(pre.orderedItems, fingerprint, context)?.let {
            return CloudUploadOutcome.AlreadyPresent(it, fingerprint)
        }
        val reconciliationBaseline = reconciliationBaseline(pre.orderedItems, asset, fingerprint, context)
        val listVersion = pre.providerListVersion
            ?: return CloudUploadOutcome.Failed("Provider 未返回可验证的云盘 list_ver，未开始上传。", fingerprint)

        onProgress(CloudUploadProgress(CloudUploadPhase.Authorizing, totalBytes = fingerprint.sizeBytes))
        val authorization = executeJson(
            context,
            AuthenticatedRequest(
                backend = context.sessionNamespace.backend,
                purpose = CLOUD_WRITE_UPLOAD_AUTH_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_AUTH_URL,
                query = mapOf("filename" to fingerprint.md5),
            ),
        )?.string("authorization")
            ?: return CloudUploadOutcome.Failed("Provider 未授予上传能力。", fingerprint)

        val initiate = executeJson(
            context,
            AuthenticatedRequest(
                backend = context.sessionNamespace.backend,
                purpose = CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE,
                endpoint = CLOUD_WRITE_UPLOAD_INITIATE_URL,
                method = "POST",
                query = mapOf(
                    "filename" to fingerprint.md5,
                    "extendname" to asset.extension,
                    "filesize" to fingerprint.sizeBytes.toString(),
                    "authorization" to authorization,
                ),
                binaryBody = fingerprint.tail64KiB,
            ),
        ) ?: return CloudUploadOutcome.Failed("Provider 未确认上传初始化结果。", fingerprint)
        val multipartRequired = initiate.boolean("multipart_required") ?: true
        val initiateReceipt = initiate.string("receipt")
        var finalReceipt = initiateReceipt

        if (multipartRequired) {
            val uploadId = initiate.providerCapability("upload_id")
                ?: return CloudUploadOutcome.Failed("Provider 上传事务缺少 upload_id。", fingerprint)
            val externalHost = initiate.string("external_host")
                ?: return CloudUploadOutcome.Failed("Provider 上传事务缺少上传主机。", fingerprint)

            onProgress(CloudUploadProgress(CloudUploadPhase.Uploading, 0L, fingerprint.sizeBytes))
            var lastPart = 0
            val streamed = try {
                assetReader.streamParts(asset, CLOUD_WRITE_CLIENT_PART_SIZE_BYTES) { partNumber, bytes, totalBytes ->
                    val ack = executeJson(
                        context,
                        AuthenticatedRequest(
                            backend = context.sessionNamespace.backend,
                            purpose = CLOUD_WRITE_UPLOAD_PART_PURPOSE,
                            endpoint = CLOUD_WRITE_UPLOAD_PART_LOGICAL_ENDPOINT,
                            method = "POST",
                            query = mapOf(
                                "external_host" to externalHost,
                                "authorization" to authorization,
                                "filename" to fingerprint.md5,
                                "partnumber" to partNumber.toString(),
                                "upload_id" to uploadId,
                            ),
                            binaryBody = bytes,
                        ),
                    )
                    if (ack?.boolean("provider_part_accepted") != true) {
                        throw UploadProtocolFailure("Provider 未确认上传分片。")
                    }
                    ack.positiveLong("partnumber")?.let { acknowledged ->
                        if (acknowledged != partNumber.toLong()) throw UploadProtocolFailure("Provider 分片序号不一致。")
                    }
                    lastPart = partNumber
                    onProgress(CloudUploadProgress(CloudUploadPhase.Uploading, totalBytes, fingerprint.sizeBytes))
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    return CloudUploadOutcome.Failed(error.message ?: "上传音频数据失败。", fingerprint)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: UploadProtocolFailure) {
                return CloudUploadOutcome.Failed(failure.message ?: "上传音频数据失败。", fingerprint)
            }
            if (streamed.md5 != fingerprint.md5 || streamed.sizeBytes != fingerprint.sizeBytes) {
                return CloudUploadOutcome.Failed("本地文件在上传期间发生了变化，未提交云盘成员关系。", fingerprint)
            }
            if (lastPart <= 0) return CloudUploadOutcome.Failed("未上传任何音频分片。", fingerprint)

            onProgress(CloudUploadProgress(CloudUploadPhase.Finalizing, fingerprint.sizeBytes, fingerprint.sizeBytes))
            val complete = executeJson(
                context,
                AuthenticatedRequest(
                    backend = context.sessionNamespace.backend,
                    purpose = CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE,
                    endpoint = CLOUD_WRITE_UPLOAD_COMPLETE_LOGICAL_ENDPOINT,
                    method = "POST",
                    query = mapOf(
                        "external_host" to externalHost,
                        "authorization" to authorization,
                        "filename" to fingerprint.md5,
                        "partnumber" to lastPart.toString(),
                        "upload_id" to uploadId,
                    ),
                ),
            )
            if (complete?.boolean("provider_complete_accepted") != true) {
                return CloudUploadOutcome.Failed("Provider 未确认文件传输完成。", fingerprint)
            }
            finalReceipt = complete.string("receipt") ?: initiateReceipt
        } else {
            val providerFilename = initiate.string("x-bss-filename")
                ?: return CloudUploadOutcome.Failed("Provider 秒传结果缺少文件标识。", fingerprint)
            if (context.sessionNamespace.backend == com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD &&
                !providerFilename.equals(fingerprint.md5, ignoreCase = true)
            ) {
                return CloudUploadOutcome.Failed("Provider 秒传文件标识与当前文件不一致。", fingerprint)
            }
        }

        if (!onMutationBoundary(fingerprint, reconciliationBaseline)) {
            return CloudUploadOutcome.Failed(
                "无法持久化云盘提交检查点，未执行成员写入。",
                fingerprint,
            )
        }
        onProgress(CloudUploadProgress(CloudUploadPhase.AddingFiles, fingerprint.sizeBytes, fingerprint.sizeBytes))
        var cancelledAfterMembershipMutation = false
        val addAck = try {
            executeJson(
                context,
                AuthenticatedRequest(
                    backend = context.sessionNamespace.backend,
                    purpose = CLOUD_WRITE_ADD_FILES_PURPOSE,
                    endpoint = CLOUD_WRITE_ADD_FILES_URL,
                    method = "POST",
                    body = buildAddFilesBody(asset, fingerprint, listVersion, finalReceipt),
                ),
            )
        } catch (_: CancellationException) {
            // Add-Files is the membership mutation boundary. Once dispatch may have happened,
            // cancellation cannot truthfully be reported as a simple local cancellation.
            cancelledAfterMembershipMutation = true
            null
        }
        onProgress(CloudUploadProgress(CloudUploadPhase.Reconciling, fingerprint.sizeBytes, fingerprint.sizeBytes))
        val commitHint = addAck
            ?.takeIf { it.boolean("provider_commit_accepted") == true }
            ?.let {
                CloudUploadProviderCommitHint(
                    providerKvId = it.string("provider_kv_id"),
                    providerListVersion = it.nonnegativeLong("provider_list_ver"),
                )
            }
        if (commitHint != null && !onProviderCommitHint(commitHint)) {
            return CloudUploadOutcome.Ambiguous(
                "Provider 已返回上传成员标识，但本地待确认状态暂未完成持久化；请重新检查。",
                fingerprint,
                commitHint,
            )
        }
        val reconciled = if (cancelledAfterMembershipMutation) {
            withContext(NonCancellable) {
                reconcileAfterMutation(context, asset, fingerprint, reconciliationBaseline, commitHint)
            }
        } else {
            reconcileAfterMutation(context, asset, fingerprint, reconciliationBaseline, commitHint)
        }
        if (reconciled is CloudUploadOutcome.Succeeded) return reconciled
        if (addAck?.boolean("provider_commit_accepted") == true) return reconciled
        return when (reconciled) {
            is CloudUploadOutcome.Ambiguous -> CloudUploadOutcome.Ambiguous(
                if (cancelledAfterMembershipMutation) {
                    "上传提交在取消后无法确认；已回读云盘但仍未得到确定结果。"
                } else {
                    "文件数据已完成上传；Provider 提交响应不确定，回读后仍无法确认成员状态。"
                },
                fingerprint,
                commitHint,
            )
            is CloudUploadOutcome.Failed -> CloudUploadOutcome.Ambiguous(
                "文件数据已完成上传；Provider 提交结果不确定且云盘回读未能确认。",
                fingerprint,
                commitHint,
            )
            is CloudUploadOutcome.AlreadyPresent -> CloudUploadOutcome.Succeeded(reconciled.membership, fingerprint)
            is CloudUploadOutcome.Succeeded -> reconciled
        }
    }

    override suspend fun reconcile(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        baseline: CloudUploadReconciliationBaseline?,
        providerCommitHint: CloudUploadProviderCommitHint?,
    ): CloudUploadOutcome = reconcileOnce(context, asset, fingerprint, baseline, providerCommitHint).outcome

    private suspend fun reconcileAfterMutation(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        baseline: CloudUploadReconciliationBaseline?,
        commitHint: CloudUploadProviderCommitHint?,
    ): CloudUploadOutcome {
        var last = reconcileOnce(context, asset, fingerprint, baseline, commitHint)
        if (!last.retryable) return last.outcome
        for (attempt in POST_MUTATION_READBACK_DELAYS_MS.indices) {
            postMutationDelay(attempt)
            last = reconcileOnce(context, asset, fingerprint, baseline, commitHint)
            if (!last.retryable) return last.outcome
        }
        return last.outcome
    }

    private suspend fun reconcileOnce(
        context: AuthenticatedRequestContext,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        baseline: CloudUploadReconciliationBaseline?,
        commitHint: CloudUploadProviderCommitHint?,
    ): ReconcileProbe = when (val read = readRepository.load(context)) {
        is CloudReadResult.Failure -> ReconcileProbe(
            outcome = CloudUploadOutcome.Ambiguous("云盘回读失败，上传结果待确认。", fingerprint, commitHint),
            retryable = read.failure in POST_MUTATION_RETRYABLE_READ_FAILURES,
        )
        is CloudReadResult.Success -> {
            val snapshot = read.snapshot
            if (
                snapshot.accountIdentity != context.accountIdentity ||
                snapshot.sessionGeneration != context.sessionGeneration
            ) {
                ReconcileProbe(
                    CloudUploadOutcome.Ambiguous("云盘回读不属于当前上传会话，结果待确认。", fingerprint, commitHint),
                    retryable = false,
                )
            } else {
                emitReconcileSnapshotDiagnostics(snapshot, asset, fingerprint, context)
                val hintedMembership = commitHint?.providerKvId?.let { providerKvId ->
                    snapshot.orderedItems
                        .filter {
                            it.membershipId.accountIdentity == context.accountIdentity &&
                                it.membershipId.sessionNamespace == context.sessionNamespace &&
                                it.membershipId.providerKvId == providerKvId
                        }
                        .singleOrNull()
                }
                if (commitHint?.providerKvId != null && hintedMembership == null) {
                    ReconcileProbe(
                        CloudUploadOutcome.Ambiguous("Provider 尚未在云盘回读中确认该文件。", fingerprint, commitHint),
                        retryable = true,
                    )
                } else {
                    val snapshotBehindCommit = commitHint?.providerListVersion?.let { committedVersion ->
                        snapshot.providerListVersion?.let { it < committedVersion } == true
                    } == true
                    val membership = hintedMembership ?: if (snapshotBehindCommit) {
                        null
                    } else {
                        reconciledMembership(snapshot.orderedItems, asset, fingerprint, context, baseline)
                    }
                    if (membership != null) {
                        ReconcileProbe(CloudUploadOutcome.Succeeded(membership, fingerprint), retryable = false)
                    } else {
                        ReconcileProbe(
                            CloudUploadOutcome.Ambiguous("Provider 尚未在云盘回读中确认该文件。", fingerprint, commitHint),
                            retryable = true,
                        )
                    }
                }
            }
        }
    }

    private suspend fun executeJson(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): JsonObject? {
        val stage = request.purpose.value
        RuntimeClosureDiagnostics.cloudWriteRequest(
            stage = stage,
            backend = request.backend,
            method = request.method,
            binaryBytes = request.binaryBody?.size,
            fileSizeBytes = request.query["filesize"]?.toLongOrNull(),
            extension = request.query["extendname"],
            sessionNamespaceMatchesGeneration = context.sessionGeneration.namespace == context.sessionNamespace,
        )
        val response = try {
            context.executor.execute(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            RuntimeClosureDiagnostics.cloudWriteResult(
                stage, request.backend, null, null, false, "SOCKET_TIMEOUT_EXCEPTION",
            )
            return null
        } catch (error: Exception) {
            RuntimeClosureDiagnostics.cloudWriteResult(
                stage, request.backend, null, null, false, error::class.java.simpleName,
            )
            return null
        }
        RuntimeClosureDiagnostics.cloudWriteResult(
            stage = stage,
            backend = request.backend,
            httpStatus = response.statusCode,
            transportCategory = response.failureCategory,
            transformedBodyPresent = response.body.isNotBlank(),
        )
        if (response.statusCode == AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS || response.statusCode !in 200..299) return null
        return runCatching {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        }.getOrNull()
    }

    private fun emitReconcileSnapshotDiagnostics(
        snapshot: CloudReadSnapshot,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        context: AuthenticatedRequestContext,
    ) {
        val expectedHash = fingerprint.md5.lowercase()
        val expectedFileName = providerCloudFileName(asset)
        val scoped = snapshot.orderedItems.filter {
            it.membershipId.accountIdentity == context.accountIdentity &&
                it.membershipId.sessionNamespace == context.sessionNamespace
        }
        fun hashMatches(item: CloudProviderItem): Boolean =
            expectedHash in listOfNotNull(item.providerHash, item.providerStandardHash).map(String::lowercase)
        fun sizeMatches(item: CloudProviderItem): Boolean =
            item.sizeBytes == null || item.sizeBytes == fingerprint.sizeBytes
        fun filenameMatches(item: CloudProviderItem): Boolean =
            item.fileName?.equals(expectedFileName, ignoreCase = true) == true
        RuntimeClosureDiagnostics.cloudUploadReconcileSnapshot(
            backend = context.sessionNamespace.backend,
            itemCount = scoped.size,
            hashMatches = scoped.count(::hashMatches),
            sizeMatches = scoped.count(::sizeMatches),
            filenameMatches = scoped.count(::filenameMatches),
            hashSizeMatches = scoped.count { hashMatches(it) && sizeMatches(it) },
            filenameSizeMatches = scoped.count { filenameMatches(it) && sizeMatches(it) },
            listVersionPresent = snapshot.providerListVersion != null,
        )
    }

    private fun reconciledMembership(
        items: List<CloudProviderItem>,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        context: AuthenticatedRequestContext,
        baseline: CloudUploadReconciliationBaseline?,
    ): CloudProviderItem? {
        exactMembership(items, fingerprint, context)?.let { return it }
        if (
            baseline == null ||
            !baseline.matches(context, asset, fingerprint) ||
            !baseline.filenameSizeEvidenceComplete
        ) return null
        val preExistingIds = baseline.preExistingFilenameSizeMembershipIds.toHashSet()
        return filenameSizeCandidates(items, asset, fingerprint, context)
            .filterNot { it.membershipId.providerKvId in preExistingIds }
            .singleOrNull()
    }

    private fun reconciliationBaseline(
        items: List<CloudProviderItem>,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        context: AuthenticatedRequestContext,
    ): CloudUploadReconciliationBaseline {
        val ids = filenameSizeCandidates(items, asset, fingerprint, context)
            .map { it.membershipId.providerKvId }
            .distinct()
        return CloudUploadReconciliationBaseline(
            authority = context.cloudUploadAuthorityBinding(),
            stableAssetId = asset.stableAssetId,
            fingerprintMd5 = fingerprint.md5,
            fingerprintSizeBytes = fingerprint.sizeBytes,
            preExistingFilenameSizeMembershipIds = ids.take(MAX_PREEXISTING_FILENAME_SIZE_MEMBERSHIPS),
            filenameSizeEvidenceComplete = ids.size <= MAX_PREEXISTING_FILENAME_SIZE_MEMBERSHIPS,
        )
    }

    private fun filenameSizeCandidates(
        items: List<CloudProviderItem>,
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        context: AuthenticatedRequestContext,
    ): List<CloudProviderItem> {
        val acceptedNames = setOf(
            providerCloudFileName(asset),
            "${asset.displayName}.${asset.extension}",
        )
        return items.filter { item ->
            item.membershipId.accountIdentity == context.accountIdentity &&
                item.membershipId.sessionNamespace == context.sessionNamespace &&
                item.sizeBytes == fingerprint.sizeBytes &&
                item.fileName?.let { fileName -> acceptedNames.any { it.equals(fileName, ignoreCase = true) } } == true
        }
    }

    private fun exactMembership(
        items: List<CloudProviderItem>,
        fingerprint: CloudUploadFingerprint,
        context: AuthenticatedRequestContext,
    ): CloudProviderItem? =
        items.firstOrNull { item ->
            val hashes = listOfNotNull(item.providerHash, item.providerStandardHash).map(String::lowercase)
            item.membershipId.accountIdentity == context.accountIdentity &&
                item.membershipId.sessionNamespace == context.sessionNamespace &&
                fingerprint.md5 in hashes &&
                (item.sizeBytes == null || item.sizeBytes == fingerprint.sizeBytes)
        }

    private fun buildAddFilesBody(
        asset: CloudUploadLocalAsset,
        fingerprint: CloudUploadFingerprint,
        listVersion: Long,
        receipt: String?,
    ): String {
        val row = JsonObject().apply {
            addProperty("name", providerCloudFileName(asset))
            addProperty("ext", asset.extension)
            addProperty("author_name", asset.artist)
            addProperty("hash", fingerprint.md5)
            addProperty("hash_std", fingerprint.md5)
            addProperty("audio_id", 0)
            addProperty("bitrate", 0)
            addProperty("album_audio_id", asset.providerAlbumAudioId ?: 0L)
            addProperty("size", fingerprint.sizeBytes)
            addProperty("timelen", asset.durationMs)
            receipt?.takeIf(String::isNotBlank)?.let { addProperty("receipt", it) }
        }
        return JsonObject().apply {
            add("data", com.google.gson.JsonArray().apply { add(row) })
            addProperty("list_ver", listVersion)
        }.toString()
    }

    private fun providerCloudFileName(asset: CloudUploadLocalAsset): String =
        "${asset.artist} - ${asset.displayName}.${asset.extension}"

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf(String::isNotBlank)

    private fun JsonObject.providerCapability(name: String): String? {
        val primitive = get(name)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
        if (!primitive.isString && !primitive.isNumber) return null
        return primitive.asString.trim().takeIf { it.isNotEmpty() && it.length <= 8_192 && it.none(Char::isISOControl) }
    }

    private fun JsonObject.positiveLong(name: String): Long? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong?.takeIf { it > 0L }

    private fun JsonObject.nonnegativeLong(name: String): Long? =
        get(name)?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isNumber || it.asJsonPrimitive.isString) }
            ?.asString
            ?.takeIf { it.matches(Regex("0|[1-9][0-9]*")) }
            ?.toLongOrNull()

    private fun JsonObject.boolean(name: String): Boolean? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

    private class UploadProtocolFailure(message: String) : RuntimeException(message)

    private data class ReconcileProbe(
        val outcome: CloudUploadOutcome,
        val retryable: Boolean,
    )
}

private const val MAX_PREEXISTING_FILENAME_SIZE_MEMBERSHIPS = 64
private val POST_MUTATION_READBACK_DELAYS_MS = longArrayOf(250L, 750L, 1_500L, 2_500L)
private val POST_MUTATION_RETRYABLE_READ_FAILURES = setOf(
    CloudReadFailure.Network,
    CloudReadFailure.Timeout,
    CloudReadFailure.RateLimited,
    CloudReadFailure.InvalidResponse,
)
