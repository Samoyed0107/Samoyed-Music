package com.wenking.samoyedmusic.feature.cloud.provider

import com.google.gson.Gson
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_ADD_FILES_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.CLOUD_WRITE_UPLOAD_PART_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.CloudUploadTask
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudUploadRepository
import java.util.ArrayDeque
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudUploadRepositoryStateTest {
    @Test
    fun ambiguousAddFilesResponse_requiresReadbackAndCanConvergeToSuccess() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val uploaded = item(context, fingerprint)
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, emptyList(), listVersion = 9),
                    success(context, listOf(uploaded), listVersion = 10),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val phases = mutableListOf<CloudUploadPhase>()
        var checkpointed: CloudUploadFingerprint? = null
        var checkpointBaseline: CloudUploadReconciliationBaseline? = null
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.upload(
            context.withExecutor { request ->
                requests += request
                providerResponse(request, addFilesResponse = AuthenticatedResponse(503, ""))
            },
            asset(),
            onMutationBoundary = { actualFingerprint, baseline ->
                checkpointed = actualFingerprint
                checkpointBaseline = baseline
                true
            },
        ) { phases += it.phase }

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
        assertEquals(fingerprint, checkpointed)
        assertTrue(requireNotNull(checkpointBaseline).preExistingFilenameSizeMembershipIds.isEmpty())
        assertEquals(2, reads.loadCount)
        assertEquals(1, requests.count { it.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE })
        val initiate = requests.single { it.purpose == CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE }
        assertArrayEquals(fingerprint.tail64KiB, requireNotNull(initiate.binaryBody))
        val opaqueUploadId = "UP-opaque-18446744073709551616"
        requests.filter { it.purpose == CLOUD_WRITE_UPLOAD_PART_PURPOSE || it.purpose == CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE }
            .forEach { assertEquals(opaqueUploadId, it.query["upload_id"]) }
        val addFiles = requests.single { it.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE }
        assertTrue(requireNotNull(addFiles.body).contains("\"name\":\"Artist - Upload song.mp3\""))
        assertTrue(requireNotNull(addFiles.body).contains("\"list_ver\":9"))
        assertTrue(CloudUploadPhase.Reconciling in phases)
    }

    @Test
    fun providerSecondUpload_skipsPartAndComplete_thenCommitsMembership() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val uploaded = item(context, fingerprint)
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, emptyList(), listVersion = 7),
                    success(context, listOf(uploaded), listVersion = 8),
                ),
            ),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val phases = mutableListOf<CloudUploadPhase>()
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.upload(
            context.withExecutor { request ->
                requests += request
                when (request.purpose) {
                    CLOUD_WRITE_UPLOAD_AUTH_PURPOSE -> AuthenticatedResponse(200, """{"authorization":"auth-capability"}""")
                    CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"multipart_required":false,"x-bss-filename":"${fingerprint.md5}","x-bss-hash":"server-hash","receipt":"receipt-second"}""",
                    )
                    CLOUD_WRITE_ADD_FILES_PURPOSE -> AuthenticatedResponse(200, """{"provider_commit_accepted":true}""")
                    else -> error("second-upload path must not dispatch ${request.purpose.value}")
                }
            },
            asset(),
        ) { phases += it.phase }

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
        assertEquals(0, requests.count { it.purpose == CLOUD_WRITE_UPLOAD_PART_PURPOSE })
        assertEquals(0, requests.count { it.purpose == CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE })
        assertEquals(1, requests.count { it.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE })
        val addFilesBody = requireNotNull(requests.single { it.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE }.body)
        assertTrue(addFilesBody.contains("\"hash\":\"${fingerprint.md5}\""))
        assertTrue(addFilesBody.contains("\"receipt\":\"receipt-second\""))
        assertTrue(CloudUploadPhase.Uploading !in phases)
        assertTrue(CloudUploadPhase.Finalizing !in phases)
        assertTrue(CloudUploadPhase.AddingFiles in phases)
    }

    @Test
    fun cancellationAtMembershipMutation_doesNonCancellableReadbackInsteadOfReportingPlainCancel() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val uploaded = item(context, fingerprint)
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, emptyList(), listVersion = 4),
                    success(context, listOf(uploaded), listVersion = 5),
                ),
            ),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.upload(
            context.withExecutor { request ->
                if (request.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE) {
                    throw CancellationException("caller cancelled after mutation dispatch")
                }
                providerResponse(request)
            },
            asset(),
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun rejectedMutationCheckpoint_stopsBeforeAddFilesDispatch() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, emptyList(), listVersion = 4))),
        )
        val requests = mutableListOf<AuthenticatedRequest>()
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.upload(
            context.withExecutor { request ->
                requests += request
                providerResponse(request)
            },
            asset(),
            onMutationBoundary = { _, _ -> false },
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Failed)
        assertEquals(0, requests.count { it.purpose == CLOUD_WRITE_ADD_FILES_PURPOSE })
    }

    @Test
    fun unchangedPreExistingFilenameSizeCandidate_doesNotProveThisUploadSucceeded() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val oldMembership = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-old", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = "22222222222222222222222222222222",
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(oldMembership), listVersion = 21),
                    success(context, listOf(oldMembership), listVersion = 21),
                    success(context, listOf(oldMembership), listVersion = 21),
                    success(context, listOf(oldMembership), listVersion = 21),
                    success(context, listOf(oldMembership), listVersion = 21),
                    success(context, listOf(oldMembership), listVersion = 21),
                ),
            ),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads, postMutationDelay = {})

        val outcome = repository.upload(
            context.withExecutor { request ->
                providerResponse(request, addFilesResponse = AuthenticatedResponse(503, ""))
            },
            asset(),
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
        assertEquals(6, reads.loadCount)
    }

    @Test
    fun providerReturnedKvIdCannotBeReplacedByDifferentSameNameSizeCandidate() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val wrongCandidate = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-other", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = "22222222222222222222222222222222",
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val pre = success(context, emptyList(), listVersion = 9)
        val wrongPost = success(context, listOf(wrongCandidate), listVersion = 10)
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(pre, wrongPost, wrongPost, wrongPost, wrongPost, wrongPost)),
        )
        val repository = KugouCloudUploadRepository(
            FakeAssetReader(fingerprint),
            reads,
            postMutationDelay = {},
        )

        val outcome = repository.upload(
            context.withExecutor { request ->
                providerResponse(
                    request,
                    addFilesResponse = AuthenticatedResponse(
                        200,
                        """{"provider_commit_accepted":true,"provider_list_ver":10,"provider_kv_id":"kv-upload"}""",
                    ),
                )
            },
            asset(),
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
        assertEquals(6, reads.loadCount)
    }

    @Test
    fun rejectedProviderHintCheckpoint_returnsHintedAmbiguousBeforeReadbackCanSuspend() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, emptyList(), listVersion = 9))),
        )
        val repository = KugouCloudUploadRepository(
            FakeAssetReader(fingerprint),
            reads,
            postMutationDelay = { error("checkpoint failure must stop before delayed readback") },
        )
        var capturedHint: CloudUploadProviderCommitHint? = null

        val outcome = repository.upload(
            context.withExecutor { request ->
                providerResponse(
                    request,
                    addFilesResponse = AuthenticatedResponse(
                        200,
                        """{"provider_commit_accepted":true,"provider_list_ver":10,"provider_kv_id":"kv-upload"}""",
                    ),
                )
            },
            asset(),
            onProviderCommitHint = { hint ->
                capturedHint = hint
                false
            },
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
        assertEquals("kv-upload", capturedHint?.providerKvId)
        assertEquals(10L, capturedHint?.providerListVersion)
        assertEquals(capturedHint, (outcome as CloudUploadOutcome.Ambiguous).providerCommitHint)
        assertEquals(1, reads.loadCount)
    }

    @Test
    fun recheckWithPersistedProviderKvIdCannotAcceptDifferentSameNameSizeCandidate() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val wrongCandidate = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-other", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = "22222222222222222222222222222222",
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(wrongCandidate), listVersion = 10))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(
            context,
            asset(),
            fingerprint,
            baseline(context),
            CloudUploadProviderCommitHint(providerKvId = "kv-upload", providerListVersion = 10),
        )

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun reconcileAfterMutation_acceptsUniqueFilenameAndCompatibleSize_whenProviderHashDiffers() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val uploaded = item(context, fingerprint).copy(
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = "22222222222222222222222222222222",
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(uploaded), listVersion = 12))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(context, asset(), fingerprint, baseline(context))

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
    }

    @Test
    fun uploadWaitsForEventualReadbackAndConfirmsProviderReturnedKvId() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val uploaded = item(context, fingerprint).copy(
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = "22222222222222222222222222222222",
            fileName = "Provider canonicalized name.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, emptyList(), listVersion = 9),
                    success(context, emptyList(), listVersion = 9),
                    success(context, listOf(uploaded), listVersion = 10),
                ),
            ),
        )
        val repository = KugouCloudUploadRepository(
            FakeAssetReader(fingerprint),
            reads,
            postMutationDelay = {},
        )

        val outcome = repository.upload(
            context.withExecutor { request ->
                providerResponse(
                    request,
                    addFilesResponse = AuthenticatedResponse(
                        200,
                        """{"provider_commit_accepted":true,"provider_list_ver":10,"provider_kv_id":"kv-upload"}""",
                    ),
                )
            },
            asset(),
        ) {}

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
        assertEquals("kv-upload", (outcome as CloudUploadOutcome.Succeeded).membership.membershipId.providerKvId)
        assertEquals(3, reads.loadCount)
    }

    @Test
    fun reconcileAfterMutation_rejectsUnchangedPreExistingFilenameSizeCandidate() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val oldMembership = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-old", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(oldMembership), listVersion = 13))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(context, asset(), fingerprint, baseline(context, "kv-old"))

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun reconcileAfterMutation_acceptsOneNewCandidateBesideUnchangedPreExistingCandidate() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val oldMembership = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-old", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val newMembership = oldMembership.copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-new", context.sessionNamespace),
            providerHash = "22222222222222222222222222222222",
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(oldMembership, newMembership), listVersion = 14))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(context, asset(), fingerprint, baseline(context, "kv-old"))

        assertTrue(outcome is CloudUploadOutcome.Succeeded)
        assertEquals("kv-new", (outcome as CloudUploadOutcome.Succeeded).membership.membershipId.providerKvId)
    }

    @Test
    fun reconcileWithoutPersistedBaseline_doesNotUseFilenameSizeFallback_butExactHashStillWorks() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val canonicalized = item(context, fingerprint).copy(
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val exact = item(context, fingerprint)
        val reads = RecordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(canonicalized), listVersion = 15),
                    success(context, listOf(exact), listVersion = 16),
                ),
            ),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val withoutBaseline = repository.reconcile(context, asset(), fingerprint)
        val exactHash = repository.reconcile(context, asset(), fingerprint)

        assertTrue(withoutBaseline is CloudUploadOutcome.Ambiguous)
        assertTrue(exactHash is CloudUploadOutcome.Succeeded)
    }

    @Test
    fun persistedBaseline_afterTaskRestore_recheckStillRejectsUnchangedOldCandidate() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val oldMembership = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-old", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val persistedTask = CloudUploadTask(
            taskId = "task-restored",
            accountNativeId = context.accountIdentity.nativeUserId,
            namespaceToken = context.sessionNamespace.storageToken,
            admittedGeneration = context.sessionGeneration.value,
            asset = asset(),
            phase = CloudUploadPhase.Ambiguous,
            md5 = fingerprint.md5,
            fingerprintSizeBytes = fingerprint.sizeBytes,
            mutationBoundary = CloudUploadMutationBoundary.PossiblyCommitted,
            reconciliationBaseline = baseline(context, "kv-old"),
        )
        val restoredTask = Gson().fromJson(Gson().toJson(persistedTask), CloudUploadTask::class.java)
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(oldMembership), listVersion = 17))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(
            context,
            restoredTask.asset,
            fingerprint,
            restoredTask.reconciliationBaseline,
        )

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun filenameSizeFallback_rejectsBaselineFromDifferentSessionGeneration() = runBlocking {
        val oldContext = context()
        val currentContext = oldContext.copy(sessionGeneration = SessionGeneration(oldContext.sessionGeneration.value + 1))
        val fingerprint = fingerprint()
        val canonicalized = item(currentContext, fingerprint).copy(
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(currentContext, listOf(canonicalized), listVersion = 18))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(currentContext, asset(), fingerprint, baseline(oldContext))

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun filenameSizeFallback_rejectsBaselineFromDifferentFingerprint() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val canonicalized = item(context, fingerprint).copy(
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(canonicalized), listVersion = 19))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)
        val wrongFingerprintBaseline = baseline(context).copy(
            fingerprintMd5 = "00000000000000000000000000000000",
        )

        val outcome = repository.reconcile(context, asset(), fingerprint, wrongFingerprintBaseline)

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun reconcileAfterMutation_rejectsAmbiguousDuplicateFilenameFallback() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val first = item(context, fingerprint).copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-a", context.sessionNamespace),
            providerHash = "11111111111111111111111111111111",
            providerStandardHash = null,
            fileName = "Artist - Upload song.mp3",
            sizeBytes = fingerprint.sizeBytes,
        )
        val second = first.copy(
            membershipId = CloudMembershipId(context.accountIdentity, "kv-b", context.sessionNamespace),
            providerHash = "22222222222222222222222222222222",
        )
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(context, listOf(first, second), listVersion = 13))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(context, asset(), fingerprint, baseline(context))

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
    }

    @Test
    fun reconcileRejectsMatchingHashFromDifferentSessionSnapshot() = runBlocking {
        val context = context()
        val fingerprint = fingerprint()
        val staleContext = context.copy(sessionGeneration = SessionGeneration(context.sessionGeneration.value + 1))
        val staleItem = item(staleContext, fingerprint)
        val reads = RecordingReadRepository(
            ArrayDeque(listOf(success(staleContext, listOf(staleItem), listVersion = 6))),
        )
        val repository = KugouCloudUploadRepository(FakeAssetReader(fingerprint), reads)

        val outcome = repository.reconcile(context, asset(), fingerprint)

        assertTrue(outcome is CloudUploadOutcome.Ambiguous)
        assertEquals(1, reads.loadCount)
    }

    private fun baseline(
        context: AuthenticatedRequestContext,
        vararg providerKvIds: String,
    ) = CloudUploadReconciliationBaseline(
        authority = context.cloudUploadAuthorityBinding(),
        stableAssetId = asset().stableAssetId,
        fingerprintMd5 = fingerprint().md5,
        fingerprintSizeBytes = fingerprint().sizeBytes,
        preExistingFilenameSizeMembershipIds = providerKvIds.toList(),
        filenameSizeEvidenceComplete = true,
    )

    private fun providerResponse(
        request: AuthenticatedRequest,
        addFilesResponse: AuthenticatedResponse = AuthenticatedResponse(
            200,
            """{"provider_commit_accepted":true}""",
        ),
    ): AuthenticatedResponse = when (request.purpose) {
        CLOUD_WRITE_UPLOAD_AUTH_PURPOSE -> AuthenticatedResponse(200, """{"authorization":"auth-capability"}""")
        CLOUD_WRITE_UPLOAD_INITIATE_PURPOSE -> AuthenticatedResponse(
            200,
            """{"upload_id":"UP-opaque-18446744073709551616","external_host":"upload.example.com"}""",
        )
        CLOUD_WRITE_UPLOAD_PART_PURPOSE -> AuthenticatedResponse(
            200,
            """{"provider_part_accepted":true,"partnumber":1}""",
        )
        CLOUD_WRITE_UPLOAD_COMPLETE_PURPOSE -> AuthenticatedResponse(
            200,
            """{"provider_complete_accepted":true,"receipt":"receipt-1"}""",
        )
        CLOUD_WRITE_ADD_FILES_PURPOSE -> addFilesResponse
        else -> error("unexpected request purpose: ${request.purpose.value}")
    }

    private fun context(): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "upload-user"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("executor not installed") },
    )

    private fun AuthenticatedRequestContext.withExecutor(
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ): AuthenticatedRequestContext = copy(
        executor = AuthenticatedRequestExecutor { request -> execute(request) },
    )

    private fun asset() = CloudUploadLocalAsset(
        stableAssetId = "external:1",
        contentLocation = "content://media/external/audio/media/1",
        displayName = "Upload song",
        artist = "Artist",
        extension = "mp3",
        expectedSizeBytes = 4L,
        durationMs = 180_000L,
        providerAlbumAudioId = 123L,
    )

    private fun fingerprint() = CloudUploadFingerprint(
        md5 = "abcdef0123456789abcdef0123456789",
        sizeBytes = 4L,
        tail64KiB = byteArrayOf(1, 2, 3, 4),
    )

    private fun item(
        context: AuthenticatedRequestContext,
        fingerprint: CloudUploadFingerprint,
    ) = CloudProviderItem(
        membershipId = CloudMembershipId(
            context.accountIdentity,
            "kv-upload",
            context.sessionNamespace,
        ),
        canonicalSong = null,
        providerHash = fingerprint.md5,
        providerStandardHash = fingerprint.md5,
        audioId = null,
        albumAudioId = "123",
        rawFlag = null,
        sizeBytes = fingerprint.sizeBytes,
        fileName = "Upload song.mp3",
    )

    private fun success(
        context: AuthenticatedRequestContext,
        items: List<CloudProviderItem>,
        listVersion: Long,
    ) = CloudReadResult.Success(
        CloudReadSnapshot(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            providerTotal = items.size.toLong(),
            orderedItems = items,
            providerListVersion = listVersion,
        ),
    )

    private class FakeAssetReader(
        private val fingerprint: CloudUploadFingerprint,
    ) : CloudUploadAssetReader {
        override suspend fun fingerprint(asset: CloudUploadLocalAsset): Result<CloudUploadFingerprint> =
            Result.success(fingerprint)

        override suspend fun streamParts(
            asset: CloudUploadLocalAsset,
            partSizeBytes: Int,
            onPart: suspend (partNumber: Int, bytes: ByteArray, totalBytesRead: Long) -> Unit,
        ): Result<CloudUploadFingerprint> {
            onPart(1, byteArrayOf(1, 2, 3, 4), fingerprint.sizeBytes)
            return Result.success(fingerprint)
        }
    }

    private class RecordingReadRepository(
        private val results: ArrayDeque<CloudReadResult>,
    ) : CloudReadRepository {
        var loadCount = 0
            private set

        override suspend fun load(context: AuthenticatedRequestContext): CloudReadResult {
            loadCount += 1
            return results.removeFirst()
        }
    }
}
