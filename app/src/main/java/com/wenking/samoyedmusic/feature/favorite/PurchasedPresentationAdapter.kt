package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.feature.account.purchased.PurchasedCatalogSnapshot
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedReadState

data class PurchasedShellProjection(
    val counts: Map<FavoriteContentCategory, Int>,
    val snapshot: PurchasedCatalogSnapshot?,
    val loading: Boolean,
    val unavailable: Boolean,
)

fun PurchasedReadState.toPurchasedShellProjection(): PurchasedShellProjection = when (this) {
    is PurchasedReadState.Current -> PurchasedShellProjection(
        counts = mapOf(
            FavoriteContentCategory.Songs to snapshot.songs.size,
            FavoriteContentCategory.Albums to snapshot.albums.size,
            FavoriteContentCategory.Artists to 0,
            FavoriteContentCategory.Videos to 0,
        ),
        snapshot = snapshot,
        loading = false,
        unavailable = false,
    )
    is PurchasedReadState.Loading -> PurchasedShellProjection(emptyPurchasedCounts(), null, true, false)
    PurchasedReadState.Unknown -> PurchasedShellProjection(emptyPurchasedCounts(), null, false, false)
    PurchasedReadState.Stale,
    PurchasedReadState.InvalidIdentity,
    is PurchasedReadState.Unavailable,
    -> PurchasedShellProjection(emptyPurchasedCounts(), null, false, true)
}

private fun emptyPurchasedCounts(): Map<FavoriteContentCategory, Int> =
    FavoriteContentCategory.entries.associateWith { 0 }
