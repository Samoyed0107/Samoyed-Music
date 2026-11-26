package com.wenking.samoyedmusic.core.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class ComposePolishMaterialPilotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun rolesReuseExistingLevelsWithoutChangingGlobalTheme() {
        assertEquals(SoftMaterialLevel.MyBarModerate, ComposePolishRole.EntityHero.materialLevel())
        assertEquals(SoftMaterialLevel.MyBarModerate, ComposePolishRole.SearchHistory.materialLevel())
        assertEquals(SoftMaterialLevel.ControlPill, ComposePolishRole.SearchInput.materialLevel())
        assertEquals(SoftMaterialLevel.MySectionSubtle, ComposePolishRole.SettingsGroup.materialLevel())
        assertEquals(SoftMaterialLevel.MySectionSubtle, ComposePolishRole.TodayRecommendations.materialLevel())
    }

    @Test
    fun fiveOptInRolesRenderOnPhoneAndExportVisualPilot() {
        compose.setContent {
            KugouConceptTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFFF1F7FF))) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ComposePolishRole.entries.forEach { role ->
                            ComposePolishSurface(
                                role = role,
                                modifier = Modifier.fillMaxWidth().height(70.dp),
                            ) {
                                Text(role.name, modifier = Modifier.padding(16.dp))
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        ComposePolishRole.entries.forEach { role ->
            compose.onNodeWithText(role.name).assertIsDisplayed()
        }
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                val file = File("build/outputs/compose-polish-material-pilot/phone_393dp.png")
                file.parentFile?.mkdirs()
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                image.recycle()
            }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findComposeView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
