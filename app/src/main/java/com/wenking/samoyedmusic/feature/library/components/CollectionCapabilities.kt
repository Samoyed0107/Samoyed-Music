package com.wenking.samoyedmusic.feature.library.components

enum class CollectionAccess {
    OWNED_MANAGEABLE,
    READ_ONLY,
}

data class CollectionCapabilities(
    val access: CollectionAccess,
    val canSearch: Boolean,
    val canSort: Boolean,
    val canMultiSelect: Boolean,
    val canRemoveFromSource: Boolean,
    val canReorderSource: Boolean,
) {
    init {
        if (access == CollectionAccess.READ_ONLY) {
            require(!canSearch && !canSort && !canRemoveFromSource && !canReorderSource) {
                "Read-only collections cannot inherit search, sort, or source mutation capabilities."
            }
        }
        require(canMultiSelect || !canRemoveFromSource) {
            "Source removal requires an available selection mode."
        }
    }

    companion object {
        val OwnedManageablePlaylist = CollectionCapabilities(
            access = CollectionAccess.OWNED_MANAGEABLE,
            canSearch = true,
            canSort = true,
            canMultiSelect = true,
            canRemoveFromSource = true,
            canReorderSource = false,
        )

        val ReadOnly = CollectionCapabilities(
            access = CollectionAccess.READ_ONLY,
            canSearch = false,
            canSort = false,
            canMultiSelect = true,
            canRemoveFromSource = false,
            canReorderSource = false,
        )
    }
}
