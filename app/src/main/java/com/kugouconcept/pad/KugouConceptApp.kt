package com.kugouconcept.pad

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kugouconcept.pad.core.common.pageHorizontalPadding
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.core.navigation.KcpNavHost
import com.kugouconcept.pad.core.navigation.navigateToFullPlayer
import com.kugouconcept.pad.core.navigation.navigateToTopLevel
import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.feature.player.CanonicalMiniPlayer
import com.kugouconcept.pad.playback.FakePlayerController

@Composable
fun KugouConceptApp(
    onQueueRequested: () -> Unit = {},
) {
    val navController = rememberNavController()
    val playerController = remember {
        FakePlayerController(
            queue = FakeMusicData.songs,
            initialPositionMs = 92_000L,
            initiallyPlaying = true,
        )
    }
    val playerState = playerController.state
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val currentDestination = AppDestination.fromRoute(currentRoute)
    val showTopLevelNavigation = currentRoute == null || currentDestination?.isTopLevel == true
    val showMiniPlayer = playerState.currentSong != null && currentDestination != AppDestination.FullPlayer

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = KcpTheme.colors.background,
    ) {
        Scaffold(
            modifier = Modifier.safeDrawingPadding(),
            containerColor = KcpTheme.colors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (showTopLevelNavigation) {
                    TopLevelNavigation(
                        currentDestination = currentDestination,
                        onDestinationSelected = navController::navigateToTopLevel,
                    )
                }
            },
            bottomBar = {
                if (showMiniPlayer) {
                    CanonicalMiniPlayer(
                        state = playerState,
                        onOpenFullPlayer = navController::navigateToFullPlayer,
                        onPlayPause = playerController::togglePlayPause,
                        onPrevious = playerController::playPrevious,
                        onNext = playerController::playNext,
                        onRepeat = playerController::cycleRepeatMode,
                        onQueue = onQueueRequested,
                    )
                }
            },
        ) { contentPadding ->
            KcpNavHost(
                navController = navController,
                playerState = playerState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
            )
        }
    }
}

@Composable
private fun TopLevelNavigation(
    currentDestination: AppDestination?,
    onDestinationSelected: (AppDestination) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val horizontalPadding = pageHorizontalPadding(maxWidth)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = horizontalPadding,
                    vertical = KcpSpacing.md,
                ),
        ) {
            KcpGlassSurface(
                level = GlassLevel.Level1,
                shape = RoundedCornerShape(KcpRadii.pill),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .widthIn(max = KcpDimensions.contentMaxWidth),
            ) {
                Row(
                    modifier = Modifier.padding(KcpSpacing.xxs),
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    AppDestination.topLevelDestinations.forEach { destination ->
                        val isSelected = destination == currentDestination
                        val shape = RoundedCornerShape(KcpRadii.pill)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(
                                    if (isSelected) KcpTheme.colors.accentSoft
                                    else KcpTheme.colors.surface.copy(alpha = 0f),
                                )
                                .heightIn(min = KcpDimensions.minimumTouchTarget)
                                .clickable { onDestinationSelected(destination) }
                                .semantics {
                                    selected = isSelected
                                    role = Role.Tab
                                }
                                .padding(horizontal = KcpSpacing.xl),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = destination.label,
                                style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
                                color = if (isSelected) {
                                    KcpTheme.colors.accent
                                } else {
                                    KcpTheme.colors.textSecondary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
