package com.wenking.samoyedmusic.core

import android.app.Application
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import com.wenking.samoyedmusic.R
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 33])
class LauncherIconCompatibilityTest {
    @Test fun olderPlatformsInflateBothIconLayersAndModernKeepsMonochrome() {
        val app: Application = RuntimeEnvironment.getApplication()
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = app.getDrawable(id) as AdaptiveIconDrawable
            assertNotNull(icon.background)
            assertNotNull(icon.foreground)
            if (Build.VERSION.SDK_INT >= 33) assertNotNull(icon.monochrome)
        }
    }
}
