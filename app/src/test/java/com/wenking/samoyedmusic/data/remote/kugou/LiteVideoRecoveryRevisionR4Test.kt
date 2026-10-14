package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LiteVideoRecoveryRevisionR4Test {
    @Test
    fun recoveryAndCredentialReplacementRetireRegisteredVideoAuthorityWithoutEpochIncrement() {
        val context: Context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putString("install_uuid", "install-r4")
            .putLong("generation", 2)
            .putLong("recovery_generation", 2)
            .putLong("credential_epoch", 5)
            .putString("mid", "12345678901234567890123456789012")
            .putString("dfid", "REGISTERED_DFID_A")
            .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED").commit()
        try {
            val store = LiteVideoRegisteredAuthorityStore(context)
            val first = requireNotNull(store.current())
            assertEquals(first, store.current())
            prefs.edit().putLong("recovery_generation", 3).commit()
            val recovered = requireNotNull(store.current())
            assertNotEquals(first.namespaceEpoch, recovered.namespaceEpoch)
            assertNotEquals(first.namespace, recovered.namespace)
            prefs.edit().putString("dfid", "REGISTERED_DFID_B").commit()
            val replaced = requireNotNull(store.current())
            assertEquals(recovered.credentialEpoch, replaced.credentialEpoch)
            assertEquals(recovered.namespaceEpoch, replaced.namespaceEpoch)
            assertNotEquals(recovered.namespace, replaced.namespace)
            assertEquals(replaced, store.current())
            prefs.edit().putString("dfid", "-").commit()
            val anonymous = requireNotNull(store.current())
            assertEquals(LiteVideoContextKind.ANONYMOUS_LITE_529, anonymous.deviceContext.kind)
            assertNotEquals(replaced.namespace, anonymous.namespace)
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
