package com.wenking.samoyedmusic.feature.account.login

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
internal fun PhoneLoginContent(
    uiState: LoginUiState,
    onStateChange: (LoginUiState) -> Unit,
    onLoginSuccess: () -> Unit,
    compactHeight: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (compactHeight) KcpSpacing.xl else KcpSpacing.xxxl,
                vertical = if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = LoginCopy.phoneTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl))
        PhoneNumberField(
            value = uiState.phone,
            onValueChange = { onStateChange(uiState.updatePhone(it)) },
        )
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        VerificationCodeField(
            value = uiState.verificationCode,
            onValueChange = { onStateChange(uiState.updateVerificationCode(it)) },
            requestCodeEnabled = uiState.canRequestCode,
            secondsRemaining = uiState.requestCodeSecondsRemaining,
            onRequestCode = { onStateChange(uiState.requestFakeCode()) },
        )
        Spacer(modifier = Modifier.height(if (compactHeight) KcpSpacing.lg else KcpSpacing.xxl))
        LoginSubmitButton(
            enabled = uiState.canLogin,
            onClick = { uiState.submitFakeLogin(onLoginSuccess) },
        )
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        LoginAgreement()
    }
}

@Composable
private fun PhoneNumberField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    var regionExpanded by rememberSaveable { mutableStateOf(false) }
    LoginTextFieldFrame {
        Box {
            Row(
                modifier = Modifier
                    .height(KcpDimensions.minimumTouchTarget)
                    .clip(RoundedCornerShape(KcpRadii.sm))
                    .clickable(role = Role.Button) { regionExpanded = true }
                    .semantics { contentDescription = "国家或地区：+86，中国大陆" }
                    .padding(horizontal = KcpSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Text(
                    text = LoginCopy.regionCode,
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(90f),
                )
            }
            DropdownMenu(
                expanded = regionExpanded,
                onDismissRequest = { regionExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("中国大陆  +86") },
                    onClick = { regionExpanded = false },
                )
            }
        }
        LoginDivider()
        LoginBasicTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = LoginCopy.phonePlaceholder,
            contentDescription = "手机号",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun VerificationCodeField(
    value: String,
    onValueChange: (String) -> Unit,
    requestCodeEnabled: Boolean,
    secondsRemaining: Int,
    onRequestCode: () -> Unit,
) {
    LoginTextFieldFrame {
        LoginBasicTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = LoginCopy.verificationPlaceholder,
            contentDescription = "验证码",
            modifier = Modifier.weight(1f),
        )
        LoginDivider()
        val requestLabel = if (secondsRemaining > 0) {
            "${secondsRemaining}s 后重试"
        } else {
            LoginCopy.requestCode
        }
        Box(
            modifier = Modifier
                .height(KcpDimensions.minimumTouchTarget)
                .clip(RoundedCornerShape(KcpRadii.sm))
                .clickable(
                    enabled = requestCodeEnabled,
                    role = Role.Button,
                    onClick = onRequestCode,
                )
                .semantics {
                    role = Role.Button
                    stateDescription = if (requestCodeEnabled) "可获取" else "暂不可获取"
                }
                .padding(horizontal = KcpSpacing.md),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = requestLabel,
                style = MaterialTheme.typography.labelLarge,
                color = if (requestCodeEnabled) {
                    KcpTheme.colors.accent
                } else {
                    KcpTheme.colors.textSecondary.copy(alpha = .7f)
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun LoginTextFieldFrame(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(Color.White.copy(alpha = .5f))
            .padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun LoginDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(34.dp)
            .background(KcpTheme.colors.divider),
    )
}

@Composable
private fun LoginBasicTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .padding(horizontal = KcpSpacing.md)
            .semantics { this.contentDescription = contentDescription },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = KcpTheme.colors.textPrimary),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        cursorBrush = SolidColor(KcpTheme.colors.accent),
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary.copy(alpha = .62f),
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun LoginSubmitButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(
                if (enabled) {
                    Brush.horizontalGradient(listOf(Color(0xFF45BFF4), Color(0xFF398FF0)))
                } else {
                    Brush.horizontalGradient(listOf(Color(0xFFB8D5E7), Color(0xFFAFCBE0)))
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                stateDescription = if (enabled) "可登录" else "请输入有效手机号和验证码"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = LoginCopy.login,
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
