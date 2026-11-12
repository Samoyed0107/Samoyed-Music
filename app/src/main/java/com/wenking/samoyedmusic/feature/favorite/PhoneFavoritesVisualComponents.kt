package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Standalone Preview-only song-row illustration.
 * Real Favorites runtime uses PadFavoritesSongsView + canonical LibrarySongRow.
 * Do not instantiate Provider/download ownership or a second MiniPlayer in previews.
 */
@Composable
private fun PhoneFavoritesIllustration() {
    var selectedCollection by remember { mutableStateOf(FavoriteCollectionSegment.Favorites) }
    var favoriteCategory by remember { mutableStateOf(AccountFavoriteCategory.Songs) }
    Column(modifier = Modifier.fillMaxSize().background(Color(0xFFF8FCFF))) {
        PadFavoritesHeader(
            selectedCollection = selectedCollection,
            onCollectionSelected = { selectedCollection = it },
            onBack = {},
        )
        AccountFavoriteCategoryTabs(
            selected = favoriteCategory,
            onSelected = { favoriteCategory = it },
        )
        if (favoriteCategory == AccountFavoriteCategory.Songs) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                listOf(
                    "Take Me Hand" to "DAISHI DANCE",
                    "我用什么把你留住" to "福禄寿FloruitShow",
                    "海风与日落" to "陈鸿宇",
                    "世界的尽头是温柔" to "房东的猫",
                ).forEachIndexed { index, item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp)
                                .background(Color(0xFFE3F4FD), RoundedCornerShape(9.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.first,
                                color = if (index == 0) Color(0xFF0385C7) else Color(0xFF17283A),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = item.second,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF8190A5),
                            )
                        }
                        Text("⋯", color = Color(0xFF8190A5))
                    }
                }
            }
        }
    }
}

@Preview(name = "Phone C Favorites 393dp (Preview-only illustration)", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
fun PhoneFavoritesSongsReferencePreview() {
    MaterialTheme { PhoneFavoritesIllustration() }
}

@Preview(name = "Phone C Favorites Five Tabs 360dp Large Font", widthDp = 360, heightDp = 800, fontScale = 1.6f, showBackground = true)
@Composable
fun PhoneFavoritesFiveTabsLargeFontPreview() {
    MaterialTheme { PhoneFavoritesIllustration() }
}
