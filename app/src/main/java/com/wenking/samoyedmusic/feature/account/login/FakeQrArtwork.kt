package com.wenking.samoyedmusic.feature.account.login

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private const val QR_MODULE_COUNT = 29
private const val QR_QUIET_ZONE_MODULES = 3

@Composable
internal fun FakeQrArtwork(
    expired: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawFakeQrModules()
        }
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Color(0xFF249BF0)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "K",
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Medium,
            )
        }
        if (expired) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = .88f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "已过期",
                    color = Color(0xFF26384D),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun DrawScope.drawFakeQrModules() {
    val totalModules = QR_MODULE_COUNT + QR_QUIET_ZONE_MODULES * 2
    val moduleSize = size.minDimension / totalModules
    val origin = Offset(
        x = (size.width - moduleSize * QR_MODULE_COUNT) / 2f,
        y = (size.height - moduleSize * QR_MODULE_COUNT) / 2f,
    )

    repeat(QR_MODULE_COUNT) { row ->
        repeat(QR_MODULE_COUNT) { column ->
            if (isDarkFakeQrModule(row, column)) {
                drawRect(
                    color = Color(0xFF111820),
                    topLeft = Offset(
                        x = origin.x + column * moduleSize,
                        y = origin.y + row * moduleSize,
                    ),
                    size = androidx.compose.ui.geometry.Size(moduleSize + .35f, moduleSize + .35f),
                )
            }
        }
    }
}

internal fun isDarkFakeQrModule(row: Int, column: Int): Boolean {
    finderModule(row, column, 0, 0)?.let { return it }
    finderModule(row, column, 0, QR_MODULE_COUNT - 7)?.let { return it }
    finderModule(row, column, QR_MODULE_COUNT - 7, 0)?.let { return it }

    if (row == 6 || column == 6) return (row + column) % 2 == 0
    val seededPattern = (row * 17 + column * 11 + (row xor column) * 5 + 13) % 19
    return seededPattern < 8
}

private fun finderModule(
    row: Int,
    column: Int,
    startRow: Int,
    startColumn: Int,
): Boolean? {
    val localRow = row - startRow
    val localColumn = column - startColumn
    if (localRow !in 0..6 || localColumn !in 0..6) return null
    val isOuter = localRow == 0 || localRow == 6 || localColumn == 0 || localColumn == 6
    val isCenter = localRow in 2..4 && localColumn in 2..4
    return isOuter || isCenter
}
