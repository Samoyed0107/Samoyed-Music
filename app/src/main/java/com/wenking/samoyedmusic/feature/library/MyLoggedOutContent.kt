package com.wenking.samoyedmusic.feature.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest

internal fun LazyListScope.loggedOutLibraryItems(
    musicEntries: List<MyMusicEntry>,
    onMusicEntryClick: (MyMusicEntry) -> Unit,
    onListeningRankClick: () -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
) {
    item(key = "my-logged-out-identity") {
        LoggedOutIdentityHeader(
            onLoginClick = { onLoginRequested(accountOverviewLoginRequest()) },
        )
    }
    item(key = "my-logged-out-music-heading") {
        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
        MySectionHeading(title = "我的音乐")
        Spacer(modifier = Modifier.height(MyDensity.HeadingToContentGap))
    }
    item(key = "my-logged-out-music-entries") {
        MyMusicEntries(
            entries = musicEntries,
            onEntryClick = onMusicEntryClick,
            loggedOut = true,
        )
    }
    item(key = "my-logged-out-listening-rank") {
        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
        ListeningRankEntry(
            summary = ListeningRankSummary(
                title = "我的听歌排行",
                summary = "登录后查看你的听歌记录",
            ),
            onClick = onListeningRankClick,
        )
    }
    item(key = "my-logged-out-playlists-heading") {
        Spacer(modifier = Modifier.height(MyDensity.SectionGap))
        MySectionHeading(title = "我的歌单")
        Spacer(modifier = Modifier.height(MyDensity.PlaylistHeadingToContentGap))
    }
    item(key = "my-logged-out-playlists") {
        LoggedOutPlaylistsGate(
            onLoginClick = {
                val access = resolveMyCapability(
                    sessionState = AccountSessionState.LoggedOut,
                    capability = MyCapability.SyncedPlaylists,
                )
                if (access is MyCapabilityAccess.LoginRequired) {
                    onLoginRequested(access.request)
                }
            },
        )
    }
}

@Composable
private fun LoggedOutIdentityHeader(onLoginClick: () -> Unit) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MyDensity.LoggedOutIdentityHeight),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            LoggedOutAvatar()
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            ) {
                Text(
                    text = "登录酷狗账号",
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "同步收藏、云盘和你的音乐数据",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            LoginOutlineButton(
                label = "立即登录",
                onClick = onLoginClick,
            )
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = KcpTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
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
    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(shape)
            .border(1.dp, KcpTheme.colors.accent.copy(alpha = 0.24f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.xl),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = KcpTheme.colors.accent,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun LoggedOutPlaylistsGate(onLoginClick: () -> Unit) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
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
                    text = "登录后查看和同步你的歌单",
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "登录后可查看、管理并同步你的歌单",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                LoginOutlineButton(
                    label = "去登录",
                    onClick = onLoginClick,
                )
            }
        }
    }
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
