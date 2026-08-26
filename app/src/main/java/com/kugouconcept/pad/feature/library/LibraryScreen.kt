package com.kugouconcept.pad.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kugouconcept.pad.core.common.KcpScrollablePage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme

@Composable
fun LibraryScreen() {
    KcpScrollablePage {
        Text(
            text = "我的",
            style = MaterialTheme.typography.displaySmall,
            color = KcpTheme.colors.textPrimary,
        )
        Text(
            text = "个人音乐库",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textSecondary,
        )

        Spacer(modifier = Modifier.height(KcpSpacing.xxl))

        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(KcpSpacing.xxl)) {
                Text(
                    text = "Library Foundation",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xs))
                Text(
                    text = "Task 1 仅提供顶层路由占位，不实现收藏、最近、本地、云盘或账号页面。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
    }
}
