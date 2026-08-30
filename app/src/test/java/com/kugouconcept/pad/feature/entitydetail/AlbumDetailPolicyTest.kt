package com.kugouconcept.pad.feature.entitydetail

import com.kugouconcept.pad.feature.library.components.CollectionAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDetailPolicyTest {
    @Test
    fun remoteAlbumDefaultsReadOnlyWithSafeSelectionAndNoSourceMutation() {
        val capabilities = remoteAlbumCollectionCapabilities()

        assertEquals(CollectionAccess.READ_ONLY, capabilities.access)
        assertFalse(capabilities.canSearch)
        assertFalse(capabilities.canSort)
        assertTrue(capabilities.canMultiSelect)
        assertFalse(capabilities.canRemoveFromSource)
        assertFalse(capabilities.canReorderSource)
    }
}
