package com.kugouconcept.pad.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.feature.account.session.AccountSessionState

data class Stage1Message(
    val id: String,
    val title: String,
    val summary: String,
    val body: String,
    val timeLabel: String,
    val isRead: Boolean = false,
)

private val defaultMessages = listOf(
    Stage1Message(
        id = "welcome",
        title = "欢迎使用酷狗概念版",
        summary = "Pad 音乐体验已经准备好。",
        body = "欢迎体验酷狗概念版。这里展示的是用于验证消息列表与详情交互的演示内容，不代表真实服务器消息。",
        timeLabel = "今天 10:24",
    ),
    Stage1Message(
        id = "service-note",
        title = "音乐服务状态提示",
        summary = "部分在线能力将在后续版本接入。",
        body = "当前版本聚焦本地可验证的界面与状态。真实账号消息、远程同步和推送服务尚未接入。",
        timeLabel = "昨天 18:40",
        isRead = true,
    ),
)

@Stable
class Stage1MessageCenterState {
    var messages: List<Stage1Message> by mutableStateOf(defaultMessages)
        private set

    fun message(id: String?): Stage1Message? = messages.firstOrNull { it.id == id }

    fun markRead(id: String) {
        messages = messages.map { message ->
            if (message.id == id) message.copy(isRead = true) else message
        }
    }

    fun clearDemoContent() {
        messages = emptyList()
    }

    fun restoreDemoContent() {
        messages = defaultMessages
    }
}

@androidx.compose.runtime.Composable
fun MessageCenterScreen(
    sessionState: AccountSessionState,
    state: Stage1MessageCenterState,
    onMessageClick: (String) -> Unit,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSecondaryScaffold("消息中心", onBack, modifier) {
        when {
            sessionState == AccountSessionState.LoggedOut -> MessageLoggedOut(onLogin)
            state.messages.isEmpty() -> MessageEmpty(state::restoreDemoContent)
            else -> MessageList(
                messages = state.messages,
                onMessageClick = onMessageClick,
                onClear = state::clearDemoContent,
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun MessageList(
    messages: List<Stage1Message>,
    onMessageClick: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
        Row(
            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("演示内容", modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, color = KcpTheme.colors.accent)
            TextButton(onClick = onClear) { Text("清空演示内容") }
        }
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xxl),
            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
        ) {
            Column {
                messages.forEachIndexed { index, message ->
                    MessageRow(message = message, onClick = { onMessageClick(message.id) })
                    if (index != messages.lastIndex) HorizontalDivider(color = KcpTheme.colors.divider)
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun MessageRow(message: Stage1Message, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "查看消息：${message.title}" }
            .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        if (!message.isRead) {
            Text("●", modifier = Modifier.padding(top = 2.dp), color = KcpTheme.colors.accent)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
            Text(message.title, style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.SemiBold)
            Text(message.summary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = KcpTheme.colors.textSecondary)
        }
        Text(message.timeLabel, style = MaterialTheme.typography.labelMedium,
            color = KcpTheme.colors.textSecondary)
    }
}

@androidx.compose.runtime.Composable
private fun MessageLoggedOut(onLogin: () -> Unit) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xxl),
        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(KcpSpacing.xl), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
            Text("登录后查看消息", style = MaterialTheme.typography.headlineSmall,
                color = KcpTheme.colors.textPrimary)
            Text("消息中心属于账号内容。登录前不会展示演示账号消息。",
                color = KcpTheme.colors.textSecondary)
            Button(onClick = onLogin) { Text("登录") }
        }
    }
}

@androidx.compose.runtime.Composable
private fun MessageEmpty(onRestore: () -> Unit) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xxl),
        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(KcpSpacing.xl), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
            Text("暂无消息", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
            Text("当前没有可展示的消息。", color = KcpTheme.colors.textSecondary)
            TextButton(onClick = onRestore) { Text("恢复演示内容") }
        }
    }
}

@androidx.compose.runtime.Composable
fun MessageDetailScreen(
    message: Stage1Message?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSecondaryScaffold("消息详情", onBack, modifier) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xxl),
            modifier = Modifier.widthIn(max = 820.dp).fillMaxWidth(),
        ) {
            Column(Modifier.padding(KcpSpacing.xl), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
                if (message == null) {
                    Text("消息不存在", style = MaterialTheme.typography.headlineSmall,
                        color = KcpTheme.colors.textPrimary)
                    Text("该演示消息已被清除或无法访问。", color = KcpTheme.colors.textSecondary)
                } else {
                    Text(message.title, style = MaterialTheme.typography.headlineSmall,
                        color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text(message.timeLabel, color = KcpTheme.colors.textSecondary)
                    Text(message.body, style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textPrimary)
                    Text("演示内容", style = MaterialTheme.typography.labelLarge,
                        color = KcpTheme.colors.accent)
                }
            }
        }
    }
}
