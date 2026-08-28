package com.kugouconcept.pad.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpIcon
import com.kugouconcept.pad.core.design.KcpIconGraphic
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var uiState by rememberSaveable(stateSaver = SettingsUiStateSaver) {
        mutableStateOf(SettingsUiState())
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
                        selectedCategory = uiState.selectedCategory,
                        onCategorySelected = { category ->
                            uiState = updateSettingsState(
                                uiState,
                                SettingsAction.SelectCategory(category),
                            )
                        },
                        modifier = Modifier.width(236.dp),
                    )
                    SettingsContentPanel(
                        state = uiState,
                        onControlActivated = { control ->
                            uiState = updateSettingsState(
                                uiState,
                                SettingsAction.ActivateControl(control),
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = KcpSpacing.lg),
                    )
                }
            }
        }
    }
}

private val SettingsUiStateSaver = listSaver<SettingsUiState, Any>(
    save = { state ->
        listOf(
            state.selectedCategory.ordinal,
            state.playWithOtherApps,
            state.sleepTimer.ordinal,
            state.downloadQuality.ordinal,
            state.cacheBytes,
            state.useAppNotificationStyle,
            state.carBluetoothLyrics,
            state.desktopLyrics,
            state.lockScreenLyrics,
        )
    },
    restore = { values ->
        SettingsUiState(
            selectedCategory = SettingsCategory.frozenOrder
                .getOrElse(values[0] as Int) { SettingsCategory.default },
            playWithOtherApps = values[1] as Boolean,
            sleepTimer = FakeSleepTimer.entries
                .getOrElse(values[2] as Int) { FakeSleepTimer.Off },
            downloadQuality = FakeDownloadQuality.entries
                .getOrElse(values[3] as Int) { FakeDownloadQuality.Standard },
            cacheBytes = values[4] as Long,
            useAppNotificationStyle = values[5] as Boolean,
            carBluetoothLyrics = values[6] as Boolean,
            desktopLyrics = values[7] as Boolean,
            lockScreenLyrics = values[8] as Boolean,
        )
    },
)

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
