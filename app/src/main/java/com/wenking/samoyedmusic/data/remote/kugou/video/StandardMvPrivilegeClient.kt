package com.wenking.samoyedmusic.data.remote.kugou.video

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Uses the sole production session owner; the client never receives a token or credential store. */
internal interface StandardMvPrivilegeGateway {
    suspend fun check(
        videoId: String,
        level: Int,
        hash: String,
        behavior: StandardMvBehavior,
    ): StandardMvPrivilegeResult

    fun isCurrent(result: StandardMvPrivilegeResult): Boolean
}

internal class StandardMvPrivilegeClient(
    private val runtime: ProductionAuthRuntime,
) : StandardMvPrivilegeGateway {
    override suspend fun check(videoId: String, level: Int, hash: String, behavior: StandardMvBehavior): StandardMvPrivilegeResult {
        val context = runtime.authenticatedRequestContext
        val claim = StandardMvClaim(videoId, level, hash, behavior, runtime.currentSessionGeneration().value)
        fun result(decision: StandardMvDecision, http: Int? = null) = StandardMvPrivilegeResult(decision, claim, httpStatus = http)
        if (context == null || context.sessionNamespace != KugouSessionNamespace.STANDARD) return result(StandardMvDecision.AUTH_REQUIRED)
        if (context.sessionGeneration.value != claim.sessionGeneration || !current(context)) return result(StandardMvDecision.STALE_SESSION)
        val response = try { context.executor.execute(StandardMvPrivilegeContract.request(claim)) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            return result(if (current(context)) StandardMvDecision.TRANSPORT_ERROR else StandardMvDecision.STALE_SESSION)
        }
        if (!current(context)) return result(StandardMvDecision.STALE_SESSION, response.statusCode)
        val parsed = when (response.statusCode) {
            in 200..299 -> StandardMvPrivilegeContract.accept(claim, claim, context.sessionGeneration.value, response.body)
                .copy(httpStatus = response.statusCode)
            409 -> result(StandardMvDecision.STALE_SESSION, response.statusCode)
            401 -> result(StandardMvDecision.AUTH_REQUIRED, response.statusCode)
            403 -> result(StandardMvDecision.PROVIDER_REJECTED, response.statusCode)
            400, 501 -> result(StandardMvDecision.ROUTE_REJECTED, response.statusCode)
            else -> result(StandardMvDecision.TRANSPORT_ERROR, response.statusCode)
        }
        return if (current(context)) parsed else result(StandardMvDecision.STALE_SESSION, response.statusCode)
    }

    override fun isCurrent(result: StandardMvPrivilegeResult): Boolean {
        val context = runtime.authenticatedRequestContext ?: return false
        return context.sessionNamespace == KugouSessionNamespace.STANDARD &&
            context.sessionGeneration.value == result.claim.sessionGeneration &&
            current(context)
    }

    private fun current(context: AuthenticatedRequestContext): Boolean =
        runtime.isCurrent(context) && runtime.isCurrentSessionGeneration(context.sessionGeneration)
}

/** Opt-in in-memory enqueue counters, carrying only the two allowlisted behaviors. No logging. */
internal class StandardMvWireObservation : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StandardMvWireObservation>
    private val play = AtomicInteger()
    private val download = AtomicInteger()
    internal fun enqueued(behavior: StandardMvBehavior) {
        when (behavior) { StandardMvBehavior.PLAY -> play.incrementAndGet(); StandardMvBehavior.DOWNLOAD -> download.incrementAndGet() }
    }
    fun count(behavior: StandardMvBehavior): Int = when (behavior) {
        StandardMvBehavior.PLAY -> play.get(); StandardMvBehavior.DOWNLOAD -> download.get()
    }
}
