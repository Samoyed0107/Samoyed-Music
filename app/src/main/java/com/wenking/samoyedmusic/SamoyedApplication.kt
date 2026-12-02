package com.wenking.samoyedmusic

import android.app.Application
import com.wenking.samoyedmusic.core.lite.Lite529RegistrationOwner
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationCoordinator
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore
import com.wenking.samoyedmusic.feature.account.auth.LiteDailyVipClaimOwner
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import com.wenking.samoyedmusic.feature.player.SharedPlayerLyricsRuntime

/** Process-owned dependencies. Never send registration traffic at application startup. */
class SamoyedApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SharedPlayerLyricsRuntime.attachContext(this)
    }

    private val liteDailyVipClaim by lazy {
        LiteDailyVipClaimOwner.production(this, ProductionAuthRuntimes.production(this).lite)
    }

    internal fun onAppForeground() = liteDailyVipClaim.onAppForeground()

    internal fun onAppBackground() = liteDailyVipClaim.onAppBackground()

    val liteRegistrationStore: SamoyedLiteRegistrationStore by lazy {
        SamoyedLiteRegistrationStore(this)
    }
    val liteRegistrationOwner: Lite529RegistrationOwner by lazy {
        Lite529RegistrationOwner(liteRegistrationStore)
    }
    val liteProductionRegistration: LiteProductionRegistrationCoordinator by lazy {
        LiteProductionRegistrationCoordinator(
            this,
            liteRegistrationStore,
            liteRegistrationOwner,
        )
    }

    /** Explicit preparation only. No startup registration or network execution. */
    fun prepareLite529Registration() = liteRegistrationOwner.prepareFromContext(this)
}
