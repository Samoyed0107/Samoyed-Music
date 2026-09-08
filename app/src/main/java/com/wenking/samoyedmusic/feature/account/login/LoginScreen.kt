package com.wenking.samoyedmusic.feature.account.login

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import kotlinx.coroutines.delay

private val LoginUiStateSaver = listSaver<LoginUiState, Any>(
    save = {
        listOf(
            it.mode.name,
            it.phone,
            it.verificationCode,
            it.requestCodeSecondsRemaining,
            it.qrStatus.name,
        )
    },
    restore = {
        LoginUiState(
            mode = LoginMode.valueOf(it[0] as String),
            phone = it[1] as String,
            verificationCode = it[2] as String,
            requestCodeSecondsRemaining = it[3] as Int,
            qrStatus = FakeQrStatus.valueOf(it[4] as String),
        )
    },
)

@Composable
fun LoginScreen(
    onBack: () -> Unit,
    onLoginSuccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var uiState by rememberSaveable(stateSaver = LoginUiStateSaver) {
        mutableStateOf(LoginUiState())
    }

    LaunchedEffect(uiState.requestCodeSecondsRemaining) {
        if (uiState.requestCodeSecondsRemaining > 0) {
            delay(1_000L)
            uiState = uiState.tickFakeCodeCountdown()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(loginBackground()),
    ) {
        val compactHeight = maxHeight < 720.dp
        LoginAmbientGlow(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(
                    horizontal = if (maxWidth < KcpDimensions.mediumWindowWidth) 72.dp else 112.dp,
                    vertical = if (compactHeight) KcpSpacing.md else KcpSpacing.xxl,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LoginBrand()
            Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl))
            LoginModeSelector(
                selectedMode = uiState.mode,
                onModeSelected = { uiState = uiState.selectMode(it) },
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl))
            LoginPanel(
                uiState = uiState,
                onStateChange = { uiState = it },
                onLoginSuccess = onLoginSuccess,
                compactHeight = compactHeight,
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxWidth(),
            )
            if (uiState.mode == LoginMode.Qr) {
                Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl))
                LoginAgreement()
            }
        }

        LoginBackButton(
            onBack = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(KcpSpacing.xl),
        )
    }
}

@Composable
private fun LoginAmbientGlow(modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth(.58f)
                .fillMaxHeight(.42f)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x4D9DDCFF), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .fillMaxWidth(.34f)
                .fillMaxHeight(.48f)
                .background(
                    Brush.radialGradient(
                        listOf(Color(0x337AC8FF), Color.Transparent),
                    ),
                ),
        )
    }
}

@Composable
private fun LoginBrand() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF2CB7F4), Color(0xFF3979F3)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "K",
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = LoginCopy.brand,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun LoginModeSelector(
    selectedMode: LoginMode,
    onModeSelected: (LoginMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = modifier.height(48.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
        ) {
            LoginMode.entries.forEach { mode ->
                val selected = selectedMode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(
                            if (selected) {
                                Brush.horizontalGradient(
                                    listOf(Color.White.copy(alpha = .96f), Color(0xFFDDF3FF)),
                                )
                            } else {
                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onModeSelected(mode) },
                        )
                        .semantics { stateDescription = if (selected) "已选择" else "未选择" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (selected) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginPanel(
    uiState: LoginUiState,
    onStateChange: (LoginUiState) -> Unit,
    onLoginSuccess: () -> Unit,
    compactHeight: Boolean,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(KcpRadii.xxl),
        modifier = modifier,
    ) {
        when (uiState.mode) {
            LoginMode.Qr -> QrLoginContent(
                uiState = uiState,
                onStateChange = onStateChange,
                onLoginSuccess = onLoginSuccess,
                compactHeight = compactHeight,
            )

            LoginMode.Phone -> PhoneLoginContent(
                uiState = uiState,
                onStateChange = onStateChange,
                onLoginSuccess = onLoginSuccess,
                compactHeight = compactHeight,
            )
        }
    }
}

@Composable
private fun QrLoginContent(
    uiState: LoginUiState,
    onStateChange: (LoginUiState) -> Unit,
    onLoginSuccess: () -> Unit,
    compactHeight: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = KcpSpacing.xxl,
                vertical = if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = LoginCopy.qrTitle,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.md else KcpSpacing.xl))
        FakeQrArtwork(
            expired = uiState.qrStatus == FakeQrStatus.Expired,
            modifier = Modifier.size(if (compactHeight) 190.dp else 230.dp),
        )
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        QrStatusRow(
            uiState = uiState,
            onStateChange = onStateChange,
            onLoginSuccess = onLoginSuccess,
        )
    }
}

@Composable
private fun QrStatusRow(
    uiState: LoginUiState,
    onStateChange: (LoginUiState) -> Unit,
    onLoginSuccess: () -> Unit,
) {
    val message = when (uiState.qrStatus) {
        FakeQrStatus.Waiting -> LoginCopy.qrWaiting
        FakeQrStatus.Confirming -> LoginCopy.qrConfirming
        FakeQrStatus.Expired -> LoginCopy.qrExpired
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    if (uiState.qrStatus == FakeQrStatus.Expired) Color(0xFFE0914D) else KcpTheme.colors.accent,
                    CircleShape,
                ),
        )
        Spacer(modifier = Modifier.width(KcpSpacing.xs))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Spacer(modifier = Modifier.width(KcpSpacing.xs))
        when (uiState.qrStatus) {
            FakeQrStatus.Waiting -> QrStatusAction(
                label = "模拟扫码",
                onClick = { onStateChange(uiState.markFakeQrScanned()) },
            )

            FakeQrStatus.Confirming -> {
                QrStatusAction(
                    label = "模拟确认登录",
                    onClick = onLoginSuccess,
                )
                QrStatusAction(
                    label = "模拟过期",
                    onClick = { onStateChange(uiState.expireFakeQr()) },
                    primary = false,
                )
            }

            FakeQrStatus.Expired -> QrStatusAction(
                label = "刷新二维码",
                onClick = { onStateChange(uiState.refreshFakeQr()) },
            )
        }
    }
}

@Composable
private fun QrStatusAction(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = true,
) {
    TextButton(onClick = onClick) {
        Text(
            text = label,
            color = if (primary) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun LoginAgreement() {
    Text(
        text = buildAnnotatedString {
            append(LoginCopy.agreementPrefix)
            append(" ")
            withStyle(SpanStyle(color = KcpTheme.colors.accent, fontWeight = FontWeight.Medium)) {
                append(LoginCopy.userAgreement)
            }
            append("  与  ")
            withStyle(SpanStyle(color = KcpTheme.colors.accent, fontWeight = FontWeight.Medium)) {
                append(LoginCopy.privacyPolicy)
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = KcpTheme.colors.textSecondary,
    )
}

@Composable
private fun LoginBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = CircleShape,
        modifier = modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onBack)
            .semantics {
                role = Role.Button
                contentDescription = "返回"
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            KcpIcon(
                graphic = KcpIconGraphic.Back,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

private fun loginBackground(): Brush = Brush.linearGradient(
    listOf(
        Color(0xFFF8FBFF),
        Color(0xFFF2F8FE),
        Color(0xFFEDF6FF),
    ),
)
