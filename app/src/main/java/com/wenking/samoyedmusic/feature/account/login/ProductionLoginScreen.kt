package com.wenking.samoyedmusic.feature.account.login

import android.util.Base64
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.QrChallengeStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Production login surface backed only by the root-owned ProductionAuthController authority.
 */
@Composable
fun ProductionLoginScreen(
    owner: ProductionLoginStateOwner,
    authState: ProductionAuthState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = owner.state
    val scope = rememberCoroutineScope()

    DisposableEffect(owner) {
        onDispose { owner.deactivate() }
    }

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

    LaunchedEffect(state.mode, state.smsSendState) {
        if (state.mode != LoginMode.Phone) return@LaunchedEffect
        while (isActive) {
            val sent = owner.state.smsSendState as? SmsSendUiState.Sent ?: break
            if ((sent.resendAfterSeconds ?: 0) <= 0) break
            delay(SMS_COOLDOWN_TICK_MS)
            owner.refreshSmsCooldown()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(KcpTheme.colors.background)
            .imePadding()
            .padding(KcpSpacing.xl),
    ) {
        val loginScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .verticalScroll(loginScrollState)
                .heightIn(min = maxHeight),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
        ) {
            Text(
                text = LoginCopy.brand,
                style = MaterialTheme.typography.headlineMedium,
                color = KcpTheme.colors.textPrimary,
            )
            LoginModeButtons(
                mode = state.mode,
                phoneLoginEnabled = owner.phoneLoginEnabled,
                onModeSelected = owner::selectMode,
            )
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
                        onPhoneChanged = owner::updatePhone,
                        onCodeChanged = owner::updateVerificationCode,
                        onRequestCode = { scope.launch { owner.sendSmsCode() } },
                        onLogin = { scope.launch { owner.submitSmsLogin() } },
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
            productionAuthStatusMessage(authState)?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            OutlinedButton(onClick = onBack) { Text("返回") }
        }
    }
}

@Composable
private fun LoginModeButtons(
    mode: LoginMode,
    phoneLoginEnabled: Boolean,
    onModeSelected: (LoginMode) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        LoginMode.entries.forEach { candidate ->
            val enabled = candidate == LoginMode.Qr || phoneLoginEnabled
            if (candidate == mode) {
                Button(
                    enabled = enabled,
                    onClick = { onModeSelected(candidate) },
                ) { Text(candidate.label) }
            } else {
                OutlinedButton(
                    enabled = enabled,
                    onClick = { onModeSelected(candidate) },
                ) { Text(candidate.label) }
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
    onPhoneChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onRequestCode: () -> Unit,
    onLogin: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val phoneBringIntoViewRequester = remember { BringIntoViewRequester() }
    val codeBringIntoViewRequester = remember { BringIntoViewRequester() }

    Column(
        modifier = Modifier.fillMaxWidth().padding(KcpSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Text(LoginCopy.phoneTitle, style = MaterialTheme.typography.titleLarge)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            Text("+86", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = state.phone,
                onValueChange = onPhoneChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(phoneBringIntoViewRequester)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            scope.launch {
                                delay(IME_BRING_INTO_VIEW_DELAY_MS)
                                phoneBringIntoViewRequester.bringIntoView()
                            }
                        }
                    },
                singleLine = true,
                label = { Text("手机号") },
                placeholder = { Text("11 位手机号") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Phone,
                    imeAction = ImeAction.Next,
                ),
                enabled = state.smsSendState !is SmsSendUiState.Sending && !state.submitting,
            )
        }
        OutlinedTextField(
            value = state.verificationCode,
            onValueChange = onCodeChanged,
            modifier = Modifier
                .fillMaxWidth()
                .bringIntoViewRequester(codeBringIntoViewRequester)
                .onFocusChanged { focusState ->
                    if (focusState.isFocused) {
                        scope.launch {
                            delay(IME_BRING_INTO_VIEW_DELAY_MS)
                            codeBringIntoViewRequester.bringIntoView()
                        }
                    }
                },
            singleLine = true,
            label = { Text("验证码") },
            placeholder = { Text("6 位验证码") },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done,
            ),
            enabled = !state.submitting,
        )
        val sent = state.smsSendState as? SmsSendUiState.Sent
        val requestLabel = when {
            state.smsSendState is SmsSendUiState.Sending -> "正在发送…"
            (sent?.resendAfterSeconds ?: 0) > 0 -> "${sent?.resendAfterSeconds} 秒后可重发"
            else -> "获取验证码"
        }
        OutlinedButton(
            onClick = onRequestCode,
            enabled = state.canRequestSmsCode,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(requestLabel) }
        when (state.smsSendState) {
            SmsSendUiState.Idle -> Unit
            SmsSendUiState.Sending -> Text("正在向服务商请求验证码…", color = KcpTheme.colors.textSecondary)
            is SmsSendUiState.Sent -> Text(
                "验证码请求已被服务商接受，请查看短信后输入验证码。",
                color = KcpTheme.colors.textSecondary,
            )
            is SmsSendUiState.Failed -> Unit
        }
        Button(
            onClick = onLogin,
            enabled = state.canSubmitSmsLogin,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (state.submitting) "正在登录…" else "登录")
        }
    }
}

internal fun productionAuthStatusMessage(state: ProductionAuthState): String? = when (state) {
    ProductionAuthState.LoggedOut -> null
    is ProductionAuthState.Restoring -> "正在恢复已保存的账号状态…"
    is ProductionAuthState.Validating -> "正在安全验证已保存的账号状态…"
    is ProductionAuthState.LoggedIn -> "登录成功"
    is ProductionAuthState.ValidationUnavailable -> "暂时无法验证已保存的登录状态，请稍后重试"
    is ProductionAuthState.ReAuthRequired -> state.error.userFacingLoginMessage()
    is ProductionAuthState.RiskVerificationRequired -> state.error.userFacingLoginMessage()
    is ProductionAuthState.DeviceValidationRequired -> state.error.userFacingLoginMessage()
    is ProductionAuthState.Error -> state.error.userFacingLoginMessage()
}

internal fun providerQrArtworkModel(payload: String): Any? {
    val trimmed = payload.trim()
    if (trimmed.startsWith(LITE_QR_PAYLOAD_PREFIX)) return renderQrBitmap(trimmed)
    if (trimmed.startsWith("https://")) return trimmed
    if (!trimmed.startsWith("data:image/")) return null
    val comma = trimmed.indexOf(',')
    if (comma <= 0 || !trimmed.substring(0, comma).contains(";base64", ignoreCase = true)) return null
    return runCatching { Base64.decode(trimmed.substring(comma + 1), Base64.DEFAULT) }.getOrNull()
}

private fun renderQrBitmap(payload: String): Bitmap? = runCatching {
    val matrix = MultiFormatWriter().encode(
        payload,
        BarcodeFormat.QR_CODE,
        QR_BITMAP_SIZE,
        QR_BITMAP_SIZE,
        mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
        ),
    )
    val pixels = IntArray(QR_BITMAP_SIZE * QR_BITMAP_SIZE)
    for (y in 0 until QR_BITMAP_SIZE) {
        for (x in 0 until QR_BITMAP_SIZE) {
            pixels[y * QR_BITMAP_SIZE + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    Bitmap.createBitmap(pixels, QR_BITMAP_SIZE, QR_BITMAP_SIZE, Bitmap.Config.ARGB_8888)
}.getOrNull()

private const val QR_POLL_INTERVAL_MS = 2_000L
private const val SMS_COOLDOWN_TICK_MS = 1_000L
private const val IME_BRING_INTO_VIEW_DELAY_MS = 250L
private const val QR_BITMAP_SIZE = 720
private const val LITE_QR_PAYLOAD_PREFIX = "https://h5.kugou.com/apps/loginQRCode/html/index.html?"
