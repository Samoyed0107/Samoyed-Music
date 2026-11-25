package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpConfirmDialog
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpNoticeDialog
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.CollectionPickerPresentation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalPageMoreSurface(
    expanded: Boolean,
    presentation: CollectionPickerPresentation,
    onDismiss: () -> Unit,
    onAction: (LocalPageAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!expanded) return
    val content: @Composable () -> Unit = {
        LocalSurfaceTitle("本地音乐工具")
        LocalPageActionPolicy.actions.forEach { action ->
            LocalActionRow(action.label, false) { onAction(action) }
        }
    }
    when (presentation) {
        CollectionPickerPresentation.AnchoredPopover -> Box(modifier) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = onDismiss,
                modifier = Modifier.widthIn(min = 300.dp, max = 360.dp),
                containerColor = KcpTheme.colors.glassStrong,
                shape = RoundedCornerShape(KcpRadii.lg),
            ) { content() }
        }
        CollectionPickerPresentation.MediumModal -> LocalModal(onDismiss, 420.dp, content)
        CollectionPickerPresentation.CompactBottomSheet -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) { Column(Modifier.fillMaxWidth().padding(bottom = KcpSpacing.xl)) { content() } }
    }
}

@Composable
internal fun LocalConfirmationSurface(
    request: LocalConfirmationRequest,
    presentation: CollectionPickerPresentation,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    KcpConfirmDialog(
        title = request.title,
        message = request.message,
        confirmLabel = request.confirmLabel,
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun LocalNoticeSurface(notice: String, onDismiss: () -> Unit) {
    KcpNoticeDialog(
        title = "操作结果",
        message = notice,
        confirmLabel = "知道了",
        onDismiss = onDismiss,
    )
}

@Composable
private fun LocalModal(onDismiss: () -> Unit, width: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.width(width).heightIn(max = 620.dp),
        ) { Column(Modifier.padding(vertical = KcpSpacing.sm)) { content() } }
    }
}

@Composable
private fun LocalSurfaceTitle(title: String) {
    Text(
        title,
        modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
        style = MaterialTheme.typography.titleMedium,
        color = KcpTheme.colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun LocalActionRow(label: String, destructive: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = KcpSpacing.lg),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, color = if (destructive) Color(0xFFD94B55) else KcpTheme.colors.textPrimary)
    }
}
