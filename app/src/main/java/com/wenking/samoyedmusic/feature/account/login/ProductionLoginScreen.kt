package com.wenking.samoyedmusic.feature.account.login

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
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
 * High-fidelity Pad implementation matching Wave 3 design authority (2560x1600 reference).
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
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFF7FAFE),
                        Color(0xFFE0F0FD),
                    ),
                ),
            )
            .imePadding(),
    ) {
        val loginScrollState = rememberScrollState()

        // Layered blue glow (Figma 269:1630 Ambient_Spatial_Glow, 1300x1000 native px)
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(width = 650.dp, height = 500.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0x2400A3FF),
                            Color(0x0C00A3FF),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        // Navigation Header: one authentic circular back button (Figma 269:1631)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            BackButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        }

        // Main auth shell column
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .verticalScroll(loginScrollState)
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Brand Identity: Samoyed Music logo mark + wordmark (Figma 269:1639)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(bottom = 24.dp),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_brand_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = LoginCopy.brand,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 22.sp,
                        color = Color(0xFF1D2129),
                    ),
                )
            }

            // Segmented Control: Tab selector (Figma 269:1645)
            LoginModeButtons(
                mode = state.mode,
                phoneLoginEnabled = owner.phoneLoginEnabled,
                onModeSelected = owner::selectMode,
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Shared Auth Surface: Translucent glass panel (Figma 269:1650, 940x922 native px)
            Box(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(0.92f)
                    .shadow(
                        elevation = 20.dp,
                        shape = RoundedCornerShape(28.dp),
                        ambientColor = Color(0x14008CFF),
                        spotColor = Color(0x0A0F2447),
                    )
                    .background(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color(0xDBFFFFFF),
                                Color(0xB8F0F6FF),
                            ),
                        ),
                        shape = RoundedCornerShape(28.dp),
                    )
                    .border(
                        width = 1.5.dp,
                        color = Color(0xF2FFFFFF),
                        shape = RoundedCornerShape(28.dp),
                    )
                    .padding(horizontal = 28.dp, vertical = 32.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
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

                    state.error?.let { error ->
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = error.userFacingLoginMessage(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    productionAuthStatusMessage(authState)?.let { message ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF66778B),
                        )
                    }
                }
            }

            // Agreement Footer (Figma 269:1660)
            Spacer(modifier = Modifier.height(24.dp))
            AgreementFooter()
        }
    }
}

@Composable
private fun BackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .shadow(
                elevation = 4.dp,
                shape = CircleShape,
                ambientColor = Color(0x0A000000),
                spotColor = Color(0x0A000000),
            )
            .background(
                color = Color(0xBFFFFFFF),
                shape = CircleShape,
            )
            .border(
                width = 1.5.dp,
                color = Color(0xE5FFFFFF),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = "返回" },
        contentAlignment = Alignment.Center,
    ) {
        KcpIcon(
            graphic = KcpIconGraphic.Back,
            tint = Color(0xFF1D2129),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LoginModeButtons(
    mode: LoginMode,
    phoneLoginEnabled: Boolean,
    onModeSelected: (LoginMode) -> Unit,
) {
    val selectedIndex = if (mode == LoginMode.Qr) 0 else 1
    val animatedOffset by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "tabIndicatorOffset",
    )

    BoxWithConstraints(
        modifier = Modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth(0.85f)
            .height(46.dp)
            .background(
                color = Color(0xB2EBF3FC),
                shape = RoundedCornerShape(23.dp),
            )
            .border(
                width = 1.5.dp,
                color = Color(0xD9FFFFFF),
                shape = RoundedCornerShape(23.dp),
            )
            .padding(4.dp),
    ) {
        val tabWidth = maxWidth / 2

        // Animated translucent cyan-glow white pill for selected tab
        Box(
            modifier = Modifier
                .offset(x = tabWidth * animatedOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .shadow(
                    elevation = 6.dp,
                    shape = RoundedCornerShape(19.dp),
                    ambientColor = Color(0x29008CFF),
                    spotColor = Color(0x14000000),
                )
                .background(
                    color = Color(0xF0FFFFFF),
                    shape = RoundedCornerShape(19.dp),
                )
                .border(
                    width = 1.dp,
                    color = Color.White,
                    shape = RoundedCornerShape(19.dp),
                ),
        )

        Row(
            modifier = Modifier.fillMaxSize(),
        ) {
            LoginMode.entries.forEach { candidate ->
                val enabled = candidate == LoginMode.Qr || phoneLoginEnabled
                val isSelected = candidate == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            enabled = enabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onModeSelected(candidate) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val textColor = when {
                        !enabled -> Color(0x604E5969)
                        isSelected -> Color(0xFF0088FF)
                        else -> Color(0xFF4E5969)
                    }
                    Text(
                        text = candidate.label,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                            fontSize = 15.sp,
                            color = textColor,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShieldIcon(
    tint: Color = Color(0xFF0088FF),
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        val shieldPath = Path().apply {
            moveTo(w * 0.5f, h * 0.12f)
            lineTo(w * 0.85f, h * 0.22f)
            cubicTo(w * 0.85f, h * 0.55f, w * 0.70f, h * 0.78f, w * 0.5f, h * 0.90f)
            cubicTo(w * 0.30f, h * 0.78f, w * 0.15f, h * 0.55f, w * 0.15f, h * 0.22f)
            close()
        }
        drawPath(path = shieldPath, color = tint, style = stroke)

        val checkPath = Path().apply {
            moveTo(w * 0.38f, h * 0.48f)
            lineTo(w * 0.47f, h * 0.58f)
            lineTo(w * 0.64f, h * 0.40f)
        }
        drawPath(path = checkPath, color = tint, style = stroke)
    }
}

@Composable
private fun ProductionQrLoginContent(
    state: ProductionLoginUiState,
    onRefresh: () -> Unit,
) {
    val artworkModel = state.qrChallenge?.qrPayload?.let(::providerQrArtworkModel)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // QR Title (Figma 269:1651, 30px regular)
        Text(
            text = LoginCopy.qrTitle,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 17.sp,
                color = Color(0xFF1D2129),
            ),
        )

        // QR Container (Figma 269:1652, 610x610 native px)
        Box(
            modifier = Modifier
                .size(280.dp)
                .shadow(
                    elevation = 8.dp,
                    shape = RoundedCornerShape(20.dp),
                    ambientColor = Color(0x08000000),
                    spotColor = Color(0x05000000),
                )
                .background(
                    color = Color.White,
                    shape = RoundedCornerShape(20.dp),
                )
                .border(
                    width = 1.dp,
                    color = Color(0x0A000000),
                    shape = RoundedCornerShape(20.dp),
                )
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                artworkModel != null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = artworkModel,
                            contentDescription = "酷狗登录二维码",
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Status overlays
                        when (state.qrStatus) {
                            QrChallengeStatus.ScannedAwaitingConfirmation -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            color = Color(0xE8FFFFFF),
                                            shape = RoundedCornerShape(12.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        ShieldIcon(tint = Color(0xFF0088FF), modifier = Modifier.size(32.dp))
                                        Text(
                                            text = LoginCopy.qrConfirming,
                                            style = TextStyle(
                                                fontFamily = FontFamily.SansSerif,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 14.sp,
                                                color = Color(0xFF1D2129),
                                            ),
                                        )
                                    }
                                }
                            }

                            QrChallengeStatus.Expired -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            color = Color(0xF2FFFFFF),
                                            shape = RoundedCornerShape(12.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(12.dp),
                                    ) {
                                        Text(
                                            text = LoginCopy.qrExpired,
                                            style = TextStyle(
                                                fontFamily = FontFamily.SansSerif,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 15.sp,
                                                color = Color(0xFF1D2129),
                                            ),
                                        )
                                        Button(
                                            onClick = onRefresh,
                                            shape = RoundedCornerShape(16.dp),
                                        ) {
                                            Text("刷新二维码")
                                        }
                                    }
                                }
                            }

                            QrChallengeStatus.Authorized -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            color = Color(0xE8FFFFFF),
                                            shape = RoundedCornerShape(12.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = state.qrStatusText,
                                        style = TextStyle(
                                            fontFamily = FontFamily.SansSerif,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 14.sp,
                                            color = Color(0xFF00A3FF),
                                        ),
                                    )
                                }
                            }

                            QrChallengeStatus.Waiting -> Unit
                        }
                    }
                }

                state.qrChallenge == null && state.error == null -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(36.dp),
                            color = Color(0xFF0088FF),
                            strokeWidth = 3.dp,
                        )
                        Text(
                            text = "正在获取登录二维码…",
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 13.sp,
                                color = Color(0xFF86909C),
                            ),
                        )
                    }
                }

                else -> {
                    Text(
                        text = "服务端未返回可显示的二维码图像",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 13.sp,
                            color = KcpTheme.colors.textSecondary,
                        ),
                        modifier = Modifier.padding(KcpSpacing.lg),
                    )
                }
            }
        }

        // Tip Row: Shield Icon + Status text (Figma 269:1655)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShieldIcon(tint = Color(0xFF0088FF))
            Text(
                text = state.qrStatusText,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 13.sp,
                    color = Color(0xFF596579),
                ),
            )
        }

        // A rendered expired QR has its refresh inside the overlay.
        // Missing QR artwork retains one safe recovery action outside.
        if (state.canRefreshQr && artworkModel == null) {
            Button(onClick = onRefresh) { Text("刷新二维码") }
        }
    }
}

/**
 * High-fidelity Phone mode content matching Figma 270:1796 (Phone_Content, 760x560 native px).
 * Maintains full IME focus bring-into-view, mainland 11-digit phone and 6-digit verification code.
 */
@Composable
internal fun ProductionPhoneLoginContent(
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
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Phone Mode Title (Figma 270:1713, 32px regular)
        Text(
            text = LoginCopy.phoneTitle,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 18.sp,
                color = Color(0xFF1D2129),
            ),
        )

        // Row_Phone: Country code container + Phone input container (Figma 270:1715, 760x76 native px)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactField = maxWidth < 315.dp || LocalDensity.current.fontScale >= 1.3f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compactField) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Country Code Container (Figma 270:1716, 140x76 native px)
                Box(
                    modifier = Modifier
                        .width(if (compactField) 62.dp else 76.dp)
                        .height(50.dp)
                        .shadow(
                            elevation = 2.dp,
                            shape = RoundedCornerShape(12.dp),
                            ambientColor = Color(0x05000000),
                        )
                        .background(
                            color = Color(0xCCFFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .border(
                            width = 1.5.dp,
                            color = Color(0xE5FFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "+86",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp,
                            color = Color(0xFF1D2129),
                        ),
                    )
                }

                // Phone Input Container (Figma 270:1718, 604x76 native px)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .shadow(
                            elevation = 2.dp,
                            shape = RoundedCornerShape(12.dp),
                            ambientColor = Color(0x05000000),
                        )
                        .background(
                            color = Color(0xCCFFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .border(
                            width = 1.5.dp,
                            color = Color(0xE5FFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = if (compactField) 10.dp else 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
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
                        textStyle = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 15.sp,
                            color = Color(0xFF1D2129),
                        ),
                        cursorBrush = SolidColor(Color(0xFF0088FF)),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Phone,
                            imeAction = ImeAction.Next,
                        ),
                        enabled = state.smsSendState !is SmsSendUiState.Sending && !state.submitting,
                        decorationBox = { innerTextField ->
                            if (state.phone.isEmpty()) {
                                Text(
                                    text = "请输入手机号",
                                    style = TextStyle(
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 15.sp,
                                        color = Color(0xFF86909C),
                                    ),
                                )
                            }
                            innerTextField()
                        },
                    )
                }
        }
        }

        // Keep the code field fully readable by moving the resend action below at large fonts.
        val sent = state.smsSendState as? SmsSendUiState.Sent
        val requestLabel = when {
            state.smsSendState is SmsSendUiState.Sending -> "正在发送…"
            (sent?.resendAfterSeconds ?: 0) > 0 -> (sent?.resendAfterSeconds.toString() + " 秒后可重发")
            else -> "获取验证码"
        }
        val requestButton: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .shadow(
                        elevation = if (state.canRequestSmsCode) 2.dp else 0.dp,
                        shape = RoundedCornerShape(10.dp),
                        ambientColor = Color(0x140088FF),
                    )
                    .background(
                        color = if (state.canRequestSmsCode) Color(0x140088FF) else Color(0x0A000000),
                        shape = RoundedCornerShape(10.dp),
                    )
                    .clickable(
                        enabled = state.canRequestSmsCode,
                        onClick = onRequestCode,
                    )
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = requestLabel,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = if (state.canRequestSmsCode) Color(0xFF0088FF) else Color(0xFF86909C),
                    ),
                    maxLines = 1,
                )
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stackedCodeAction = maxWidth < 315.dp || LocalDensity.current.fontScale >= 1.3f
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .shadow(
                            elevation = 2.dp,
                            shape = RoundedCornerShape(12.dp),
                            ambientColor = Color(0x05000000),
                        )
                        .background(
                            color = Color(0xCCFFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .border(
                            width = 1.5.dp,
                            color = Color(0xE5FFFFFF),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .padding(start = 12.dp, end = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                    BasicTextField(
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
                        textStyle = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontSize = 15.sp,
                            color = Color(0xFF1D2129),
                        ),
                        cursorBrush = SolidColor(Color(0xFF0088FF)),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                        enabled = !state.submitting,
                        decorationBox = { innerTextField ->
                            if (state.verificationCode.isEmpty()) {
                                Text(
                                    text = "请输入验证码",
                                    style = TextStyle(
                                        fontFamily = FontFamily.SansSerif,
                                        fontSize = 15.sp,
                                        color = Color(0xFF86909C),
                                    ),
                                )
                            }
                            innerTextField()
                        },
                    )
                        }
                        if (!stackedCodeAction) requestButton()
                    }
                }
                if (stackedCodeAction) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        requestButton()
                    }
                }
            }
        }

        // SMS operational feedback messages
        when (state.smsSendState) {
            SmsSendUiState.Idle -> Unit
            SmsSendUiState.Sending -> Text(
                text = "正在向服务商请求验证码…",
                style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, color = KcpTheme.colors.textSecondary),
            )
            is SmsSendUiState.Sent -> Text(
                text = "验证码请求已被服务商接受，请查看短信后输入验证码。",
                style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, color = KcpTheme.colors.textSecondary),
            )
            is SmsSendUiState.Failed -> Unit
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Button_Login: Cyan gradient pill (Figma 270:1729, 760x80 native px)
        val isLoginEnabled = state.canSubmitSmsLogin && !state.submitting
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .shadow(
                    elevation = if (isLoginEnabled) 10.dp else 2.dp,
                    shape = RoundedCornerShape(25.dp),
                    ambientColor = Color(0x470088FF),
                    spotColor = Color(0x470088FF),
                )
                .background(
                    brush = if (isLoginEnabled) {
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF38C6FF),
                                Color(0xFF1483F8),
                            ),
                        )
                    } else {
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0x8038C6FF),
                                Color(0x801483F8),
                            ),
                        )
                    },
                    shape = RoundedCornerShape(25.dp),
                )
                .border(
                    width = 1.5.dp,
                    color = if (isLoginEnabled) Color(0x80FFFFFF) else Color(0x40FFFFFF),
                    shape = RoundedCornerShape(25.dp),
                )
                .clickable(
                    enabled = isLoginEnabled,
                    onClick = onLogin,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (state.submitting) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "正在登录…",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp,
                            color = Color.White,
                        ),
                    )
                }
            } else {
                Text(
                    text = "登录",
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 16.sp,
                        color = if (isLoginEnabled) Color.White else Color(0xCCFFFFFF),
                    ),
                )
            }
        }
    }
}

@Composable
private fun AgreementFooter() {
    val agreementText = remember {
        buildAnnotatedString {
            withStyle(SpanStyle(color = Color(0xFF86909C))) {
                append("登录即表示同意 ")
            }
            withStyle(SpanStyle(color = Color(0xFF0088FF))) {
                append("《用户协议》")
            }
            withStyle(SpanStyle(color = Color(0xFF86909C))) {
                append(" 和 ")
            }
            withStyle(SpanStyle(color = Color(0xFF0088FF))) {
                append("《隐私政策》")
            }
        }
    }
    Text(
        text = agreementText,
        style = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontSize = 12.sp,
        ),
    )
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
