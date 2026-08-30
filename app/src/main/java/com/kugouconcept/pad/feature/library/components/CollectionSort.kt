package com.kugouconcept.pad.feature.library.components

data class CollectionSortOption<T>(
    val id: String,
    val label: String,
    val comparator: Comparator<T>,
)

class CollectionSortState private constructor(
    val selectedOptionId: String,
) {
    fun <T> select(
        optionId: String,
        availableOptions: List<CollectionSortOption<T>>,
    ): CollectionSortState = if (availableOptions.any { it.id == optionId }) {
        CollectionSortState(selectedOptionId = optionId)
    } else {
        this
    }

    companion object {
        fun <T> create(
            availableOptions: List<CollectionSortOption<T>>,
            preferredOptionId: String? = null,
        ): CollectionSortState {
            require(availableOptions.isNotEmpty()) { "A collection sort policy needs at least one option." }
            require(availableOptions.map { it.id }.distinct().size == availableOptions.size) {
                "Collection sort option IDs must be unique."
            }
            val selected = availableOptions.firstOrNull { it.id == preferredOptionId }
                ?: availableOptions.first()
            return CollectionSortState(selected.id)
        }
    }
}

fun <T> sortCollectionItems(
    items: List<T>,
    state: CollectionSortState,
    availableOptions: List<CollectionSortOption<T>>,
): List<T> {
    val option = availableOptions.firstOrNull { it.id == state.selectedOptionId }
        ?: return items.toList()
    return items.sortedWith(option.comparator)
}

enum class CollectionPickerPresentation {
    AnchoredPopover,
    MediumModal,
    CompactBottomSheet,
}

fun collectionPickerPresentation(windowWidthDp: Int): CollectionPickerPresentation = when {
    windowWidthDp >= 600 -> CollectionPickerPresentation.AnchoredPopover
    else -> CollectionPickerPresentation.CompactBottomSheet
}

fun collectionAdaptiveSurfacePresentation(windowWidthDp: Int): CollectionPickerPresentation = when {
    windowWidthDp >= 720 -> CollectionPickerPresentation.AnchoredPopover
    windowWidthDp >= 600 -> CollectionPickerPresentation.MediumModal
    else -> CollectionPickerPresentation.CompactBottomSheet
}
