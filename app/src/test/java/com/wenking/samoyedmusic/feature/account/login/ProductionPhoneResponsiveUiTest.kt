package com.wenking.samoyedmusic.feature.account.login

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class ProductionPhoneResponsiveUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360_largeFont_showsAllFieldsAndCooldown() = verify(widthDp = 360, fontScale = 1.6f, name = "phone_360_font1_6")

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phone393_largeFont_showsAllFieldsAndCooldown() = verify(widthDp = 393, fontScale = 1.6f, name = "phone_393_font1_6")

    @Test
    @Config(qualifiers = "w768dp-h1024dp")
    fun padPortrait_showsFullPhoneAndCode() = verify(widthDp = 768, fontScale = 1.3f, name = "pad_768_portrait")

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun padLandscape_showsFullPhoneAndCode() = verify(widthDp = 1200, fontScale = 1.0f, name = "pad_1200_landscape")

    private fun verify(widthDp: Int, fontScale: Float, name: String) {
        // Matches ProductionLoginScreen's <=520dp panel width and 28dp inner padding.
        val contentWidth = minOf(widthDp * 0.92f, 520f) - 56f
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xFFF1F7FF)),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(Modifier.width(contentWidth.dp)) {
                            ProductionPhoneLoginContent(
                                state = ProductionLoginUiState(
                                    mode = LoginMode.Phone,
                                    phone = "13800138000",
                                    verificationCode = "123456",
                                    smsSendState = SmsSendUiState.Sent(resendAfterSeconds = 42),
                                ),
                                onPhoneChanged = {},
                                onCodeChanged = {},
                                onRequestCode = {},
                                onLogin = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("13800138000", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("123456", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("42 秒后可重发", useUnmergedTree = true).assertIsDisplayed()
        val codeBounds = compose.onNodeWithText("123456", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val countdownBounds = compose.onNodeWithText("42 秒后可重发", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Code field should retain useful width", codeBounds.width > 75f)
        if (contentWidth < 315f || fontScale >= 1.3f) {
            assertTrue("Cooldown should be below code field on narrow/large-font layouts",
                countdownBounds.top >= codeBounds.bottom)
        } else {
            assertTrue("Inline cooldown should not overlap code input",
                countdownBounds.left >= codeBounds.right)
        }
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                val file = File("build/outputs/compose-polish-login/" + name + ".png")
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
            for (i in 0 until view.childCount) {
                findComposeView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
