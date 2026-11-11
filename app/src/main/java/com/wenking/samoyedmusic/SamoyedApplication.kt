package com.wenking.samoyedmusic

import android.app.Application
import com.wenking.samoyedmusic.core.lite.Lite529RegistrationOwner
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationCoordinator

/** Process-owned dependencies. Never send registration traffic at application startup. */
class SamoyedApplication : Application() {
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
