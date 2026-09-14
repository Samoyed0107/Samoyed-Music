package com.wenking.samoyedmusic.feature.localmusic.domain

sealed interface LocalLibraryMembership {
    data class ImportedExternal(val membership: ImportedMembership) : LocalLibraryMembership

    /** App-owned download identity remains separate from MediaStore identity. */
    data class ManagedDownload(val managedDownloadId: String) : LocalLibraryMembership {
        init {
            require(managedDownloadId.isNotBlank()) { "managedDownloadId must not be blank" }
        }
    }
}

/** Local is a derived union; neither source is converted into the other's ownership model. */
fun deriveLocalLibraryMemberships(
    importedExternal: Collection<ImportedMembership>,
    managedDownloadIds: Collection<String>,
): List<LocalLibraryMembership> = buildList {
    importedExternal.distinct().mapTo(this, LocalLibraryMembership::ImportedExternal)
    managedDownloadIds.distinct().mapTo(this, LocalLibraryMembership::ManagedDownload)
}
