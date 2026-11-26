package com.wenking.samoyedmusic.feature.account.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteDailyVipClaimOutcome
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteDailyVipClaimRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipEntitlementRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.parseLiteDailyVipClaim
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParseResult
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.LiteVipEntitlementParser
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val CLAIM_PREFS = "lite_daily_vip_claim"
private const val MAX_DAILY_CLAIM_ATTEMPTS = 2
private const val CLAIM_RETRY_COOLDOWN_MILLIS = 10 * 60 * 1_000L
private val BEIJING_ZONE = ZoneId.of("Asia/Shanghai")

internal data class LiteDailyVipClaimRecord(
    val day: String,
    val attempts: Int,
    val attemptedAtMillis: Long,
    val outcome: LiteDailyVipClaimOutcome? = null,
)

internal interface LiteDailyVipClaimStore {
    fun read(account: AccountIdentity): LiteDailyVipClaimRecord?
    fun write(account: AccountIdentity, record: LiteDailyVipClaimRecord): Boolean
}

/** One process owner, started by the first foreground Activity and driven by the Lite runtime. */
internal class LiteDailyVipClaimOwner(
    private val runtime: ProductionAuthRuntime,
    scope: CoroutineScope,
    private val store: LiteDailyVipClaimStore,
    private val clock: () -> Instant = Instant::now,
    private val report: (String) -> Unit = {},
) {
    // Each resume has a fresh marker, even if a pause/resume pair is conflated during a request.
    private val foreground = MutableStateFlow<Any?>(null)
    private val entitlementParser = LiteVipEntitlementParser()
    private var lastRejectedGeneration: SessionGeneration? = null

    init {
        require(runtime.sessionNamespace == KugouSessionNamespace.LITE)
        scope.launch {
            runtime.state
                .map { (it as? ProductionAuthState.LoggedIn)?.context }
                .distinctUntilChanged()
                .collectLatest { context ->
                    if (context != null) {
                        foreground.collect { signal ->
                            if (signal != null) attemptIfDue(context)
                        }
                    }
                }
        }
    }

    fun onAppForeground() {
        foreground.value = Any()
    }

    fun onAppBackground() {
        foreground.value = null
    }

    private suspend fun attemptIfDue(context: AuthenticatedRequestContext) {
        val now = clock()
        val day = now.atZone(BEIJING_ZONE).toLocalDate()
        val account = context.accountIdentity
        val dayKey = day.toString()
        val nowMillis = now.toEpochMilli()
        val reservation = runtime.runSessionSideEffectIfCurrent(context) {
            if (foreground.value == null) return@runSessionSideEffectIfCurrent null
            val previous = store.read(account)?.takeIf { it.day == dayKey }
            if (previous != null && !mayRetry(previous, context.sessionGeneration, nowMillis)) {
                return@runSessionSideEffectIfCurrent null
            }
            // Persist the budget before an uncertain POST can reach the Provider.
            val attempt = LiteDailyVipClaimRecord(
                day = dayKey,
                attempts = (previous?.attempts ?: 0) + 1,
                attemptedAtMillis = nowMillis,
            )
            if (!store.write(account, attempt)) {
                report("storage=RESERVATION_FAILED")
                return@runSessionSideEffectIfCurrent null
            }
            attempt
        }
        val attempt = (reservation as? AuthenticatedSessionSideEffectResult.Current)?.value ?: return
        val response = context.executor.execute(liteDailyVipClaimRequest(day))
        val outcome = parseLiteDailyVipClaim(response)
        val publication = runtime.runSessionSideEffectIfCurrent(context) {
            if (outcome == LiteDailyVipClaimOutcome.AUTH_REJECTED) {
                lastRejectedGeneration = context.sessionGeneration
            }
            if (!store.write(account, attempt.copy(outcome = outcome))) report("storage=RESULT_FAILED")
            report("claim=${outcome.name}")
        }
        if (publication is AuthenticatedSessionSideEffectResult.Current && (outcome.confirmed || outcome.retryable)) {
            refreshEntitlement(context)
        }
    }

    private fun mayRetry(
        previous: LiteDailyVipClaimRecord,
        generation: SessionGeneration,
        nowMillis: Long,
    ): Boolean {
        if (previous.attempts >= MAX_DAILY_CLAIM_ATTEMPTS) return false
        if (previous.outcome == LiteDailyVipClaimOutcome.AUTH_REJECTED) {
            // The rejected credential must have been superseded or revalidated by the Auth runtime.
            return generation != lastRejectedGeneration
        }
        return previous.outcome?.retryable != false &&
            nowMillis - previous.attemptedAtMillis >= CLAIM_RETRY_COOLDOWN_MILLIS
    }

    private suspend fun refreshEntitlement(context: AuthenticatedRequestContext) {
        val response = context.executor.execute(liteVipEntitlementRequest())
        val parsed = if (response.statusCode in 200..299 && response.transportFailure == null) {
            entitlementParser.parse(response.body, context.accountIdentity, context.sessionGeneration)
        } else {
            null
        }
        val category = when (parsed) {
            is LiteVipEntitlementParseResult.Success -> "AVAILABLE"
            is LiteVipEntitlementParseResult.ProviderFailure -> "REJECTED"
            LiteVipEntitlementParseResult.InvalidResponse -> "INVALID_RESPONSE"
            null -> "UNAVAILABLE"
        }
        // This endpoint queries membership products. It cannot confirm a daily claim receipt.
        runtime.runSessionSideEffectIfCurrent(context) { report("entitlement=$category") }
    }

    companion object {
        fun production(context: Context, liteRuntime: ProductionAuthRuntime): LiteDailyVipClaimOwner =
            LiteDailyVipClaimOwner(
                runtime = liteRuntime,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                store = PreferenceClaimStore(context.getSharedPreferences(CLAIM_PREFS, Context.MODE_PRIVATE)),
                report = { if (BuildConfig.DEBUG) Log.d("LiteDailyVipClaim", it) },
            )
    }
}

private class PreferenceClaimStore(private val preferences: SharedPreferences) : LiteDailyVipClaimStore {
    override fun read(account: AccountIdentity): LiteDailyVipClaimRecord? {
        val key = prefKey(account)
        return LiteDailyVipClaimRecord(
            day = preferences.getString("$key.day", null) ?: return null,
            attempts = preferences.getInt("$key.attempts", 0),
            attemptedAtMillis = preferences.getLong("$key.attempted_at", 0L),
            outcome = preferences.getString("$key.outcome", null)?.let { name ->
                LiteDailyVipClaimOutcome.entries.firstOrNull { it.name == name }
            },
        )
    }

    override fun write(account: AccountIdentity, record: LiteDailyVipClaimRecord): Boolean {
        val key = prefKey(account)
        return preferences.edit()
            .putString("$key.day", record.day)
            .putInt("$key.attempts", record.attempts)
            .putLong("$key.attempted_at", record.attemptedAtMillis)
            .putString("$key.outcome", record.outcome?.name)
            .commit()
    }

    private fun prefKey(account: AccountIdentity) = "${account.provider.name}.${account.nativeUserId}"
}
