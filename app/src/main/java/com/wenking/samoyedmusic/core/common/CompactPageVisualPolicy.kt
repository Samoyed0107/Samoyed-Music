package com.wenking.samoyedmusic.core.common

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Opt-in visual padding policy for Phone compact screens (PHONE A My, PHONE B Discover, PHONE C Favorites).
 * Protects Pad / wide layouts from accidental regressions while providing phone-adapted margins and clearance.
 */
object CompactPageVisualPolicy {
    /** 16dp horizontal margin for compact phone layout, matching Figma 393px width with 361px content lane */
    val PhoneHorizontalPadding: Dp = 16.dp

    /** 100dp bottom inset ensuring last item scrolls completely clear of the singleton root MiniPlayer */
    val PhoneBottomContentInset: Dp = 100.dp

    /** 6dp top content spacing */
    val PhoneTopContentInset: Dp = 6.dp

    /** Phone breakpoint: screens narrower than 600dp are treated as compact phone */
    const val PhoneBreakpointDp: Int = 600

    fun isPhoneCompact(width: Dp): Boolean = width < 600.dp
}
