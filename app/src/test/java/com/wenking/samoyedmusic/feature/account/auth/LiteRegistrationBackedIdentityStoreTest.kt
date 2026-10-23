package com.wenking.samoyedmusic.feature.account.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class LiteRegistrationBackedIdentityStoreTest {
    @Test
    fun registeredAuthority_atomicallyReplacesLegacyWireMidAndPlaceholderDfid() {
        val legacy = InstallDeviceIdentity(
            installationId = "legacy-install",
            providerSeed = "legacy-seed",
            mid = "111",
            uuid = "legacy-uuid",
            deviceCode = "legacy-device",
            dfid = "-",
        )
        val delegate = RecordingStore(legacy)
        val authority = LiteRegisteredDeviceAuthority(
            mid = "281949768489412648962353822266799178366",
            dfid = "provider-issued-dfid",
        )
        val store = LiteRegistrationBackedIdentityStore(delegate) { authority }

        val migrated = store.load()!!

        assertEquals(authority.mid, migrated.mid)
        assertEquals(authority.dfid, migrated.dfid)
        assertEquals(legacy.installationId, migrated.installationId)
        assertEquals(legacy.providerSeed, migrated.providerSeed)
        assertEquals(legacy.uuid, migrated.uuid)
        assertEquals(legacy.deviceCode, migrated.deviceCode)
        assertEquals(migrated, delegate.value)
        assertEquals(1, delegate.replaceCount)

        assertEquals(migrated, store.load())
        assertEquals(1, delegate.replaceCount)
    }

    @Test
    fun missingRegisteredAuthority_doesNotInventProviderIdentity() {
        val legacy = InstallDeviceIdentity(
            installationId = "legacy-install",
            providerSeed = "legacy-seed",
            mid = "111",
            uuid = "legacy-uuid",
            deviceCode = "legacy-device",
            dfid = null,
        )
        val delegate = RecordingStore(legacy)
        val store = LiteRegistrationBackedIdentityStore(delegate) { null }

        assertEquals(legacy, store.load())
        assertEquals(0, delegate.replaceCount)
    }

    private class RecordingStore(var value: InstallDeviceIdentity?) : InstallDeviceIdentityStore {
        var replaceCount = 0

        override fun load(): InstallDeviceIdentity? = value

        override fun replace(identity: InstallDeviceIdentity) {
            replaceCount++
            value = identity
        }
    }
}
