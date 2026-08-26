package com.kugouconcept.pad.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpIcon
import com.kugouconcept.pad.core.design.KcpIconGraphic
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme

@Composable
fun SearchPlaceholderScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = KcpSpacing.xl),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(KcpRadii.pill))
                    .heightIn(min = KcpDimensions.minimumTouchTarget)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics {
                        role = Role.Button
                        contentDescription = "返回发现"
                    }
                    .padding(horizontal = KcpSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.Back,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = "返回",
                    style = MaterialTheme.typography.labelLarge,
                    color = KcpTheme.colors.textPrimary,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .align(Alignment.CenterHorizontally),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFFD9F2FF),
                                    Color(0xFFE7E4FF),
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    KcpIcon(
                        graphic = KcpIconGraphic.Search,
                        tint = KcpTheme.colors.accent,
                        modifier = Modifier.size(36.dp),
                    )
                }

                Spacer(modifier = Modifier.height(KcpSpacing.xl))

                Text(
                    text = "搜索",
                    style = MaterialTheme.typography.headlineMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xs))
                Text(
                    text = "临时页面 · Search Initial 将在后续任务实现",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xl))
                KcpGlassSurface(
                    level = GlassLevel.Level1,
                    shape = RoundedCornerShape(KcpRadii.pill),
                    modifier = Modifier.widthIn(max = 420.dp),
                ) {
                    Text(
                        text = "此占位仅用于验证路由、返回栈与全局 Mini Player。",
                        modifier = Modifier.padding(
                            horizontal = KcpSpacing.xl,
                            vertical = KcpSpacing.md,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
