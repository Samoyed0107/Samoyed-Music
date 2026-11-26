package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpTheme

// =========================================================================
// STAGE C P-PROFILE02 PROFILE DATA & STATISTICS VISUAL COMPONENTS
// =========================================================================

private val StatFieldLabels = setOf("关注", "粉丝", "访客")

/**
 * P_PROFILE_02 Left Card — 账号资料 (Figma node 1518:10603)
 */
@Composable
fun ProfileAccountDataCard(
    fields: List<ProfileInformationField>,
    modifier: Modifier = Modifier,
) {
    val isPhone = CompactPageVisualPolicy.isPhoneCompact(LocalConfiguration.current.screenWidthDp.dp)
    // Filter out stats and unintegrated placeholder fields
    val accountFields = fields.filter { field ->
        field.label !in StatFieldLabels && field.value != "未接入"
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(KcpRadii.xl),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(KcpRadii.xl))
            .background(Color.White.copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.90f),
                shape = RoundedCornerShape(KcpRadii.xl),
            ),
    ) {
        // Decorative wave background at the bottom of the card
        ProfileCardWaveBackground(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
                .align(Alignment.BottomCenter),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isPhone) 18.dp else 28.dp,
                    vertical = if (isPhone) 18.dp else 24.dp,
                ),
        ) {
            // Header Row: Cyan icon container + Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF00A8FF).copy(alpha = 0.12f))
                        .border(1.dp, Color(0xFF00A8FF).copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ProfileUserIcon(
                        tint = Color(0xFF00A8FF),
                        modifier = Modifier.size(24.dp),
                    )
                }

                Text(
                    text = "账号资料",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(modifier = Modifier.height(if (isPhone) 14.dp else 18.dp))

            // Dynamic Key-Value Rows from real projection
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                accountFields.forEachIndexed { index, field ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = if (isPhone) 10.dp else 12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = field.label,
                            modifier = if (isPhone) Modifier.weight(0.35f) else Modifier.width(120.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color(0xFF64748B),
                            fontWeight = FontWeight.Normal,
                        )
                        Text(
                            text = field.value,
                            modifier = Modifier.weight(if (isPhone) 0.65f else 1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color(0xFF0F172A),
                            fontWeight = FontWeight.Bold,
                            maxLines = if (field.label == "个性签名") 3 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (index < accountFields.lastIndex) {
                        HorizontalDivider(
                            color = Color(0xFF64748B).copy(alpha = 0.15f),
                            thickness = 1.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * P_PROFILE_02 Right Card — 个人统计 (Figma node 1518:10625)
 */
@Composable
fun ProfilePersonalStatisticsCard(
    fields: List<ProfileInformationField>,
    modifier: Modifier = Modifier,
) {
    val isPhone = CompactPageVisualPolicy.isPhoneCompact(LocalConfiguration.current.screenWidthDp.dp)
    val followCount = fields.firstOrNull { it.label == "关注" }?.value
    val fansCount = fields.firstOrNull { it.label == "粉丝" }?.value
    val visitorsCount = fields.firstOrNull { it.label == "访客" }?.value
    val statIconSize = if (isPhone) 26.dp else 32.dp

    Box(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(KcpRadii.xl),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(KcpRadii.xl))
            .background(Color.White.copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.90f),
                shape = RoundedCornerShape(KcpRadii.xl),
            ),
    ) {
        // Decorative wave background at the bottom of the card
        ProfileCardWaveBackground(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
                .align(Alignment.BottomCenter),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isPhone) 18.dp else 28.dp,
                    vertical = if (isPhone) 18.dp else 24.dp,
                ),
        ) {
            // Header Row: Cyan icon container + Title
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF00A8FF).copy(alpha = 0.12f))
                        .border(1.dp, Color(0xFF00A8FF).copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ProfileBarChartIcon(
                        tint = Color(0xFF00A8FF),
                        modifier = Modifier.size(24.dp),
                    )
                }

                Text(
                    text = "个人统计",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(modifier = Modifier.height(if (isPhone) 16.dp else 24.dp))

            // Three Subcards: 关注 / 粉丝 / 访客 (Figma 1521:10722, 10723, 10724)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 16.dp),
            ) {
                ProfileStatSubcard(
                    label = "关注",
                    count = followCount,
                    icon = { ProfileFollowIcon(tint = Color(0xFF00A8FF), modifier = Modifier.size(statIconSize)) },
                    isPhone = isPhone,
                    modifier = Modifier.weight(1f),
                )
                ProfileStatSubcard(
                    label = "粉丝",
                    count = fansCount,
                    icon = { ProfileFansIcon(tint = Color(0xFF00A8FF), modifier = Modifier.size(statIconSize)) },
                    isPhone = isPhone,
                    modifier = Modifier.weight(1f),
                )
                ProfileStatSubcard(
                    label = "访客",
                    count = visitorsCount,
                    icon = { ProfileVisitorsIcon(tint = Color(0xFF00A8FF), modifier = Modifier.size(statIconSize)) },
                    isPhone = isPhone,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Individual Stat Subcard (Figma 1521:10722/10723/10724).
 * If count is missing/null, displays neutral '—' (never pretends missing is 0).
 */
@Composable
private fun ProfileStatSubcard(
    label: String,
    count: String?,
    icon: @Composable () -> Unit,
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = if (isPhone) 136.dp else 184.dp)
            .shadow(
                elevation = 4.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.75f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.85f),
                shape = RoundedCornerShape(20.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (isPhone) 8.dp else 16.dp,
                vertical = if (isPhone) 14.dp else 20.dp,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 10.dp else 14.dp),
        ) {
            // Icon at top
            icon()

            // Count in middle
            Text(
                text = count ?: "—",
                fontSize = if (isPhone) 24.sp else 32.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF0F172A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Label at bottom (Medium, #64748B)
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = Color(0xFF64748B),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// =========================================================================
// VECTOR ICONS FOR STAGE C
// =========================================================================

@Composable
fun ProfileUserIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        val w = size.width
        val h = size.height

        // Head
        drawCircle(
            color = tint,
            radius = w * 0.22f,
            center = Offset(w * 0.5f, h * 0.35f),
            style = Stroke(width = stroke),
        )
        // Shoulders
        val bodyPath = Path().apply {
            moveTo(w * 0.20f, h * 0.82f)
            cubicTo(w * 0.20f, h * 0.65f, w * 0.80f, h * 0.65f, w * 0.80f, h * 0.82f)
        }
        drawPath(bodyPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
fun ProfileBarChartIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.4.dp.toPx()
        val w = size.width
        val h = size.height

        // 3 vertical bars
        drawLine(tint, Offset(w * 0.25f, h * 0.80f), Offset(w * 0.25f, h * 0.55f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.50f, h * 0.80f), Offset(w * 0.50f, h * 0.25f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.75f, h * 0.80f), Offset(w * 0.75f, h * 0.45f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun ProfileFollowIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.2.dp.toPx()
        val w = size.width
        val h = size.height

        // Head
        drawCircle(
            color = tint,
            radius = w * 0.18f,
            center = Offset(w * 0.45f, h * 0.32f),
            style = Stroke(width = stroke),
        )
        // Body
        val body = Path().apply {
            moveTo(w * 0.18f, h * 0.78f)
            cubicTo(w * 0.18f, h * 0.60f, w * 0.72f, h * 0.60f, w * 0.72f, h * 0.78f)
        }
        drawPath(body, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))

        // Plus mark on the right
        drawLine(tint, Offset(w * 0.82f, h * 0.30f), Offset(w * 0.82f, h * 0.48f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.73f, h * 0.39f), Offset(w * 0.91f, h * 0.39f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun ProfileFansIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.4.dp.toPx()
        val w = size.width
        val h = size.height

        val heartPath = Path().apply {
            moveTo(w * 0.5f, h * 0.82f)
            cubicTo(w * 0.12f, h * 0.55f, w * 0.10f, h * 0.24f, w * 0.32f, h * 0.18f)
            cubicTo(w * 0.44f, h * 0.15f, w * 0.50f, h * 0.30f, w * 0.50f, h * 0.30f)
            cubicTo(w * 0.50f, h * 0.30f, w * 0.56f, h * 0.15f, w * 0.68f, h * 0.18f)
            cubicTo(w * 0.90f, h * 0.24f, w * 0.88f, h * 0.55f, w * 0.50f, h * 0.82f)
            close()
        }
        drawPath(heartPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ProfileVisitorsIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 2.2.dp.toPx()
        val w = size.width
        val h = size.height

        // Eye shape
        val eyePath = Path().apply {
            moveTo(w * 0.15f, h * 0.50f)
            cubicTo(w * 0.30f, h * 0.25f, w * 0.70f, h * 0.25f, w * 0.85f, h * 0.50f)
            cubicTo(w * 0.70f, h * 0.75f, w * 0.30f, h * 0.75f, w * 0.15f, h * 0.50f)
            close()
        }
        drawPath(eyePath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Pupil
        drawCircle(
            color = tint,
            radius = w * 0.12f,
            center = Offset(w * 0.5f, h * 0.5f),
        )
    }
}

// =========================================================================
// PREVIEW-ONLY FIXTURES FOR STAGE C
// =========================================================================

private val SampleAccountFields = listOf(
    ProfileInformationField("账号提供方", "酷狗音乐"),
    ProfileInformationField("账号 ID", "1967952318"),
    ProfileInformationField("昵称", "哈哈哈哈哈哈哈哈"),
    ProfileInformationField("注册时间", "2022-05-29"),
    ProfileInformationField("关注", "8"),
    ProfileInformationField("粉丝", "1"),
    ProfileInformationField("访客", "30"),
)

private val SampleMissingStatsFields = listOf(
    ProfileInformationField("账号提供方", "酷狗音乐"),
    ProfileInformationField("账号 ID", "1967952318"),
    ProfileInformationField("昵称", "哈哈哈哈哈哈哈哈"),
)

@Preview(name = "ProfilePad_DataCards_Populated_Preview", widthDp = 1024, heightDp = 420, showBackground = true)
@Composable
private fun ProfilePadDataCardsPopulatedPreview() {
    MaterialTheme {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ProfileAccountDataCard(
                fields = SampleAccountFields,
                modifier = Modifier
                    .weight(1f)
                    .height(380.dp),
            )
            ProfilePersonalStatisticsCard(
                fields = SampleAccountFields,
                modifier = Modifier
                    .weight(1f)
                    .height(380.dp),
            )
        }
    }
}

@Preview(name = "ProfilePad_DataCards_MissingStats_Preview", widthDp = 1024, heightDp = 420, showBackground = true)
@Composable
private fun ProfilePadDataCardsMissingStatsPreview() {
    MaterialTheme {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ProfileAccountDataCard(
                fields = SampleMissingStatsFields,
                modifier = Modifier
                    .weight(1f)
                    .height(380.dp),
            )
            ProfilePersonalStatisticsCard(
                fields = SampleMissingStatsFields,
                modifier = Modifier
                    .weight(1f)
                    .height(380.dp),
            )
        }
    }
}
