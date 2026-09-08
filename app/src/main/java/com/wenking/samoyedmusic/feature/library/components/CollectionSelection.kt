package com.wenking.samoyedmusic.feature.library.components

data class CollectionSelectionState<ID>(
    val isActive: Boolean = false,
    val selectedIds: List<ID> = emptyList(),
) {
    val selectedCount: Int get() = selectedIds.size
    val hasSelection: Boolean get() = selectedIds.isNotEmpty()

    fun enter(): CollectionSelectionState<ID> = copy(isActive = true, selectedIds = emptyList())

    fun exit(): CollectionSelectionState<ID> = CollectionSelectionState()

    fun toggle(id: ID): CollectionSelectionState<ID> {
        if (!isActive) return this
        return if (id in selectedIds) {
            copy(selectedIds = selectedIds.filterNot { it == id })
        } else {
            copy(selectedIds = selectedIds + id)
        }
    }

    fun selectAll(availableIds: List<ID>): CollectionSelectionState<ID> =
        if (isActive) copy(selectedIds = availableIds.distinct()) else this

    fun deselectAll(): CollectionSelectionState<ID> =
        if (isActive) copy(selectedIds = emptyList()) else this

    fun reconcile(availableIds: List<ID>): CollectionSelectionState<ID> {
        val available = availableIds.toSet()
        return copy(selectedIds = selectedIds.filter { it in available })
    }

    fun isAllSelected(availableIds: List<ID>): Boolean {
        val uniqueAvailable = availableIds.distinct()
        return uniqueAvailable.isNotEmpty() && selectedIds.size == uniqueAvailable.size &&
            selectedIds.containsAll(uniqueAvailable)
    }
}

enum class CollectionBackAction {
    CancelSearch,
    ExitSelection,
    NavigateBack,
}

fun resolveCollectionBackAction(
    searchActive: Boolean,
    selectionActive: Boolean,
): CollectionBackAction = when {
    searchActive -> CollectionBackAction.CancelSearch
    selectionActive -> CollectionBackAction.ExitSelection
    else -> CollectionBackAction.NavigateBack
}
