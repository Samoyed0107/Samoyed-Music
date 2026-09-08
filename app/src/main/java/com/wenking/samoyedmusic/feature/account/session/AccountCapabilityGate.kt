package com.wenking.samoyedmusic.feature.account.session

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

/** Shared logged-out capability presentation. This is intentionally not an error state. */
@Composable
fun AccountCapabilityGate(
    title: String,
    message: String,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFFD9F2FF), Color(0xFFE7E5FF)),
                        ),
                        CircleShape,
                    ),
            )
            Spacer(modifier = Modifier.height(KcpSpacing.lg))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(KcpSpacing.xs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(KcpSpacing.xl))
            Box(
                modifier = Modifier
                    .heightIn(min = KcpDimensions.minimumTouchTarget)
                    .background(KcpTheme.colors.accentSoft, RoundedCornerShape(KcpRadii.pill))
                    .clickable(role = Role.Button, onClick = onLogin)
                    .semantics {
                        role = Role.Button
                        contentDescription = "去登录"
                    }
                    .padding(horizontal = KcpSpacing.xxl),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "去登录",
                    style = MaterialTheme.typography.labelLarge,
                    color = KcpTheme.colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
