package com.wenking.samoyedmusic.feature.account.artist

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import kotlinx.coroutines.CancellationException

interface ArtistFollowReadRepository {
    suspend fun readExact(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowRelationState

    suspend fun readAll(
        context: AuthenticatedRequestContext,
        pageSize: Int = 30,
    ): ArtistFollowSnapshotResult
}

class KugouArtistFollowReadRepository(
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
) : ArtistFollowReadRepository {
    override suspend fun readExact(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowRelationState {
        if (!hasStandardAuthority(context) || !isContextCurrent(context)) return ArtistFollowRelationState.Unknown
        val response = executeOrNull(
            context,
            AuthenticatedRequest(
                backend = KugouBackend.STANDARD,
                purpose = ARTIST_FOLLOW_EXACT_READ_PURPOSE,
                endpoint = ARTIST_FOLLOW_INFO_ENDPOINT,
                method = "POST",
                body = JsonObject().apply { addProperty("singerid", target.providerSingerId) }.toString(),
            ),
        ) ?: return ArtistFollowRelationState.Unknown
        if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return ArtistFollowRelationState.Unknown
        return ArtistFollowResponseParser.exact(response.body)
    }

    override suspend fun readAll(
        context: AuthenticatedRequestContext,
        pageSize: Int,
    ): ArtistFollowSnapshotResult {
        if (pageSize !in 1..100 || !hasStandardAuthority(context) || !isContextCurrent(context)) {
            return ArtistFollowSnapshotResult.Incomplete
        }
        var page = 1
        var expectedTotal: Int? = null
        var expectedVersion: Long? = null
        var rawCount = 0
        val artists = linkedSetOf<ArtistFollowTarget>()
        val relationKeys = linkedSetOf<String>()
        while (true) {
            if (!isContextCurrent(context)) return ArtistFollowSnapshotResult.Incomplete
            val response = executeOrNull(
                context,
                AuthenticatedRequest(
                    backend = KugouBackend.STANDARD,
                    purpose = ARTIST_FOLLOW_LIST_READ_PURPOSE,
                    endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("page", page)
                        addProperty("page_size", pageSize)
                    }.toString(),
                ),
            ) ?: return ArtistFollowSnapshotResult.Incomplete
            if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return ArtistFollowSnapshotResult.Incomplete
            val parsed = ArtistFollowResponseParser.listPage(response.body)
                ?: return ArtistFollowSnapshotResult.Incomplete
            if (expectedTotal == null) {
                expectedTotal = parsed.total
                expectedVersion = parsed.listVersion
            } else if (expectedTotal != parsed.total || expectedVersion != parsed.listVersion) {
                return ArtistFollowSnapshotResult.Incomplete
            }
            if (parsed.relationKeys.any { !relationKeys.add(it) }) return ArtistFollowSnapshotResult.Incomplete
            artists += parsed.artists
            rawCount += parsed.rawCount
            val total = requireNotNull(expectedTotal)
            if (rawCount > total) return ArtistFollowSnapshotResult.Incomplete
            if (rawCount == total) {
                if (!isContextCurrent(context)) return ArtistFollowSnapshotResult.Incomplete
                return ArtistFollowSnapshotResult.Complete(
                    ArtistFollowSnapshot(
                        total = total,
                        listVersion = requireNotNull(expectedVersion),
                        rawCount = rawCount,
                        followedArtists = artists.toSet(),
                    ),
                )
            }
            if (parsed.rawCount == 0) return ArtistFollowSnapshotResult.Incomplete
            page += 1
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

class KugouArtistFollowRepository(
    private val readRepository: ArtistFollowReadRepository,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
) {
    suspend fun follow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowWriteOutcome = mutate(context, target, follow = true)

    suspend fun unfollow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowWriteOutcome = mutate(context, target, follow = false)

    private suspend fun mutate(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        follow: Boolean,
    ): ArtistFollowWriteOutcome {
        if (!hasStandardAuthority(context) || !isContextCurrent(context)) {
            return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
        }
        val pre = readRepository.readExact(context, target)
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
        if (pre == ArtistFollowRelationState.Unknown) {
            return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.UnknownPreRead)
        }
        val desired = if (follow) ArtistFollowRelationState.Followed else ArtistFollowRelationState.NotFollowed
        if (pre == desired) return ArtistFollowWriteOutcome.NoOpAlreadySatisfied

        val purpose = if (follow) ARTIST_FOLLOW_SINGER_PURPOSE else ARTIST_UNFOLLOW_SINGER_PURPOSE
        val endpoint = if (follow) ARTIST_FOLLOW_SINGER_ENDPOINT else ARTIST_UNFOLLOW_SINGER_ENDPOINT
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
        val response = try {
            context.executor.execute(
                AuthenticatedRequest(
                    backend = KugouBackend.STANDARD,
                    purpose = purpose,
                    endpoint = endpoint,
                    method = "POST",
                    body = JsonObject().apply { addProperty("singerid", target.providerSingerId) }.toString(),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val ack = response?.toArtistAck() ?: ArtistFollowAck.Unknown

        // A changed account/session/backend can never trigger another request or publish old truth.
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Ambiguous()
        val post = readRepository.readExact(context, target)
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Ambiguous()
        if (post == desired) return ArtistFollowWriteOutcome.Succeeded(desired)
        if (post == ArtistFollowRelationState.Unknown) return ArtistFollowWriteOutcome.Ambiguous()
        return when (ack) {
            ArtistFollowAck.Rejected -> ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.ExplicitProviderReject)
            ArtistFollowAck.Accepted,
            ArtistFollowAck.Unknown,
            -> ArtistFollowWriteOutcome.Ambiguous(post)
        }
    }
}

private fun AuthenticatedResponse.toArtistAck(): ArtistFollowAck {
    if (!isSuccessfulTransport()) return ArtistFollowAck.Unknown
    return ArtistFollowResponseParser.ack(body)
}

private fun AuthenticatedResponse.isSuccessfulTransport(): Boolean =
    transportFailure == null && statusCode in 200..299

private fun hasStandardAuthority(context: AuthenticatedRequestContext): Boolean =
    context.provider == AccountProvider.KUGOU &&
        context.accountIdentity.provider == AccountProvider.KUGOU &&
        context.sessionNamespace == KugouSessionNamespace.STANDARD &&
        context.sessionGeneration.namespace == KugouSessionNamespace.STANDARD
