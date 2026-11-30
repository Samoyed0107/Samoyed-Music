package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.feature.account.session.LoginRequest

internal fun LazyListScope.loggedOutLibraryItems(
    musicEntries: List<MyMusicEntry>,
    capabilityAccess: (MyCapability) -> MyCapabilityAccess,
    isPhone: Boolean = false,
    onMusicEntryClick: (MyMusicEntry) -> Unit,
    onListeningRankClick: () -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
) {
    val sectionGap = if (isPhone) 14.dp else MyDensity.SectionGap
    item(key = "my-logged-out-identity") {
        AccountRecoveryIdentityHeader(
            access = capabilityAccess(MyCapability.Profile),
            onAction = onLoginRequested,
        )
    }
    item(key = "my-logged-out-music-heading") {
        Spacer(modifier = Modifier.height(sectionGap))
        MySectionHeading(title = "我的音乐", isPhone = isPhone)
        Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
    }
    item(key = "my-logged-out-music-entries") {
        MyMusicEntries(
            entries = musicEntries,
            onEntryClick = onMusicEntryClick,
            loggedOut = capabilityAccess(MyCapability.Profile) is MyCapabilityAccess.LoginRequired ||
                capabilityAccess(MyCapability.Profile) is MyCapabilityAccess.ReAuthRequired,
            recovering = capabilityAccess(MyCapability.Profile) == MyCapabilityAccess.ValidationPending ||
                capabilityAccess(MyCapability.Profile) is MyCapabilityAccess.TemporarilyUnavailable,
            isEntryEnabled = { entry ->
                val access = capabilityAccess(entry.capability())
                access == MyCapabilityAccess.Available || access.loginRequestOrNull() != null
            },
            detailLabel = { entry -> capabilityAccess(entry.capability()).presentationLabel() },
        )
    }
    item(key = "my-logged-out-listening-rank") {
        val access = capabilityAccess(MyCapability.ListeningRank)
        Spacer(modifier = Modifier.height(sectionGap))
        ListeningRankEntry(
            summary = ListeningRankSummary(
                title = "我的听歌排行",
                summary = access.presentationLabel() ?: "查看你的听歌记录",
            ),
            onClick = {
                access.loginRequestOrNull()?.let(onLoginRequested)
                    ?: if (access == MyCapabilityAccess.Available) onListeningRankClick() else Unit
            },
            enabled = access == MyCapabilityAccess.Available || access.loginRequestOrNull() != null,
            isPhone = isPhone,
        )
    }
    item(key = "my-logged-out-playlists-heading") {
        Spacer(modifier = Modifier.height(sectionGap))
        MySectionHeading(title = "我的歌单", isPhone = isPhone)
        Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
    }
    item(key = "my-logged-out-playlists") {
        AccountPlaylistsGate(
            access = capabilityAccess(MyCapability.SyncedPlaylists),
            onAction = onLoginRequested,
        )
    }
}

@Composable
private fun AccountRecoveryIdentityHeader(
    access: MyCapabilityAccess,
    onAction: (LoginRequest) -> Unit,
) {
    val request = access.loginRequestOrNull()
    val shortStatus = when (access) {
        is MyCapabilityAccess.LoginRequired -> "未登录"
        MyCapabilityAccess.ValidationPending -> "正在验证"
        is MyCapabilityAccess.ReAuthRequired -> "需要重新登录"
        is MyCapabilityAccess.TemporarilyUnavailable -> "暂时无法验证"
        MyCapabilityAccess.Available -> "已登录"
        MyCapabilityAccess.NotSupported -> "当前服务暂不支持"
        MyCapabilityAccess.Unavailable -> "暂不可用"
    }
    MyMilkyGlassCard(
        shape = RoundedCornerShape(20.dp),
        materialLevel = SoftMaterialLevel.MyBarModerate,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 74.dp),
        onClick = request?.let { { onAction(it) } },
        enabled = request != null,
        contentDescription = if (request != null) "登录酷狗账号，$shortStatus" else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LoggedOutAvatar()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "登录酷狗账号",
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = 17.sp,
                    lineHeight = 21.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = shortStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            if (request != null) {
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun LoggedOutAvatar() {
    Box(
        modifier = Modifier
            .size(MyDensity.IdentityAvatarSize)
            .clip(CircleShape)
            .background(KcpTheme.colors.accentSoft),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(34.dp)) {
            drawCircle(
                color = Color(0xFF86B9F4).copy(alpha = 0.62f),
                radius = size.minDimension * 0.22f,
                center = Offset(size.width * 0.5f, size.height * 0.30f),
            )
            drawRoundRect(
                color = Color(0xFF86B9F4).copy(alpha = 0.62f),
                topLeft = Offset(size.width * 0.18f, size.height * 0.56f),
                size = Size(size.width * 0.64f, size.height * 0.30f),
                cornerRadius = CornerRadius(size.width * 0.18f),
            )
        }
    }
}

@Composable
private fun LoginOutlineButton(
    label: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(KcpRadii.pill)
    val interactionSource = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = shape,
        level = SoftMaterialLevel.ControlPill,
        interactionSource = interactionSource,
        modifier = Modifier
            .height(48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = KcpSpacing.xl),
            style = MaterialTheme.typography.labelLarge,
            color = KcpTheme.colors.accent,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun AccountPlaylistsGate(
    access: MyCapabilityAccess,
    onAction: (LoginRequest) -> Unit,
) {
    val presentation = accountGatePresentation(access)
    MyMilkyGlassCard(
        shape = RoundedCornerShape(KcpRadii.xl),
        materialLevel = SoftMaterialLevel.MySectionSubtle,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.LoggedOutPlaylistGateHeight),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(MyDensity.LoggedOutPlaylistGateIconSize)
                    .clip(CircleShape)
                    .background(KcpTheme.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                PlaylistGateIcon()
            }
            Spacer(modifier = Modifier.size(KcpSpacing.sm))
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = presentation.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = presentation.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                val request = access.loginRequestOrNull()
                if (presentation.actionLabel != null && request != null) {
                    LoginOutlineButton(
                        label = presentation.actionLabel,
                        onClick = { onAction(request) },
                    )
                }
            }
        }
    }
}

private data class AccountGatePresentation(
    val title: String,
    val detail: String,
    val actionLabel: String?,
)

private fun accountGatePresentation(access: MyCapabilityAccess): AccountGatePresentation = when (access) {
    is MyCapabilityAccess.LoginRequired -> AccountGatePresentation(
        title = "登录酷狗账号",
        detail = "同步收藏、云盘和你的音乐数据",
        actionLabel = "立即登录",
    )
    MyCapabilityAccess.ValidationPending -> AccountGatePresentation(
        title = "正在验证账号",
        detail = "验证完成前不会使用本地凭据访问账号数据",
        actionLabel = null,
    )
    is MyCapabilityAccess.TemporarilyUnavailable -> AccountGatePresentation(
        title = "账号暂时无法验证",
        detail = if (access.retryRequest != null) {
            "网络恢复后会自动重试，也可以立即重试"
        } else {
            "当前操作暂时不可用，请稍后再试"
        },
        actionLabel = if (access.retryRequest != null) "重试" else null,
    )
    is MyCapabilityAccess.ReAuthRequired -> AccountGatePresentation(
        title = "需要重新登录",
        detail = "当前登录状态已失效，请重新验证账号",
        actionLabel = "重新登录",
    )
    MyCapabilityAccess.Available -> AccountGatePresentation(
        title = "账号已验证",
        detail = "账号功能可用",
        actionLabel = null,
    )
    MyCapabilityAccess.NotSupported -> AccountGatePresentation(
        title = "当前服务暂不支持",
        detail = "请切换到支持此账号功能的服务",
        actionLabel = null,
    )
    MyCapabilityAccess.Unavailable -> AccountGatePresentation(
        title = "账号功能暂不可用",
        detail = "请稍后重试",
        actionLabel = null,
    )
}

@Composable
private fun PlaylistGateIcon() {
    val tint = KcpTheme.colors.accent.copy(alpha = 0.62f)
    Canvas(modifier = Modifier.size(30.dp)) {
        val stroke = 2.dp.toPx()
        drawLine(
            color = tint,
            start = Offset(size.width * 0.28f, size.height * 0.25f),
            end = Offset(size.width * 0.78f, size.height * 0.25f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.28f, size.height * 0.43f),
            end = Offset(size.width * 0.68f, size.height * 0.43f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.28f, size.height * 0.25f),
            end = Offset(size.width * 0.28f, size.height * 0.72f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = tint,
            radius = size.width * 0.12f,
            center = Offset(size.width * 0.18f, size.height * 0.76f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = size.width * 0.12f,
            center = Offset(size.width * 0.66f, size.height * 0.66f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.78f, size.height * 0.25f),
            end = Offset(size.width * 0.78f, size.height * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
