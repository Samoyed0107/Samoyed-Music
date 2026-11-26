package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * Measures a bottom overlay before laying out the full viewport. The content slot can use
 * the overlay's current height for scroll tails and fixed controls in the same measure pass.
 */
@Composable
internal fun BottomOverlayLayout(
    modifier: Modifier,
    overlay: @Composable () -> Unit,
    contentAboveOverlay: Boolean = false,
    content: @Composable (overlayHeight: Dp) -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val overlayPlaceable = subcompose("overlay") { Box { overlay() } }.single().measure(
            constraints.copy(minWidth = 0, minHeight = 0),
        )
        val overlayHeight = overlayPlaceable.height.toDp()
        val contentPlaceable = subcompose("content") {
            Box(propagateMinConstraints = true) { content(overlayHeight) }
        }.single().measure(Constraints.fixed(width, height))

        layout(width, height) {
            contentPlaceable.place(0, 0, zIndex = if (contentAboveOverlay) 2f else 0f)
            overlayPlaceable.place(
                (width - overlayPlaceable.width) / 2,
                height - overlayPlaceable.height,
                zIndex = 1f,
            )
        }
    }
}
