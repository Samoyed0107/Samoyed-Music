package com.wenking.samoyedmusic.feature.account.mvcollect

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import kotlinx.coroutines.CancellationException

interface MvCollectReadStateRepository {
    suspend fun readState(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectState
}

class KugouMvCollectReadRepository(
    val profile: MvCollectBackendProfile,
    private val gate: MvCollectProviderGate,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val pageSize: Int = 100,
) : MvCollectReadStateRepository {
    private val backend: KugouBackend = profile.backend()

    override suspend fun readState(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectState = readTargetState(context, target).also {
        traceMvCollect(profile.backendToken, "target_read", it.name)
    }

    private suspend fun readTargetState(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectState {
        if (profile !in gate.readAccepted ||
            pageSize !in 1..100 ||
            !hasAuthority(context, backend) ||
            !isContextCurrent(context)
        ) return MvCollectState.Unknown

        var pageNumber = 1
        var expectedVersion: Long? = null
        var expectedTotal: Int? = null
        var rawCount = 0
        var unresolvedCount = 0
        var duplicate = false
        val seen = linkedMapOf<Long, MvCollectRow>()

        while (true) {
            if (!isContextCurrent(context)) return MvCollectState.Unknown
            val response = executeOrNull(
                context,
                AuthenticatedRequest(
                    backend = backend,
                    purpose = MV_COLLECT_READ_PURPOSE,
                    endpoint = MV_COLLECT_LIST_ENDPOINT,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("page", pageNumber)
                        addProperty("pagesize", pageSize)
                    }.toString(),
                ),
            ) ?: return MvCollectState.Unknown
            if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return MvCollectState.Unknown
            val parsed = MvCollectPageParser.parse(response.body)
            if (parsed !is MvCollectPageResult.Accepted) return MvCollectState.Unknown
            val page = parsed.page
            if (page.rawRowCount > pageSize) return MvCollectState.Unknown

            if (expectedVersion == null) {
                expectedVersion = page.version
                expectedTotal = page.total
            } else if (expectedVersion != page.version || expectedTotal != page.total) {
                return MvCollectState.Unknown
            }

            val total = requireNotNull(expectedTotal)
            val projectedRawCount = rawCount + page.rawRowCount
            val projectedUnresolved = unresolvedCount + page.unresolvedRowCount
            if (projectedRawCount > total || projectedUnresolved != 0) return MvCollectState.Unknown

            var duplicateConflict = false
            for (row in page.rows) {
                val previous = seen.putIfAbsent(row.providerMvId, row)
                if (previous != null) {
                    duplicate = true
                    if (previous != row) duplicateConflict = true
                }
            }
            if (duplicate || duplicateConflict) return MvCollectState.Unknown

            val matching = page.rows.filter { it.providerMvId == target.providerMvId }
            if (matching.any { it.subtype == MvCollectRowSubtype.Short }) return MvCollectState.Unknown
            if (matching.any { it.subtype == MvCollectRowSubtype.Mv }) {
                if (!isContextCurrent(context)) return MvCollectState.Unknown
                return MvCollectState.Collected
            }

            rawCount = projectedRawCount
            unresolvedCount = projectedUnresolved
            if (rawCount == total) {
                if (!isContextCurrent(context)) return MvCollectState.Unknown
                return if (unresolvedCount == 0 && !duplicate) {
                    MvCollectState.NotCollected
                } else {
                    MvCollectState.Unknown
                }
            }
            if (page.rawRowCount == 0) return MvCollectState.Unknown
            pageNumber += 1
        }
    }

    suspend fun readCompleteSnapshot(
        context: AuthenticatedRequestContext,
    ): MvCollectSnapshotResult {
        if (profile !in gate.readAccepted ||
            pageSize !in 1..100 ||
            !hasAuthority(context, backend) ||
            !isContextCurrent(context)
        ) return MvCollectSnapshotResult.Incomplete

        var pageNumber = 1
        var expectedVersion: Long? = null
        var expectedTotal: Int? = null
        var rawCount = 0
        var unresolved = 0
        var duplicate = false
        val seen = mutableSetOf<Long>()
        val rows = mutableListOf<MvCollectRow>()
        while (true) {
            if (!isContextCurrent(context)) return MvCollectSnapshotResult.Incomplete
            val response = executeOrNull(
                context,
                AuthenticatedRequest(
                    backend = backend,
                    purpose = MV_COLLECT_READ_PURPOSE,
                    endpoint = MV_COLLECT_LIST_ENDPOINT,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("page", pageNumber)
                        addProperty("pagesize", pageSize)
                    }.toString(),
                ),
            ) ?: return MvCollectSnapshotResult.Incomplete
            if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return MvCollectSnapshotResult.Incomplete
            val accepted = MvCollectPageParser.parse(response.body) as? MvCollectPageResult.Accepted
                ?: return MvCollectSnapshotResult.Incomplete
            val page = accepted.page
            if (page.rawRowCount > pageSize) return MvCollectSnapshotResult.Incomplete
            if (expectedVersion == null) {
                expectedVersion = page.version
                expectedTotal = page.total
            } else if (expectedVersion != page.version || expectedTotal != page.total) {
                return MvCollectSnapshotResult.Incomplete
            }
            rows += page.rows
            page.rows.forEach { if (!seen.add(it.providerMvId)) duplicate = true }
            rawCount += page.rawRowCount
            unresolved += page.unresolvedRowCount
            val total = requireNotNull(expectedTotal)
            if (rawCount > total) return MvCollectSnapshotResult.Incomplete
            if (rawCount == total) {
                if (!isContextCurrent(context) || unresolved != 0 || duplicate) return MvCollectSnapshotResult.Incomplete
                return MvCollectSnapshotResult.Complete(
                    MvCollectSnapshot(
                        version = requireNotNull(expectedVersion),
                        total = total,
                        rawRowCount = rawCount,
                        unresolvedRowCount = 0,
                        rows = rows.toList(),
                    ),
                )
            }
            if (page.rawRowCount == 0) return MvCollectSnapshotResult.Incomplete
            pageNumber += 1
        }
    }

    private suspend fun executeOrNull(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): AuthenticatedResponse? = try {
        context.executor.execute(request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

internal fun MvCollectBackendProfile.backend(): KugouBackend = when (this) {
    MvCollectBackendProfile.Standard1005_20489 -> KugouBackend.STANDARD
    MvCollectBackendProfile.Lite3116_11440 -> KugouBackend.LITE
}

internal fun hasAuthority(
    context: AuthenticatedRequestContext,
    backend: KugouBackend,
): Boolean {
    val namespace = when (backend) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
    }
    return context.provider == AccountProvider.KUGOU &&
        context.accountIdentity.provider == AccountProvider.KUGOU &&
        context.sessionNamespace == namespace &&
        context.sessionGeneration.namespace == namespace
}

private fun AuthenticatedResponse.isSuccessfulTransport(): Boolean =
    transportFailure == null && statusCode in 200..299
