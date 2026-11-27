package com.wenking.samoyedmusic.feature.update

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.KcpConfirmActionRow
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.design.rememberMilkyPopoverWindowBounds

private const val DEFAULT_RELEASE_NOTE_FALLBACK = "包含体验优化与问题修复，可前往 GitHub Releases 查看更新详情。"

@Immutable
internal data class AppUpdateDialogSpec(
    val isPhone: Boolean,
    val cardWidth: Dp,
    val maxCardHeight: Dp,
    val contentPadding: Dp,
    val cornerRadius: Dp,
    val outerHorizontalMargin: Dp,
)

internal fun computeAppUpdateDialogSpec(
    windowWidth: Dp,
    windowHeight: Dp,
): AppUpdateDialogSpec {
    val isPhone = CompactPageVisualPolicy.isPhoneCompact(windowWidth)
    val outerHorizontalMargin = if (isPhone) 20.dp else 24.dp
    val preferredWidth = if (isPhone) 336.dp else 412.dp
    val maxAvailableWidth = (windowWidth - outerHorizontalMargin * 2).coerceAtLeast(240.dp)
    val cardWidth = minOf(preferredWidth, maxAvailableWidth)
    val maxCardHeight = (windowHeight - 48.dp).coerceAtLeast(220.dp)
    return AppUpdateDialogSpec(
        isPhone = isPhone,
        cardWidth = cardWidth,
        maxCardHeight = maxCardHeight,
        contentPadding = if (isPhone) 24.dp else 28.dp,
        cornerRadius = if (isPhone) 28.dp else 32.dp,
        outerHorizontalMargin = outerHorizontalMargin,
    )
}

@Composable
fun AppUpdateDialog(
    remoteVersion: RemoteAppVersion,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val popoverBounds = rememberMilkyPopoverWindowBounds()
    val availableWidth = minOf(popoverBounds.windowWidthDp, configuration.screenWidthDp.dp)
    val availableHeight = minOf(popoverBounds.windowHeightDp, configuration.screenHeightDp.dp)
    val spec = computeAppUpdateDialogSpec(
        windowWidth = availableWidth,
        windowHeight = availableHeight,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        // Keep the Dialog root tightly wrapped around the card + shadow margin (without fillMaxWidth)
        // so tapping dimmed backdrop space outside the card on Phone and Pad reliably triggers onDismiss.
        Box(
            modifier = Modifier
                .padding(horizontal = spec.outerHorizontalMargin, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            SoftRaisedBox(
                shape = RoundedCornerShape(spec.cornerRadius),
                level = SoftMaterialLevel.MyCardProminent,
                modifier = Modifier
                    .width(spec.cardWidth)
                    .heightIn(max = spec.maxCardHeight)
                    .semantics { testTag = "app_update_dialog_card" },
            ) {
                    val bodyLineHeight = if (spec.isPhone) 21.sp else 22.sp
                    val bulletDotSize = 5.dp
                    val bulletTopPadding = with(LocalDensity.current) {
                        ((bodyLineHeight.toDp() - bulletDotSize) / 2f).coerceAtLeast(4.dp)
                    }

                    val isCompactHeight = availableHeight < 480.dp
                    val notes = remoteVersion.releaseNotes.ifEmpty {
                        listOf(DEFAULT_RELEASE_NOTE_FALLBACK)
                    }

                    @Composable
                    fun HeaderBlock() {
                        AppUpdateIconBadge(size = if (spec.isPhone) 46.dp else 50.dp)
                        Spacer(modifier = Modifier.height(if (spec.isPhone) 14.dp else 16.dp))
                        Text(
                            text = "发现新版本",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = if (spec.isPhone) 20.sp else 22.sp,
                                lineHeight = if (spec.isPhone) 26.sp else 28.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = KcpTheme.colors.textPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFEAF6FF))
                                .border(1.dp, Color(0x99BEE3FF), RoundedCornerShape(999.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = remoteVersion.displayVersionName,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = if (spec.isPhone) 13.sp else 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = Color(0xFF0090E3),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    @Composable
                    fun NotesBox(
                        modifier: Modifier = Modifier,
                        scrollNotesInternally: Boolean,
                    ) {
                        Column(
                            modifier = modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color(0x99F1F8FF))
                                .border(1.dp, Color(0x88D5E9FA), RoundedCornerShape(18.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "本次更新",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = if (spec.isPhone) 13.sp else 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = Color(0xFF47627E),
                            )
                            Column(
                                modifier = if (scrollNotesInternally) {
                                    Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false)
                                        .verticalScroll(rememberScrollState())
                                } else {
                                    Modifier.fillMaxWidth()
                                },
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                notes.forEach { note ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = bulletTopPadding)
                                                .size(bulletDotSize)
                                                .clip(CircleShape)
                                                .background(Color(0xFF00A8FF)),
                                        )
                                        Text(
                                            text = note,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = if (spec.isPhone) 14.sp else 15.sp,
                                                lineHeight = bodyLineHeight,
                                            ),
                                            color = KcpTheme.colors.textPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(spec.contentPadding),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (spec.isPhone) 18.dp else 20.dp),
                    ) {
                        if (isCompactHeight) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState()),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                HeaderBlock()
                                Spacer(modifier = Modifier.height(if (spec.isPhone) 16.dp else 18.dp))
                                NotesBox(scrollNotesInternally = false)
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                HeaderBlock()
                            }
                            NotesBox(
                                modifier = Modifier.weight(1f, fill = false),
                                scrollNotesInternally = true,
                            )
                        }

                        KcpConfirmActionRow(
                            confirmLabel = "前往下载",
                            onConfirm = onDownload,
                            onDismiss = onDismiss,
                            dismissLabel = "稍后再说",
                        )
                    }
                }
            }
        }
    }

@Composable
private fun AppUpdateIconBadge(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val badgeFill = Brush.linearGradient(
        colors = listOf(Color(0xFF6CD2FF), Color(0xFF00A8FF)),
    )
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 6.dp,
                shape = CircleShape,
                ambientColor = Color(0x4500A8FF),
                spotColor = Color(0x4500A8FF),
            )
            .clip(CircleShape)
            .background(badgeFill)
            .border(1.dp, Color.White.copy(alpha = 0.72f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size * 0.50f)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = 2.2.dp.toPx()

            // Crisp upward update arrow
            drawLine(
                color = Color.White,
                start = Offset(w * 0.50f, h * 0.74f),
                end = Offset(w * 0.50f, h * 0.22f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            val chevron = Path().apply {
                moveTo(w * 0.26f, h * 0.44f)
                lineTo(w * 0.50f, h * 0.20f)
                lineTo(w * 0.74f, h * 0.44f)
            }
            drawPath(
                path = chevron,
                color = Color.White,
                style = Stroke(
                    width = stroke,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            // Subtle bottom bar grounding the upgrade glyph
            drawLine(
                color = Color.White.copy(alpha = 0.92f),
                start = Offset(w * 0.24f, h * 0.86f),
                end = Offset(w * 0.76f, h * 0.86f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
