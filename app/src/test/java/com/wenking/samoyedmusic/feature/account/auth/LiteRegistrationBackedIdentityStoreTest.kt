package com.wenking.samoyedmusic.feature.account.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LiteRegistrationBackedIdentityStoreTest {
    @Test
    fun firstAtomicUpdateAlsoReturnsRegisteredCanonicalIdentity() {
        val delegate = RecordingStore(null)
        val authority = LiteRegisteredDeviceAuthority("281949768489412648962353822266799178366", "provider-issued-dfid")
        val store = LiteRegistrationBackedIdentityStore(delegate) { authority }
        val owner = InstallDeviceIdentityOwner(store, InstallDeviceIdentityFactory())

        val first = owner.updateDfid("synthetic-other-valid-dfid")
        assertEquals(authority.mid, first.mid)
        assertEquals(authority.dfid, first.dfid)
        assertEquals(first, delegate.value)
        assertEquals(first, owner.getOrCreate())
    }

    @Test
    fun concurrentFirstCreationAcrossStores_publishesOneCanonicalIdentity() {
        val delegate = RecordingStore(null)
        val authority = LiteRegisteredDeviceAuthority("281949768489412648962353822266799178366", "provider-issued-dfid")
        val stores = (1..4).map { LiteRegistrationBackedIdentityStore(delegate) { authority } }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val results = pool.invokeAll((1..32).map { index ->
                Callable {
                    InstallDeviceIdentityOwner(stores[index % stores.size], InstallDeviceIdentityFactory()).getOrCreate()
                }
            }).map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, results.distinct().size)
            assertEquals(authority.mid, results.first().mid)
            assertEquals(authority.dfid, results.first().dfid)
            assertEquals(results.first(), delegate.value)
            assertEquals(1, delegate.replaceCount)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun firstCreatedIdentity_isCanonicalBeforeOwnerReceivesIt() {
        val delegate = RecordingStore(null)
        val authority = LiteRegisteredDeviceAuthority("281949768489412648962353822266799178366", "provider-issued-dfid")
        val store = LiteRegistrationBackedIdentityStore(delegate) { authority }
        var creates = 0
        val owner = InstallDeviceIdentityOwner(store, InstallDeviceIdentityFactory(randomId = { "value-${++creates}" }))

        val first = owner.getOrCreate()
        assertEquals(authority.mid, first.mid)
        assertEquals(authority.dfid, first.dfid)
        assertEquals(first, delegate.value)
        assertEquals(first, store.load())
        assertEquals(first, owner.getOrCreate())
        assertEquals(3, creates)
        assertEquals(1, delegate.replaceCount)
    }

    @Test
    fun firstCreationPersistenceFailure_neverPublishesRawIdentity() {
        val delegate = RecordingStore(null)
        delegate.failReplace = true
        val authority = LiteRegisteredDeviceAuthority("281949768489412648962353822266799178366", "provider-issued-dfid")
        val owner = InstallDeviceIdentityOwner(LiteRegistrationBackedIdentityStore(delegate) { authority }, InstallDeviceIdentityFactory())
        assertThrows(IllegalStateException::class.java) { owner.getOrCreate() }
        assertEquals(null, delegate.value)
    }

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
        var failReplace = false

        override fun load(): InstallDeviceIdentity? = value

        override fun replace(identity: InstallDeviceIdentity) {
            if (failReplace) throw IllegalStateException("synthetic persistence failure")
            replaceCount++
            value = identity
        }
    }
}
