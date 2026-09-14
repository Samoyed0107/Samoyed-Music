package com.wenking.samoyedmusic.feature.localmusic.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DerivedLocalLibraryTest {
    @Test
    fun localUnionPreservesExternalAndManagedOwnershipModels() {
        val external = ImportedMembership(MediaStoreAssetKey("external_primary", 7L))

        val local = deriveLocalLibraryMemberships(
            importedExternal = listOf(external),
            managedDownloadIds = listOf("7"),
        )

        assertEquals(2, local.size)
        assertTrue(local[0] is LocalLibraryMembership.ImportedExternal)
        assertTrue(local[1] is LocalLibraryMembership.ManagedDownload)
        assertEquals(
            external,
            (local[0] as LocalLibraryMembership.ImportedExternal).membership,
        )
        assertEquals(
            "7",
            (local[1] as LocalLibraryMembership.ManagedDownload).managedDownloadId,
        )
    }
}
