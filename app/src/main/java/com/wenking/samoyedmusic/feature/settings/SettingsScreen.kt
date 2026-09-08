package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onAction: (SettingsAction) -> Unit,
    onNavigate: (SettingsControl) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeChoiceName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeChoice = activeChoiceName?.let { name ->
        SettingsControl.entries.firstOrNull { it.name == name }
    }

    LaunchedEffect(state.cacheClearState) {
        if (state.cacheClearState == CacheClearState.Clearing) {
            delay(450)
            onAction(SettingsAction.CompleteCacheClear)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        SettingsAmbientBackground(modifier = Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Default) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxSize()
                    .padding(vertical = KcpSpacing.sm),
            ) {
                SettingsHeader(onBack = onBack)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = KcpSpacing.xs, bottom = KcpSpacing.md),
                ) {
                    SettingsCategoryNavigation(
                        categories = SettingsCategory.frozenOrder,
                        selectedCategory = state.selectedCategory,
                        onCategorySelected = { category ->
                            activeChoiceName = null
                            onAction(SettingsAction.SelectCategory(category))
                        },
                        modifier = Modifier.width(236.dp),
                    )
                    SettingsContentPanel(
                        state = state,
                        activeChoice = activeChoice,
                        onControlActivated = { control ->
                            when (control.interaction) {
                                SettingsControlInteraction.Toggle -> onAction(SettingsAction.Toggle(control))
                                SettingsControlInteraction.Choice -> activeChoiceName = control.name
                                SettingsControlInteraction.Action -> onAction(SettingsAction.RequestCacheClear)
                                SettingsControlInteraction.Navigation -> onNavigate(control)
                                SettingsControlInteraction.Passive -> Unit
                            }
                        },
                        onChoiceSelected = { control, optionId ->
                            onAction(SettingsAction.SelectChoice(control, optionId))
                            activeChoiceName = null
                        },
                        onChoiceDismissed = { activeChoiceName = null },
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = KcpSpacing.lg),
                    )
                }
            }
        }

        if (state.cacheClearState == CacheClearState.Confirmation) {
            AlertDialog(
                onDismissRequest = { onAction(SettingsAction.DismissCacheClear) },
                title = { Text("清除缓存") },
                text = { Text("确定清除本页展示的演示数据吗？此操作不会删除歌曲或下载内容。") },
                confirmButton = {
                    Button(onClick = { onAction(SettingsAction.ConfirmCacheClear) }) {
                        Text("清除")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { onAction(SettingsAction.DismissCacheClear) }) {
                        Text("取消")
                    }
                },
                containerColor = KcpTheme.colors.glassStrong,
            )
        }
    }
}

@Composable
private fun SettingsHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .semantics { contentDescription = "返回" },
        ) {
            KcpIcon(
                graphic = KcpIconGraphic.Back,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(23.dp),
            )
        }
        Text(
            text = "设置",
            modifier = Modifier.padding(start = KcpSpacing.md),
            style = MaterialTheme.typography.headlineMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
