package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox

/** Explicitly distinguish destination loading, empty, error, availability, and unsupported states. */
enum class SecondaryPlaceholderRole {
    Existing,
    Loading,
    Empty,
    Error,
    Unavailable,
    Unsupported,
    LoggedOut,
}

@Composable
fun MySecondaryPlaceholderScreen(
    title: String,
    message: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    presentationRole: SecondaryPlaceholderRole = SecondaryPlaceholderRole.Existing,
) {
    val roleBadgeText = when (presentationRole) {
        SecondaryPlaceholderRole.Loading -> "正在加载"
        SecondaryPlaceholderRole.Empty -> "暂无内容"
        SecondaryPlaceholderRole.Error -> "加载失败"
        SecondaryPlaceholderRole.Unavailable -> "暂不可访问"
        SecondaryPlaceholderRole.Unsupported -> "暂未开放"
        SecondaryPlaceholderRole.LoggedOut -> "需要登录"
        SecondaryPlaceholderRole.Existing -> null
    }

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
                        contentDescription = "返回我的"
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

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = LocalMiniPlayerClearance.current),
                contentAlignment = Alignment.Center,
            ) {
                SoftRaisedBox(
                    shape = RoundedCornerShape(32.dp),
                    level = SoftMaterialLevel.MyBarModerate,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .widthIn(max = 520.dp)
                        .fillMaxWidth(0.92f)
                        .padding(horizontal = 16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SoftRaisedBox(
                            shape = CircleShape,
                            level = SoftMaterialLevel.ControlCircle,
                            modifier = Modifier.size(84.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_brand_foreground),
                                contentDescription = null,
                                modifier = Modifier.size(62.dp),
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        if (roleBadgeText != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x1400A8FF))
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = roleBadgeText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = KcpTheme.colors.accent,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )

                        if (actionLabel != null && onAction != null) {
                            Spacer(modifier = Modifier.height(20.dp))
                            SoftRaisedBox(
                                shape = RoundedCornerShape(999.dp),
                                level = SoftMaterialLevel.ControlPill,
                                modifier = Modifier
                                    .widthIn(min = 140.dp, max = 360.dp)
                                    .heightIn(min = 46.dp)
                                    .clickable(role = Role.Button, onClick = onAction)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = actionLabel
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = actionLabel,
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = KcpTheme.colors.accent,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else if (
                            presentationRole == SecondaryPlaceholderRole.Unsupported ||
                            presentationRole == SecondaryPlaceholderRole.Existing
                        ) {
                            Spacer(modifier = Modifier.height(20.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x0F64748B))
                                    .padding(horizontal = 20.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = "该页面暂未开放。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = KcpTheme.colors.textSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
