package com.wenking.samoyedmusic.feature.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Actual production Compose chrome. Solid surface fixture deliberately excludes hardware decoding. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35])
class VideoNativeSeekVisualTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    @Test @Config(qualifiers="w393dp-h852dp-mdpi") fun phoneStandard()=capture("phone-standard",false)
    @Test @Config(qualifiers="w852dp-h393dp-land-mdpi") fun phoneFullscreen()=capture("phone-fullscreen",true)
    @Test @Config(qualifiers="w1200dp-h800dp-land-mdpi") fun padStandard()=capture("pad-standard",false)
    @Test @Config(qualifiers="w1200dp-h800dp-land-mdpi") fun padFullscreen()=capture("pad-fullscreen",true)
    @Test @Config(qualifiers="w393dp-h852dp-mdpi") fun downloadedVideoSharedChrome()=capture("downloaded-video",false)
    @Test @Config(qualifiers="w852dp-h393dp-land-mdpi") fun draggingAtNonzeroProgress()=capture("dragging-progress",true,drag=true)

    private fun capture(name:String,fullscreen:Boolean,drag:Boolean=false) {
        var position by mutableStateOf(37_000L)
        var seek:Long?=null
        compose.setContent {
            KugouConceptTheme {
                Box(Modifier.fillMaxSize().background(Color(0xFF101824)),contentAlignment=Alignment.Center) {
                    val surface: @Composable (Modifier) -> Unit = { Box(it.background(Color(0xFF273D53))) }
                    if(fullscreen) VideoPlaybackFullscreenPresentation(
                        title="MV visual fixture",subtitle="Samoyed Music",positionMs=position,durationMs=120_000,
                        phase=VideoPlaybackPhase.Paused,userPlayIntent=false,transportEnabled=true,
                        aspectRatio=16f/9f,showTransport=true,onBack={},onPlay={},onPause={},
                        onSeek={seek=it;position=it},surface=surface,modifier=Modifier.fillMaxSize())
                    else VideoPlaybackFramePresentation(positionMs=position,durationMs=120_000,
                        phase=VideoPlaybackPhase.Paused,userPlayIntent=false,transportEnabled=true,
                        aspectRatio=16f/9f,showTransport=true,onPlay={},onPause={},onSeek={seek=it;position=it},
                        onFullscreen={},surface=surface,modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f).padding(8.dp))
                }
            }
        }
        compose.waitForIdle()
        val slider=compose.onNodeWithContentDescription("视频播放进度")
        slider.assertIsDisplayed()
        val bounds=slider.fetchSemanticsNode().boundsInRoot
        // Layout bounds exclude Material's expanded minimum touch target; archive both phases.
        if(drag) {
            slider.performTouchInput {
                down(Offset(bounds.width*.31f,bounds.height*.5f))
                moveTo(Offset(bounds.width*.68f,bounds.height*.5f))
            }
            compose.waitForIdle()
            assertTrue(requireNotNull(seek)>37_000)
        }
        val phase=System.getenv("SAMOYED_VISUAL_PHASE") ?: "after"
        val output=File(System.getenv("SAMOYED_VISUAL_OUTPUT") ?: "build/outputs/beta4-mv-seek",phase)
        output.mkdirs()
        val beforeBounds=File(output.parentFile,"before/$name.bounds.txt")
        if(phase=="after" && beforeBounds.exists())assertEquals("Video slider geometry changed",beforeBounds.readText(),bounds.toString())
        compose.runOnIdle {
            val view=checkNotNull(findComposeView(compose.activity.window.decorView))
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            try {view.draw(Canvas(bitmap));File(output,"$name.png").outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}}
            finally {bitmap.recycle()}
        }
        File(output,"$name.bounds.txt").writeText(bounds.toString())
        if(drag)slider.performTouchInput{up()}
        slider.performSemanticsAction(SemanticsActions.SetProgress){assertTrue(it(90_000f))}
        compose.runOnIdle{assertEquals(90_000L,seek)}
    }
    private fun findComposeView(view:View):View? {
        if(view.javaClass.simpleName=="AndroidComposeView")return view
        if(view is ViewGroup)for(i in 0 until view.childCount)findComposeView(view.getChildAt(i))?.let{return it}
        return null
    }
}
