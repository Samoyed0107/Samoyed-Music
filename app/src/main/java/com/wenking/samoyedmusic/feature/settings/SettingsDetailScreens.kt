package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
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
        "本页用于说明设置与隐私相关信息；账号状态由已接入的认证流程管理，不在此页面执行账号写入。",
        "需要系统权限的能力会在真正使用时再说明用途；拒绝权限不会阻止基础浏览与本地导航。",
    ))
    SettingsDocumentId.Permissions -> SettingsDocument(id.title, listOf(
        "通知、媒体文件和其他系统权限仅应在对应能力实际启用时按需申请。",
        "当前版本的设置不会启动文件夹选择、后台传输或远程推送。",
    ))
    SettingsDocumentId.PersonalInformation -> SettingsDocument(id.title, listOf(
        "当前版本已接入账号认证状态，但本页不据此推断昵称、手机号、会员等尚未验证的资料字段。",
        "其他个人信息项目仅在能够由当前应用行为确认时列示；无法确认的内容不作推测。",
    ))
    SettingsDocumentId.ThirdPartySharing -> SettingsDocument(id.title, listOf(
        "第三方共享与 SDK 信息应以实际发布构建中启用的依赖和数据行为为准。",
        "本页不对尚未完成核实的共享对象、数据类型或用途作推测；发布前应按实际行为维护清单。",
    ))
    SettingsDocumentId.Version -> SettingsDocument(id.title, listOf(
        "Samoyed Music",
        "当前版本：$versionName",
        "可在“关于 → 检查更新”中检查新版本，发现新版本后将前往 GitHub Releases 下载，不提供应用内下载或自动安装。",
    ))
    SettingsDocumentId.Changelog -> SettingsDocument(id.title, listOf(
        "v$versionName · 首次发布",
        "Samoyed Music 正式推出首个版本。",
        "支持酷狗音乐与酷狗概念版双后端，提供第三方音乐搜索与播放体验。",
    ))
    SettingsDocumentId.ProjectSource -> SettingsDocument(id.title, listOf(
        "当前仓库未配置可验证的公开 GitHub 项目地址，因此这里不打开外部链接。",
        "项目拥有者配置合法公开地址后，可由同一入口使用系统浏览器打开。",
    ))
    SettingsDocumentId.Disclaimer -> SettingsDocument(id.title, listOf(
        "Samoyed Music 是独立开发的第三方音乐客户端项目，不属于酷狗音乐、酷狗概念版或其运营主体的官方应用，也未获得上述服务提供方的官方认可或背书。",
        "第三方服务",
        "本应用的部分功能需要连接第三方音乐服务，包括账号登录、音乐搜索、歌曲播放、歌词及音乐资料获取。这些服务的可用性、访问限制、音频质量和返回内容可能受到第三方接口调整、账号权限及网络环境影响。本项目不保证第三方服务始终可用。使用第三方服务时，应遵守相应服务条款及适用法律。",
        "音乐内容与版权",
        "通过本应用访问的歌曲、专辑、歌词、封面、视频及相关资料，其著作权、商标权和其他合法权益归相应权利人所有。本项目的开源授权仅适用于明确授权的程序代码及材料，不代表对第三方音乐内容、品牌标识或接口授予许可。",
        "软件提供与责任",
        "本应用按现状提供。开发者会尽合理努力改善稳定性与兼容性，但不保证所有设备、网络环境及第三方服务持续可用。如发现版权、商标或其他合法权益问题，可通过项目公开仓库提供的反馈渠道联系维护者。本声明不排除或限制适用法律规定不得排除或限制的责任。",
    ))
    SettingsDocumentId.SimplifiedPrivacy -> SettingsDocument(id.title, listOf(
        "账号认证与部分音乐能力可能使用网络服务；各能力只应声明当前代码与实际行为能够支持的用途。",
        "媒体存储、通知及其他系统能力在实际启用时应按对应实现说明用途并提供必要控制。",
    ))
}

@Composable
fun SettingsDocumentScreen(
    document: SettingsDocument,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSecondaryScaffold(document.title, onBack, modifier) {
        ComposePolishSurface(
            role = ComposePolishRole.SettingsGroup,
            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            ) {
                document.paragraphs.forEachIndexed { index, paragraph ->
                    val isHeading = (document.title == "更新日志" && index == 0) ||
                        (document.title == "免责声明" && paragraph in setOf("第三方服务", "音乐内容与版权", "软件提供与责任"))
                    Text(
                        text = paragraph,
                        style = if (isHeading) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                        color = if (isHeading) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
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
        ComposePolishSurface(
            role = ComposePolishRole.SettingsGroup,
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                if (authState is ProductionAuthState.LoggedIn) {
                    Text("酷狗账号已验证", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                    Text("账号 ID：${authState.context.accountIdentity.nativeUserId}", color = KcpTheme.colors.textSecondary)
                    Text("会员状态尚未接入；已支持的账号资料请在“我的”页面查看", color = KcpTheme.colors.textSecondary)
                    TextButton(onClick = onLogout) { Text("退出登录") }
                } else {
                    Text("尚未登录", style = MaterialTheme.typography.headlineSmall, color = KcpTheme.colors.textPrimary)
                    Text(
                        "当前没有经过验证的登录会话。登录后可查看已验证的账号身份。",
                        color = KcpTheme.colors.textSecondary,
                    )
                    Button(onClick = onLogin) { Text("登录") }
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
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        SettingsAmbientBackground(modifier = Modifier.fillMaxSize())
        KcpPage(
            compactHorizontalPadding = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else null,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(
                        top = if (isPhone) KcpSpacing.sm else KcpSpacing.md,
                        bottom = KcpSpacing.xl,
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isPhone) KcpSpacing.md else KcpSpacing.xl),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = KcpDimensions.minimumTouchTarget)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = "返回设置" }
                        .padding(horizontal = if (isPhone) KcpSpacing.xs else KcpSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                ) {
                    KcpIcon(KcpIconGraphic.Back, KcpTheme.colors.textPrimary, Modifier.size(22.dp))
                    Text(
                        text = title,
                        style = if (isPhone) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                content()
            }
        }
    }
}
