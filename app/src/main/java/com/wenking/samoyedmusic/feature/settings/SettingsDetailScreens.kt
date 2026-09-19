package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState

enum class SettingsDocumentId(val routeId: String, val title: String) {
    Privacy("privacy-settings", "隐私设置"),
    Permissions("permissions", "应用权限说明"),
    PersonalInformation("personal-information", "个人信息收集清单"),
    ThirdPartySharing("third-party-sharing", "第三方共享及 SDK 清单"),
    Version("version", "版本信息"),
    Changelog("changelog", "更新日志"),
    ProjectSource("project-source", "项目源码（GitHub）"),
    Disclaimer("disclaimer", "免责声明"),
    SimplifiedPrivacy("simplified-privacy", "简版隐私说明"),
    ;

    companion object {
        fun fromRouteId(routeId: String?): SettingsDocumentId? = entries.firstOrNull { it.routeId == routeId }
    }
}

fun SettingsControl.documentIdOrNull(): SettingsDocumentId? = when (this) {
    SettingsControl.PrivacySettings -> SettingsDocumentId.Privacy
    SettingsControl.PermissionExplanation -> SettingsDocumentId.Permissions
    SettingsControl.PersonalInformationCollection -> SettingsDocumentId.PersonalInformation
    SettingsControl.ThirdPartySdkSharing -> SettingsDocumentId.ThirdPartySharing
    SettingsControl.VersionInformation -> SettingsDocumentId.Version
    SettingsControl.Changelog -> SettingsDocumentId.Changelog
    SettingsControl.ProjectSource -> SettingsDocumentId.ProjectSource
    SettingsControl.Disclaimer -> SettingsDocumentId.Disclaimer
    SettingsControl.SimplifiedPrivacy -> SettingsDocumentId.SimplifiedPrivacy
    else -> null
}

data class SettingsDocument(val title: String, val paragraphs: List<String>)

fun settingsDocument(id: SettingsDocumentId, versionName: String): SettingsDocument = when (id) {
    SettingsDocumentId.Privacy -> SettingsDocument(id.title, listOf(
        "本概念版优先使用应用内状态展示核心音乐体验，不在此页面执行远程账号写入。",
        "需要系统权限的能力会在真正使用时再说明用途；拒绝权限不会阻止基础浏览与本地导航。",
    ))
    SettingsDocumentId.Permissions -> SettingsDocument(id.title, listOf(
        "通知、媒体文件和其他系统权限仅应在对应能力实际启用时按需申请。",
        "当前版本的设置不会启动文件夹选择、后台传输或远程推送。",
    ))
    SettingsDocumentId.PersonalInformation -> SettingsDocument(id.title, listOf(
        "当前版本没有接入真实账号资料、消息后台或云端同步。",
        "界面中的账号与消息示例会以“演示数据”或“演示内容”标明。",
    ))
    SettingsDocumentId.ThirdPartySharing -> SettingsDocument(id.title, listOf(
        "当前项目未配置需要在此清单中声明的业务型第三方共享或 SDK 数据交换。",
        "后续若接入真实服务，应在发布前根据实际依赖更新此清单。",
    ))
    SettingsDocumentId.Version -> SettingsDocument(id.title, listOf(
        "Samoyed Music",
        "当前版本：$versionName",
        "本页只展示构建版本信息，不提供检查更新或应用内更新。",
    ))
    SettingsDocumentId.Changelog -> SettingsDocument(id.title, listOf(
        "版本 $versionName",
        "完成 Pad 核心发现、个人音乐库、播放器与 Stage-1 设置体验的概念验证。",
        "更新日志仅作版本说明；当前版本不联网检查更新。",
    ))
    SettingsDocumentId.ProjectSource -> SettingsDocument(id.title, listOf(
        "当前仓库未配置可验证的公开 GitHub 项目地址，因此这里不打开外部链接。",
        "项目拥有者配置合法公开地址后，可由同一入口使用系统浏览器打开。",
    ))
    SettingsDocumentId.Disclaimer -> SettingsDocument(id.title, listOf(
        "本应用是用于产品与交互验证的概念项目，不代表酷狗音乐官方客户端。",
        "界面中的演示内容不构成真实账号、会员、版权或服务承诺。",
    ))
    SettingsDocumentId.SimplifiedPrivacy -> SettingsDocument(id.title, listOf(
        "当前版本不接入真实消息、云盘或账号后台。界面状态主要保存在本机运行期间。",
        "若未来启用网络、媒体存储或通知能力，应在使用前说明数据用途并提供相应控制。",
    ))
}

@Composable
fun SettingsDocumentScreen(
    document: SettingsDocument,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSecondaryScaffold(document.title, onBack, modifier) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xxl),
            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            ) {
                document.paragraphs.forEachIndexed { index, paragraph ->
                    Text(
                        text = paragraph,
                        style = if (index == 0) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                        color = if (index == 0) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
fun AccountBindingScreen(
    authState: ProductionAuthState,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSecondaryScaffold("账号和绑定设置", onBack, modifier) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xxl),
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                when (authState) {
                    ProductionAuthState.LoggedOut -> {
                        Text("尚未登录", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("登录后可查看已验证的账号身份。",
                            color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("登录") }
                    }
                    is ProductionAuthState.Restoring -> {
                        Text("正在恢复账号状态", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("正在读取本机保存的加密登录凭据。", color = KcpTheme.colors.textSecondary)
                    }
                    is ProductionAuthState.Validating -> {
                        Text("正在验证账号状态", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("尚未完成安全验证前不会视为已登录。", color = KcpTheme.colors.textSecondary)
                    }
                    is ProductionAuthState.LoggedIn -> {
                        Text("酷狗账号已验证", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("账号 ID：${authState.context.accountIdentity.nativeUserId}", color = KcpTheme.colors.textSecondary)
                        Text("昵称、手机号、等级、会员状态尚未接入", color = KcpTheme.colors.textSecondary)
                        TextButton(onClick = onLogout) { Text("退出登录") }
                    }
                    is ProductionAuthState.ReAuthRequired -> {
                        Text("需要重新登录", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        authState.accountIdentity?.let { identity ->
                            Text("账号 ID：${identity.nativeUserId}", color = KcpTheme.colors.textSecondary)
                        }
                        Text("已保存凭据不能作为已登录证明。", color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("重新登录") }
                    }
                    is ProductionAuthState.RiskVerificationRequired -> {
                        Text("需要服务商风险验证", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("完成酷狗侧风险验证后再继续登录。", color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("返回登录") }
                    }
                    is ProductionAuthState.DeviceValidationRequired -> {
                        Text("需要设备验证", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("当前会话尚未通过服务商设备验证。", color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("返回登录") }
                    }
                    is ProductionAuthState.ValidationUnavailable -> {
                        Text("暂时无法验证账号", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("当前不会将本机凭据视为已登录状态。", color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("重新登录") }
                    }
                    is ProductionAuthState.Error -> {
                        Text("登录状态不可用", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                        Text("请重新进入登录流程。", color = KcpTheme.colors.textSecondary)
                        Button(onClick = onLogin) { Text("登录") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsSecondaryScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    KcpPage(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = KcpSpacing.md),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
        ) {
            Row(
                modifier = Modifier.heightIn(min = KcpDimensions.minimumTouchTarget)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = "返回设置" }
                    .padding(horizontal = KcpSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                KcpIcon(KcpIconGraphic.Back, KcpTheme.colors.textPrimary, Modifier.size(22.dp))
                Text(title, style = MaterialTheme.typography.headlineMedium,
                    color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}
