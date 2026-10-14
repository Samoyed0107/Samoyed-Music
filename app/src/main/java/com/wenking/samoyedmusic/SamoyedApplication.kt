package com.wenking.samoyedmusic

import android.app.Application
import com.wenking.samoyedmusic.core.lite.Lite529RegistrationOwner
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore

/** Process-owned dependencies. Registration remains an explicit offline one-shot operation. */
class SamoyedApplication : Application() {
    val liteRegistrationStore: SamoyedLiteRegistrationStore by lazy {
        SamoyedLiteRegistrationStore(this)
    }
    val liteRegistrationOwner: Lite529RegistrationOwner by lazy {
        Lite529RegistrationOwner(liteRegistrationStore)
    }

    /** Explicit preparation only. No startup registration or network execution. */
    fun prepareLite529Registration() = liteRegistrationOwner.prepareFromContext(this)
}
