package com.wenking.samoyedmusic.feature.account.login

import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Feature-local production login surface. It is intentionally not wired into KcpNavHost yet;
 * serial root convergence will replace the legacy Stage-1 LoginScreen owner later.
 */
@Composable
fun ProductionLoginScreen(
    owner: ProductionLoginStateOwner,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = owner.state
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.mode) {
        if (state.mode == LoginMode.Qr && owner.state.qrChallenge == null) {
            owner.createQrChallenge()
        }
    }

    LaunchedEffect(state.mode, state.qrChallenge?.key, state.qrStatus) {
        if (state.mode != LoginMode.Qr || state.qrChallenge == null) return@LaunchedEffect
        if (state.qrStatus !in setOf(QrChallengeStatus.Waiting, QrChallengeStatus.ScannedAwaitingConfirmation)) {
            return@LaunchedEffect
        }
        while (isActive) {
            delay(QR_POLL_INTERVAL_MS)
            owner.pollQrOnce()
            if (owner.state.qrStatus !in setOf(
                    QrChallengeStatus.Waiting,
                    QrChallengeStatus.ScannedAwaitingConfirmation,
                )
            ) {
                break
            }
        }
    }

    LaunchedEffect(state.providerResendAfterSeconds) {
        val remaining = state.providerResendAfterSeconds ?: return@LaunchedEffect
        if (remaining > 0) {
            delay(1_000L)
            owner.advanceProviderResendCountdown()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(KcpTheme.colors.background)
            .padding(KcpSpacing.xl),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 620.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
        ) {
            Text(
                text = LoginCopy.brand,
                style = MaterialTheme.typography.headlineMedium,
                color = KcpTheme.colors.textPrimary,
            )
            LoginModeButtons(state.mode, owner::selectMode)
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(KcpRadii.xxl),
                modifier = Modifier.fillMaxWidth(),
            ) {
                when (state.mode) {
                    LoginMode.Qr -> ProductionQrLoginContent(
                        state = state,
                        onRefresh = { scope.launch { owner.refreshQr() } },
                    )
                    LoginMode.Phone -> ProductionPhoneLoginContent(
                        state = state,
                        onPhoneChange = owner::updatePhone,
                        onVerificationCodeChange = owner::updateVerificationCode,
                        onRequestCode = { scope.launch { owner.sendSmsCode() } },
                        onSubmit = { scope.launch { owner.submitSmsLogin() } },
                    )
                }
            }
            state.error?.let { error ->
                Text(
                    text = error.userFacingLoginMessage(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedButton(onClick = onBack) { Text("返回") }
        }
    }
}

@Composable
private fun LoginModeButtons(
    mode: LoginMode,
    onModeSelected: (LoginMode) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        LoginMode.entries.forEach { candidate ->
            if (candidate == mode) {
                Button(onClick = { onModeSelected(candidate) }) { Text(candidate.label) }
            } else {
                OutlinedButton(onClick = { onModeSelected(candidate) }) { Text(candidate.label) }
            }
        }
    }
}

@Composable
private fun ProductionQrLoginContent(
    state: ProductionLoginUiState,
    onRefresh: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(KcpSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Text(LoginCopy.qrTitle, style = MaterialTheme.typography.titleLarge)
        val artworkModel = state.qrChallenge?.qrPayload?.let(::providerQrArtworkModel)
        if (artworkModel != null) {
            AsyncImage(
                model = artworkModel,
                contentDescription = "酷狗登录二维码",
                modifier = Modifier
                    .size(230.dp)
                    .background(Color.White, RoundedCornerShape(KcpRadii.lg))
                    .padding(KcpSpacing.sm),
            )
        } else if (state.qrChallenge == null && state.error == null) {
            CircularProgressIndicator(modifier = Modifier.size(40.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(230.dp)
                    .background(Color.White, RoundedCornerShape(KcpRadii.lg)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "服务端未返回可显示的二维码图像",
                    modifier = Modifier.padding(KcpSpacing.lg),
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
        Text(state.qrStatusText, color = KcpTheme.colors.textSecondary)
        if (state.canRefreshQr) {
            Button(onClick = onRefresh) { Text("刷新二维码") }
        }
    }
}

@Composable
private fun ProductionPhoneLoginContent(
    state: ProductionLoginUiState,
    onPhoneChange: (String) -> Unit,
    onVerificationCodeChange: (String) -> Unit,
    onRequestCode: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(KcpSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Text(LoginCopy.phoneTitle, style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = state.phone,
            onValueChange = onPhoneChange,
            label = { Text("+86 ${LoginCopy.phonePlaceholder}") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.verificationCode,
            onValueChange = onVerificationCodeChange,
            label = { Text(LoginCopy.verificationPlaceholder) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            OutlinedButton(
                enabled = state.canRequestSmsCode,
                onClick = onRequestCode,
                modifier = Modifier.weight(1f),
            ) {
                val label = when (val send = state.smsSendState) {
                    SmsSendUiState.Sending -> "正在获取…"
                    is SmsSendUiState.Sent -> send.resendAfterSeconds
                        ?.takeIf { it > 0 }
                        ?.let { "服务商提示 ${it}s 后可重试" }
                        ?: LoginCopy.requestCode
                    else -> LoginCopy.requestCode
                }
                Text(label)
            }
            Button(
                enabled = state.canSubmitSmsLogin,
                onClick = onSubmit,
                modifier = Modifier.weight(1f),
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Spacer(Modifier.height(0.dp))
                } else {
                    Text(LoginCopy.login)
                }
            }
        }
    }
}

internal fun providerQrArtworkModel(payload: String): Any? {
    val trimmed = payload.trim()
    if (trimmed.startsWith("https://")) return trimmed
    if (!trimmed.startsWith("data:image/")) return null
    val comma = trimmed.indexOf(',')
    if (comma <= 0 || !trimmed.substring(0, comma).contains(";base64", ignoreCase = true)) return null
    return runCatching { Base64.decode(trimmed.substring(comma + 1), Base64.DEFAULT) }.getOrNull()
}

private const val QR_POLL_INTERVAL_MS = 2_000L
