package com.wenking.samoyedmusic.feature.cloud.provider

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudWriteRepository
import com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudWriteDeleteRepositoryStateTest {
    @Test
    fun deleteSuccess_requiresFreshPreReadProviderAckAndFreshPostReadAbsence() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "000123")
        val reads = ArrayDeque<CloudReadResult>(
            listOf(
                success(context, listOf(item(target, albumAudioId = "77"))),
                success(context, emptyList()),
            ),
        )
        val readRepository = recordingReadRepository(reads)
        val requests = mutableListOf<AuthenticatedRequest>()
        val repo = KugouCloudWriteRepository(readRepository)
        val phases = mutableListOf<CloudDeletePhase>()

        val result = repo.delete(context.withExecutor { request ->
            requests += request
            AuthenticatedResponse(200, """{"provider_commit_accepted":true}""")
        }, target, phases::add)

        assertEquals(CloudDeleteOutcome.Succeeded(target), result)
        assertEquals(listOf(CloudDeletePhase.Preparing, CloudDeletePhase.Committing, CloudDeletePhase.Reconciling), phases)
        assertEquals(2, readRepository.loadCount)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("cloud-write-delete", request.purpose.value)
        assertEquals("https://mcloudservice.kugou.com/v1/del_files", request.endpoint)
        assertEquals("POST", request.method)
        val row = JsonParser.parseString(requireNotNull(request.body)).asJsonObject["data"].asJsonArray.single().asJsonObject
        assertTrue(row["kv_id"].asJsonPrimitive.isNumber)
        assertEquals(123L, row["kv_id"].asLong)
        assertEquals(77L, row["album_audio_id"].asLong)
    }

    @Test
    fun standardDelete_preservesTrulyOpaqueKvIdAsString() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "000123opaque")
        val requests = mutableListOf<AuthenticatedRequest>()
        val repo = KugouCloudWriteRepository(
            recordingReadRepository(
                ArrayDeque(
                    listOf(
                        success(context, listOf(item(target, albumAudioId = "0"))),
                        success(context, emptyList()),
                    ),
                ),
            ),
        )

        val result = repo.delete(
            context.withExecutor { request ->
                requests += request
                AuthenticatedResponse(200, """{"provider_commit_accepted":true}""")
            },
            target,
        )

        assertEquals(CloudDeleteOutcome.Succeeded(target), result)
        val row = JsonParser.parseString(requireNotNull(requests.single().body))
            .asJsonObject["data"].asJsonArray.single().asJsonObject
        assertTrue(row["kv_id"].asJsonPrimitive.isString)
        assertEquals("000123opaque", row["kv_id"].asString)
    }

    @Test
    fun deleteDiagnosticsReportClosedVocabularyProviderAckWithoutMembershipIds() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "secret-membership-id")
        val readRepository = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target, albumAudioId = "77"))),
                    success(context, emptyList()),
                ),
            ),
        )
        val lines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(lines::add)
        try {
            val result = KugouCloudWriteRepository(readRepository).delete(
                context.withExecutor { AuthenticatedResponse(200, """{"provider_commit_accepted":true}""") },
                target,
            )
            assertEquals(CloudDeleteOutcome.Succeeded(target), result)
            assertTrue(lines.any { it.contains("event=CLOUD_WRITE_REQUEST") && it.contains("stage=CLOUD_WRITE_DELETE") })
            assertTrue(lines.any { it.contains("event=CLOUD_DELETE_PREFLIGHT") && it.contains("state=READY_TO_MUTATE") && it.contains("backend=STANDARD") })
            assertTrue(lines.any { it.contains("event=CLOUD_WRITE_RESULT") && it.contains("stage=CLOUD_WRITE_DELETE") && it.contains("http_status=200") && it.contains("transformed_body=true") })
            assertFalse(lines.joinToString("\n").contains("secret-membership-id"))
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }
    }

    @Test
    fun deleteAlreadyAbsent_isNoOpAndNeverCallsProviderDelete() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "missing")
        val readRepository = recordingReadRepository(ArrayDeque(listOf(success(context, emptyList()))))
        var writes = 0

        val result = KugouCloudWriteRepository(readRepository).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(200, """{"provider_commit_accepted":true}""")
            },
            target,
        )

        assertEquals(CloudDeleteOutcome.NoOpAlreadySatisfied(target), result)
        assertEquals(0, writes)
        assertEquals(1, readRepository.loadCount)
    }

    @Test
    fun providerAckWithMembershipStillPresent_isAmbiguousAndDoesNotMutateReadSnapshot() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "keep-me")
        val sharedItems = mutableListOf(item(target, albumAudioId = null))
        val reads = ArrayDeque<CloudReadResult>(
            listOf(
                success(context, sharedItems),
                success(context, sharedItems),
            ),
        )

        val result = KugouCloudWriteRepository(recordingReadRepository(reads)).delete(
            context.withExecutor { AuthenticatedResponse(200, """{"provider_commit_accepted":true}""") },
            target,
        )

        assertEquals(CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent), result)
        assertEquals(listOf("keep-me"), sharedItems.map { it.membershipId.providerKvId })
    }

    @Test
    fun transportAmbiguity_reconcilesAbsentToSuccess_presentToAmbiguous_andReadFailureToAmbiguous() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "opaque")

        suspend fun run(post: CloudReadResult): CloudDeleteOutcome {
            val reads = recordingReadRepository(ArrayDeque(listOf(success(context, listOf(item(target))), post)))
            return KugouCloudWriteRepository(reads).delete(
                context.withExecutor { throw IOException("connection outcome unknown") },
                target,
            )
        }

        assertEquals(CloudDeleteOutcome.Succeeded(target), run(success(context, emptyList())))
        assertEquals(
            CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent),
            run(success(context, listOf(item(target)))),
        )
        assertEquals(
            CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.ReadbackFailed(CloudReadFailure.Network)),
            run(CloudReadResult.Failure(CloudReadFailure.Network)),
        )
    }

    @Test
    fun preReadFailureAndAccountMismatch_failBeforeProviderMutation() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        var writes = 0
        val failing = KugouCloudWriteRepository(
            recordingReadRepository(ArrayDeque(listOf(CloudReadResult.Failure(CloudReadFailure.Timeout)))),
        ).delete(context.withExecutor { writes++; AuthenticatedResponse(200, "") }, target)
        assertEquals(CloudDeleteOutcome.Failed(target, CloudWriteFailure.ReadFailure(CloudReadFailure.Timeout)), failing)
        assertEquals(0, writes)

        val other = CloudMembershipId(AccountIdentity(AccountProvider.KUGOU, "other-account"), "target")
        val mismatchReads = recordingReadRepository(ArrayDeque(listOf(success(context, listOf(item(target))))))
        val mismatch = KugouCloudWriteRepository(mismatchReads).delete(
            context.withExecutor { writes++; AuthenticatedResponse(200, "") },
            other,
        )
        assertEquals(CloudDeleteOutcome.Failed(other, CloudWriteFailure.AuthorityMismatch), mismatch)
        assertEquals(0, writes)
        assertEquals(0, mismatchReads.loadCount)
    }

    @Test
    fun deletePreflightDiagnosticsClassifyPreMutationExitsWithoutIdentifiers() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "secret-target")
        val lines = mutableListOf<String>()
        RuntimeClosureDiagnostics.setObserverForTesting(lines::add)
        try {
            val timeout = KugouCloudWriteRepository(
                recordingReadRepository(ArrayDeque(listOf(CloudReadResult.Failure(CloudReadFailure.Timeout)))),
            ).delete(context.withExecutor { error("must not mutate") }, target)
            assertEquals(
                CloudDeleteOutcome.Failed(target, CloudWriteFailure.ReadFailure(CloudReadFailure.Timeout)),
                timeout,
            )

            val absent = KugouCloudWriteRepository(
                recordingReadRepository(ArrayDeque(listOf(success(context, emptyList())))),
            ).delete(context.withExecutor { error("must not mutate") }, target)
            assertEquals(CloudDeleteOutcome.NoOpAlreadySatisfied(target), absent)

            val other = CloudMembershipId(AccountIdentity(AccountProvider.KUGOU, "other-account"), "secret-target")
            val mismatch = KugouCloudWriteRepository(
                recordingReadRepository(ArrayDeque(listOf(success(context, listOf(item(target)))))),
            ).delete(context.withExecutor { error("must not mutate") }, other)
            assertEquals(CloudDeleteOutcome.Failed(other, CloudWriteFailure.AuthorityMismatch), mismatch)
        } finally {
            RuntimeClosureDiagnostics.setObserverForTesting(null)
        }

        val joined = lines.joinToString("\n")
        assertTrue(lines.any { it.contains("event=CLOUD_DELETE_PREFLIGHT") && it.contains("state=PRE_READ_FAILURE") })
        assertTrue(lines.any { it.contains("event=CLOUD_DELETE_PREFLIGHT") && it.contains("state=TARGET_ABSENT") })
        assertTrue(lines.any { it.contains("event=CLOUD_DELETE_PREFLIGHT") && it.contains("state=AUTHORITY_MISMATCH") })
        assertFalse(joined.contains("secret-target"))
        assertFalse(joined.contains("other-account"))
    }

    @Test
    fun generic503_reconcilesAbsentToSuccessWithoutBlindRetry() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    success(context, emptyList()),
                ),
            ),
        )
        var writes = 0

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(503, "")
            },
            target,
        )

        assertEquals(CloudDeleteOutcome.Succeeded(target), outcome)
        assertEquals(1, writes)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun generic503_reconcilesPresentToAmbiguousWithoutBlindRetry() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    success(context, listOf(item(target))),
                ),
            ),
        )
        var writes = 0

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(503, "")
            },
            target,
        )

        assertEquals(
            CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent),
            outcome,
        )
        assertEquals(1, writes)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun generic503_reconcilesReadFailureToAmbiguousWithoutBlindRetry() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    CloudReadResult.Failure(CloudReadFailure.Network),
                ),
            ),
        )
        var writes = 0

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(503, "")
            },
            target,
        )

        assertEquals(
            CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.ReadbackFailed(CloudReadFailure.Network)),
            outcome,
        )
        assertEquals(1, writes)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun stale409_reconcilesAbsentToSuccess() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    success(context, emptyList()),
                ),
            ),
        )
        var writes = 0

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, "")
            },
            target,
        )

        assertEquals(CloudDeleteOutcome.Succeeded(target), outcome)
        assertEquals(1, writes)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun stale409_reconcilesPresentToAmbiguous() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    success(context, listOf(item(target))),
                ),
            ),
        )
        var writes = 0

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor {
                writes++
                AuthenticatedResponse(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, "")
            },
            target,
        )

        assertEquals(
            CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent),
            outcome,
        )
        assertEquals(1, writes)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun unrecognizedTwoHundredResponse_isReconciledBecauseMutationMayHaveReachedProvider() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val reads = recordingReadRepository(
            ArrayDeque(
                listOf(
                    success(context, listOf(item(target))),
                    success(context, emptyList()),
                ),
            ),
        )

        val outcome = KugouCloudWriteRepository(reads).delete(
            context.withExecutor { AuthenticatedResponse(200, "") },
            target,
        )

        assertEquals(CloudDeleteOutcome.Succeeded(target), outcome)
        assertEquals(2, reads.loadCount)
    }

    @Test
    fun standardKvId_representationPreservesProviderSemantics_andAlbumAudioIdFallsBackToZero() = runBlocking {
        val context = context()
        val cases = listOf(
            "000123" to 123L,
            "922337203685477580812345" to null,
        )
        for ((id, numericExpected) in cases) {
            val target = CloudMembershipId(context.accountIdentity, id)
            val requests = mutableListOf<AuthenticatedRequest>()
            val reads = recordingReadRepository(
                ArrayDeque(listOf(success(context, listOf(item(target, albumAudioId = "not-numeric"))), success(context, emptyList()))),
            )
            val outcome = KugouCloudWriteRepository(reads).delete(
                context.withExecutor { request ->
                    requests += request
                    AuthenticatedResponse(200, """{"provider_commit_accepted":true}""")
                },
                target,
            )
            assertEquals(CloudDeleteOutcome.Succeeded(target), outcome)
            val row = JsonParser.parseString(requireNotNull(requests.single().body)).asJsonObject["data"].asJsonArray.single().asJsonObject
            if (numericExpected != null) {
                assertTrue(row["kv_id"].asJsonPrimitive.isNumber)
                assertEquals(numericExpected, row["kv_id"].asLong)
            } else {
                assertTrue(row["kv_id"].asJsonPrimitive.isString)
                assertEquals(id, row["kv_id"].asString)
            }
            assertEquals(0L, row["album_audio_id"].asLong)
        }
    }

    @Test
    fun secondCommandIsBusy_andAccountOrSessionSwitchPreventsOldCompletionPublishing() = runBlocking {
        var current = context(user = "user-a", generation = 1)
        val firstTarget = CloudMembershipId(current.accountIdentity, "first")
        val secondTarget = CloudMembershipId(current.accountIdentity, "second")
        val completion = CompletableDeferred<CloudDeleteOutcome>()
        val repository = object : CloudWriteRepository {
            override suspend fun delete(
                context: AuthenticatedRequestContext,
                target: CloudMembershipId,
                onPhase: (CloudDeletePhase) -> Unit,
            ): CloudDeleteOutcome {
                onPhase(CloudDeletePhase.Committing)
                return completion.await()
            }
        }
        val owner = CloudWriteStateOwner(repository, { current }, this)

        assertEquals(CloudWriteSubmitResult.Accepted, owner.delete(firstTarget))
        yield()
        assertTrue(owner.state is CloudWriteState.Committing)
        assertEquals(CloudWriteSubmitResult.Busy, owner.delete(secondTarget))

        current = context(user = "user-b", generation = 1)
        owner.refreshAuthBinding()
        assertEquals(CloudWriteState.Idle, owner.state)
        completion.complete(CloudDeleteOutcome.Succeeded(firstTarget))
        yield()
        assertEquals(CloudWriteState.Idle, owner.state)

        val oldB = current
        val sessionTarget = CloudMembershipId(oldB.accountIdentity, "session-target")
        val sessionCompletion = CompletableDeferred<CloudDeleteOutcome>()
        val sessionOwner = CloudWriteStateOwner(
            object : CloudWriteRepository {
                override suspend fun delete(
                    context: AuthenticatedRequestContext,
                    target: CloudMembershipId,
                    onPhase: (CloudDeletePhase) -> Unit,
                ): CloudDeleteOutcome {
                    onPhase(CloudDeletePhase.Reconciling)
                    return sessionCompletion.await()
                }
            },
            { current },
            this,
        )
        assertEquals(CloudWriteSubmitResult.Accepted, sessionOwner.delete(sessionTarget))
        yield()
        assertTrue(sessionOwner.state is CloudWriteState.Reconciling)
        current = context(user = "user-b", generation = 2)
        sessionOwner.refreshAuthBinding()
        sessionCompletion.complete(CloudDeleteOutcome.Succeeded(sessionTarget))
        yield()
        assertEquals(CloudWriteState.Idle, sessionOwner.state)
    }

    @Test
    fun stateOwnerPublishesExactTerminalOutcomeWithoutInventingSuccess() = runBlocking {
        val context = context()
        val target = CloudMembershipId(context.accountIdentity, "target")
        val repository = object : CloudWriteRepository {
            override suspend fun delete(
                context: AuthenticatedRequestContext,
                target: CloudMembershipId,
                onPhase: (CloudDeletePhase) -> Unit,
            ): CloudDeleteOutcome {
                onPhase(CloudDeletePhase.Committing)
                onPhase(CloudDeletePhase.Reconciling)
                return CloudDeleteOutcome.Ambiguous(target, CloudDeleteAmbiguity.MembershipStillPresent)
            }
        }
        val owner = CloudWriteStateOwner(repository, { context }, this)
        assertEquals(CloudWriteSubmitResult.Accepted, owner.delete(target))
        yield()
        assertTrue(owner.state is CloudWriteState.Ambiguous)
        assertFalse(owner.state is CloudWriteState.Succeeded)
    }

    private class RecordingReadRepository(private val results: ArrayDeque<CloudReadResult>) : CloudReadRepository {
        var loadCount: Int = 0
            private set

        override suspend fun load(context: AuthenticatedRequestContext): CloudReadResult {
            loadCount++
            return results.removeFirst()
        }
    }

    private fun recordingReadRepository(results: ArrayDeque<CloudReadResult>) = RecordingReadRepository(results)

    private fun context(user: String = "user-a", generation: Long = 7): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { error("unexpected provider call") },
    )

    private fun AuthenticatedRequestContext.withExecutor(
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ): AuthenticatedRequestContext = copy(
        executor = AuthenticatedRequestExecutor { request -> execute(request) },
    )

    private fun success(context: AuthenticatedRequestContext, items: List<CloudProviderItem>) = CloudReadResult.Success(
        CloudReadSnapshot(context.accountIdentity, context.sessionGeneration, items.size.toLong(), items),
    )

    private fun item(target: CloudMembershipId, albumAudioId: String? = null) = CloudProviderItem(
        membershipId = target,
        canonicalSong = null,
        providerHash = null,
        providerStandardHash = null,
        audioId = null,
        albumAudioId = albumAudioId,
        rawFlag = null,
        sizeBytes = null,
        fileName = null,
    )
}
