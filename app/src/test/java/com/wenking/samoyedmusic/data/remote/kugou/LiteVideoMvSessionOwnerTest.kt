package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoMvSessionOwnerTest {
    private val detail = fixture("detail_real_sanitized.json")
    private val privilege = fixture("privilege_real_sanitized.json")
    private val source = fixture("source_real_sanitized.json")
    private val sd = "9DC24F0A2633F6E451389549B9C5EE87"
    private val mkv = "3B1F32C55F9774501794213C09168A18"

    private class FakeTransport : LiteVideoMvTransport {
        data class Sent(val request: LiteVideoMvRequest, val callback: (LiteVideoMvReply) -> Unit) {
            fun deliver(body: String, exchangeId: String = request.exchangeId) =
                callback(LiteVideoMvReply(exchangeId, body))
        }
        val sent = mutableListOf<Sent>()
        override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
            sent += Sent(request, complete)
        }
        fun at(i: Int, phase: LiteVideoMvPhase): Sent =
            sent[i].also { assertEquals(phase, it.request.phase) }
    }

    private fun selection(
        id: Long = 117613, role: LiteVideoRenditionRole = LiteVideoRenditionRole.Mp4Sd,
        hash: String = mkv, namespace: String = "anonymous-lite",
        epoch: Long = 0,
    ) = LiteVideoMvSelection(
        mvId = LiteSearchMvId.fromNumber(id, LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF),
        searchMkvHash = LiteSearchMvHash(LiteVideoBackend.LITE, hash),
        role = role,
        endpointProfile = LiteVideoLeafPolicy.OFFLINE_ONLY,
        namespace = namespace,
        namespaceEpoch = epoch,
        credentialSubject = "anonymous",
        credentialEpoch = epoch,
    )

    private val explicitSyntheticTestPermit = LiteVideoMvRightsPolicy {
        LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY
    }

    private fun happy(t: FakeTransport, owner: LiteVideoMvSessionOwner): LiteVideoMvOwnerState.Candidate {
        owner.select(selection())
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(sd, t.at(1, LiteVideoMvPhase.PRIVILEGE).request.renditionHash)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(sd, t.at(2, LiteVideoMvPhase.SOURCE).request.renditionHash)
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source)
        return owner.snapshot() as LiteVideoMvOwnerState.Candidate
    }

    @Test fun privilegeDecisionDiagnosticsAreDistinctAndJvmSafe() {
        for (decision in listOf(LiteVideoMvRightsDecision.DENIED,
            LiteVideoMvRightsDecision.UNVERIFIED, LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY)) {
            val events = mutableListOf<LiteVideoPrivilegeDiagnostic>()
            val transport = FakeTransport()
            val owner = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy { decision },
                LiteVideoPrivilegeDiagnosticSink { events += it })
            owner.select(selection())
            transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
            transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
            val event = events.single()
            assertEquals("SUCCESS", event.parser)
            assertEquals("MATCH", event.consistency)
            assertEquals(decision == LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY,
                event.sourceAdmitted)
            assertEquals(if (event.sourceAdmitted) 3 else 2, transport.sent.size)
            assertFalse(event.toString().contains(sd))
        }
        val transport = FakeTransport()
        val events = mutableListOf<LiteVideoPrivilegeDiagnostic>()
        val owner = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit,
            LiteVideoPrivilegeDiagnosticSink { events += it })
        owner.select(selection())
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver("invalid-json")
        assertEquals("PRIVILEGE_PARSE", events.single().failure)
        assertFalse(events.single().sourceAdmitted)
    }

    @Test fun privilegeParserRejectionsPreserveSanitizedIdentityClassification() {
        val cases = listOf(
            Triple("not-json", "PRIVILEGE_PARSE", "NOT_EVALUATED"),
            Triple(privilege.replace(sd, "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
                "PRIVILEGE_HASH_MISMATCH", "MISMATCH"),
            Triple(privilege.replace("117613", "117614"),
                "PRIVILEGE_MVID_MISMATCH", "MISMATCH"),
        )
        for ((body, expectedFailure, expectedConsistency) in cases) {
            val transport = FakeTransport()
            val events = mutableListOf<LiteVideoPrivilegeDiagnostic>()
            val owner = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit,
                LiteVideoPrivilegeDiagnosticSink { events += it })
            owner.select(selection())
            transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
            transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(body)
            val event = events.single()
            assertEquals("FAILURE", event.parser)
            assertEquals(expectedFailure, event.failure)
            assertEquals(expectedConsistency, event.consistency)
            assertFalse(event.sourceAdmitted)
            assertEquals(2, transport.sent.size)
            assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
            assertFalse(event.toString().contains(sd))
            assertFalse(event.toString().contains("117613"))
            assertFalse(event.toString().contains("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        }
    }

    @Test fun privilegeDiagnosticSinkFailureNeverChangesSourceAdmission() {
        val transport = FakeTransport()
        val owner = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit,
            LiteVideoPrivilegeDiagnosticSink { throw IllegalStateException("sink unavailable") })
        owner.select(selection())
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(LiteVideoMvPhase.SOURCE, transport.at(2, LiteVideoMvPhase.SOURCE).request.phase)
    }

    @Test fun correctlyOrderedFixtureFlowPublishesOnlyCandidateNotPlayback() {
        val transport = FakeTransport()
        val owner = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit)
        val candidate = happy(transport, owner)
        assertEquals(sd, candidate.evidence.renditionHash.value)
        assertEquals("117613", candidate.evidence.renditionHash.qualifiedMvId)
        assertEquals(LiteVideoMvPhase.SOURCE, candidate.request.phase)
        assertEquals(LiteVideoSourceCandidateKind.ProviderSourceCandidate, candidate.evidence.kind)
        assertNotNull(candidate.evidence.primary)
        assertEquals(LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY, candidate.rightsDecision)
    }

    @Test fun originalDefaultRightsAllowsRetainedRowWhileExplicitDenialAndUnverifiedBlockSource() {
        val allowedTransport = FakeTransport()
        val allowedOwner = LiteVideoMvSessionOwner(allowedTransport)
        val allowed = happy(allowedTransport, allowedOwner)
        assertEquals(
            LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
            allowed.rightsDecision,
        )
        assertEquals(1, allowed.privilegeEvidence.resourceStatus)
        assertEquals(0, allowed.privilegeEvidence.privilege)

        for (decision in listOf(LiteVideoMvRightsDecision.UNVERIFIED, LiteVideoMvRightsDecision.DENIED)) {
            val transport = FakeTransport()
            val owner = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy { decision })
            owner.select(selection())
            transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
            transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
            assertEquals(2, transport.sent.size)
            assertEquals(decision, (owner.snapshot() as LiteVideoMvOwnerState.Denied).decision)
        }
    }

    @Test fun sameMvIdRetryDoesNotAcceptOldDetailAndUsesUniqueAttempt() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        val old = owner.select(selection())
        val current = requireNotNull(owner.retry())
        assertNotEquals(old.exchangeId, current.exchangeId)
        assertNotEquals(old.generation, current.generation)
        assertNotEquals(old.attempt, current.attempt)
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(2, t.sent.size)
        t.at(1, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(LiteVideoMvPhase.PRIVILEGE, t.at(2, LiteVideoMvPhase.PRIVILEGE).request.phase)
    }

    @Test fun stalePrivilegeCannotStartSourceAfterRetry() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection())
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        owner.retry()
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(3, t.sent.size)
        t.at(2, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(3, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(5, t.sent.size)
    }

    @Test fun staleSourceNeverReplacesNewSelectionCandidate() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection())
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        owner.select(selection())
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source)
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Pending)
        t.at(3, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(4, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        t.at(5, LiteVideoMvPhase.SOURCE).deliver(source)
        val accepted = owner.snapshot()
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source)
        assertEquals(accepted, owner.snapshot())
    }

    @Test fun aToBToARejectsFirstAAndNamespaceEpochSwitchFencesOld() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        val a = owner.select(selection())
        owner.select(selection(id = 117614))
        val anotherA = owner.select(selection())
        assertNotEquals(a.generation, anotherA.generation)
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(1, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(3, t.sent.size)
        owner.select(selection(namespace = "new-session", epoch = 1))
        t.at(2, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(4, t.sent.size)
    }

    @Test fun cancellationBackendSwitchAndDisposeIgnoreAllOldCallbacks() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection())
        owner.invalidate() // backend/namespace authority switch cancels incompatible Lite operation
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(LiteVideoMvOwnerState.Idle, owner.snapshot())
        owner.select(selection())
        t.at(1, LiteVideoMvPhase.DETAIL).deliver(detail)
        owner.dispose()
        t.at(2, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(LiteVideoMvOwnerState.Idle, owner.snapshot())
        assertThrows(IllegalStateException::class.java) { owner.select(selection()) }
    }

    @Test fun recreationNeverRehydratesCandidateOrAcceptsOldOwnerCallbacks() {
        val transport = FakeTransport()
        val old = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit)
        old.select(selection())
        old.dispose()
        val fresh = LiteVideoMvSessionOwner(transport, explicitSyntheticTestPermit)
        assertEquals(LiteVideoMvOwnerState.Idle, fresh.snapshot())
        val freshRequest = fresh.select(selection())
        assertNotEquals(transport.at(0, LiteVideoMvPhase.DETAIL).request.ownerIncarnation,
            freshRequest.ownerIncarnation)
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertTrue(fresh.snapshot() is LiteVideoMvOwnerState.Pending)
    }

    @Test fun mismatchExchangeDuplicateCallbackAndWrongMvIdDoNotAdvance() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection())
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail, exchangeId = "foreign-exchange")
        assertEquals(1, t.sent.size)
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(2, t.sent.size)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(3, t.sent.size)
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source)
        val candidate = owner.snapshot()
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source)
        assertEquals(candidate, owner.snapshot())
        owner.select(selection())
        t.at(3, LiteVideoMvPhase.DETAIL).deliver(detail.replace("\"117613\"", "\"117614\""))
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
    }

    @Test fun wrongSearchHashMissingRoleAndWrongPrivilegeHashFailClosed() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection(hash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
        owner.select(selection(role = LiteVideoRenditionRole.Mp4Fhd))
        t.at(1, LiteVideoMvPhase.DETAIL).deliver(
            detail.replace("\"fhd_hash\": \"44D0039D26D24F34C9898185C62EE575\"", "\"fhd_hash\": \"\"")
        )
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
        owner.select(selection(role = LiteVideoRenditionRole.Mp4Fhd))
        t.at(2, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals("44D0039D26D24F34C9898185C62EE575",
            t.at(3, LiteVideoMvPhase.PRIVILEGE).request.renditionHash)
        t.at(3, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
        assertEquals(4, t.sent.size)
    }

    @Test fun mkvSdAndMp4SdRemainSeparateRoles() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection(role = LiteVideoRenditionRole.MkvSd))
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertEquals(mkv, t.at(1, LiteVideoMvPhase.PRIVILEGE).request.renditionHash)
        assertNotEquals(sd, mkv)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
    }

    @Test fun sourceErrorMissingSourceAndWrongSourceHashNeverPublish() {
        val t = FakeTransport()
        val owner = LiteVideoMvSessionOwner(t, explicitSyntheticTestPermit)
        owner.select(selection())
        t.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        t.at(2, LiteVideoMvPhase.SOURCE).deliver(source.replace("\"status\": 1", "\"status\": 0"))
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
        owner.retry()
        t.at(3, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(4, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        t.at(5, LiteVideoMvPhase.SOURCE).deliver("{}")
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
        owner.retry()
        t.at(6, LiteVideoMvPhase.DETAIL).deliver(detail)
        t.at(7, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        t.at(8, LiteVideoMvPhase.SOURCE).deliver(
            source.replace("9dc24f0a2633f6e451389549b9c5ee87", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        )
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Failed)
    }

    @Test fun backendIsHardScopedToLiteIdentity() {
        assertThrows(IllegalArgumentException::class.java) {
            selection().copy(searchMkvHash = LiteSearchMvHash(LiteVideoBackend.STANDARD, mkv))
        }
        assertFalse(LiteVideoBackend.STANDARD == selection().mvId.backend)
        assertThrows(IllegalArgumentException::class.java) {
            selection().copy(endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND)
        }
    }

    @Test fun synchronousPolicyReentranceCannotAdvanceStalePrivilege() {
        val transport = FakeTransport()
        lateinit var owner: LiteVideoMvSessionOwner
        owner = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy {
            owner.select(selection(namespace = "new-session", epoch = 1))
            LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY
        })
        owner.select(selection())
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(3, transport.sent.size)
        assertEquals(LiteVideoMvPhase.DETAIL, transport.at(2, LiteVideoMvPhase.DETAIL).request.phase)
        assertTrue(owner.snapshot() is LiteVideoMvOwnerState.Pending)
    }

    @Test fun synchronousTransportAndThrowingPolicyAreDeterministicallyFenced() {
        val immediate = LiteVideoMvTransport { request, complete ->
            val json = when (request.phase) {
                LiteVideoMvPhase.DETAIL -> detail
                LiteVideoMvPhase.PRIVILEGE -> privilege
                LiteVideoMvPhase.SOURCE -> source
            }
            complete(LiteVideoMvReply(request.exchangeId, json))
        }
        val permitted = LiteVideoMvSessionOwner(immediate, explicitSyntheticTestPermit)
        permitted.select(selection())
        assertTrue(permitted.snapshot() is LiteVideoMvOwnerState.Candidate)
        val unverified = LiteVideoMvSessionOwner(immediate, LiteVideoMvRightsPolicy {
            throw IllegalStateException("no admitted rights")
        })
        unverified.select(selection())
        assertEquals(LiteVideoMvRightsDecision.UNVERIFIED,
            (unverified.snapshot() as LiteVideoMvOwnerState.Denied).decision)
    }

    /** Converts the independent external checked-IOException counterexample into a terminal-state regression. */
    @Test fun checkedIOExceptionFromTransportFailsLiveRequestWithoutEscaping() {
        val owner = LiteVideoMvSessionOwner(LiteVideoMvTransport { _, _ ->
            throw IOException("independent checked transport failure")
        })
        owner.select(selection())
        val failed = owner.snapshot() as LiteVideoMvOwnerState.Failed
        assertEquals(selection(), failed.selection)
        assertEquals(RemoteDataError.Network, failed.reason)
    }

    /** Checked policy failure is unverified/denied and must never dispatch Source. */
    @Test fun checkedIOExceptionFromRightsPolicyDeniesWithoutSource() {
        val transport = FakeTransport()
        val owner = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy {
            throw IOException("independent checked policy failure")
        })
        owner.select(selection())
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        assertEquals(LiteVideoMvRightsDecision.UNVERIFIED,
            (owner.snapshot() as LiteVideoMvOwnerState.Denied).decision)
        assertEquals(2, transport.sent.size)
    }

    @Test fun checkedTransportExceptionAfterReentrantLifecycleChangeCannotPublishStaleFailure() {
        for (change in listOf("invalidate", "replace", "dispose")) {
            val dispatched = mutableListOf<LiteVideoMvRequest>()
            lateinit var owner: LiteVideoMvSessionOwner
            owner = LiteVideoMvSessionOwner(LiteVideoMvTransport { request, _ ->
                dispatched += request
                if (dispatched.size == 1) {
                    when (change) {
                        "invalidate" -> owner.invalidate()
                        "replace" -> owner.select(selection(namespace = "replaced", epoch = 1))
                        "dispose" -> owner.dispose()
                    }
                    throw IOException("late transport failure")
                }
            })
            owner.select(selection())
            when (change) {
                "replace" -> {
                    assertEquals(2, dispatched.size)
                    assertEquals(dispatched[1],
                        (owner.snapshot() as LiteVideoMvOwnerState.Pending).request)
                }
                else -> assertEquals(LiteVideoMvOwnerState.Idle, owner.snapshot())
            }
        }
    }

    @Test fun checkedPolicyExceptionAfterReentrantLifecycleChangeCannotPublishStaleDenialOrSource() {
        for (change in listOf("invalidate", "replace", "dispose")) {
            val transport = FakeTransport()
            lateinit var owner: LiteVideoMvSessionOwner
            owner = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy {
                when (change) {
                    "invalidate" -> owner.invalidate()
                    "replace" -> owner.select(selection(namespace = "replaced", epoch = 1))
                    "dispose" -> owner.dispose()
                }
                throw IOException("late policy failure")
            })
            owner.select(selection())
            transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
            transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
            when (change) {
                "replace" -> {
                    assertEquals(3, transport.sent.size)
                    assertEquals(transport.at(2, LiteVideoMvPhase.DETAIL).request,
                        (owner.snapshot() as LiteVideoMvOwnerState.Pending).request)
                }
                else -> {
                    assertEquals(2, transport.sent.size)
                    assertEquals(LiteVideoMvOwnerState.Idle, owner.snapshot())
                }
            }
        }
    }

    @Test fun fatalErrorsFromCollaboratorsAreNeverSwallowed() {
        val transportError = LiteVideoMvSessionOwner(LiteVideoMvTransport { _, _ ->
            throw AssertionError("fatal transport")
        })
        assertThrows(AssertionError::class.java) { transportError.select(selection()) }

        val transport = FakeTransport()
        val policyError = LiteVideoMvSessionOwner(transport, LiteVideoMvRightsPolicy {
            throw AssertionError("fatal rights policy")
        })
        policyError.select(selection())
        transport.at(0, LiteVideoMvPhase.DETAIL).deliver(detail)
        assertThrows(AssertionError::class.java) {
            transport.at(1, LiteVideoMvPhase.PRIVILEGE).deliver(privilege)
        }
        assertEquals(2, transport.sent.size)
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("kugou/lite-mv/$name"))
            .readText()
}
