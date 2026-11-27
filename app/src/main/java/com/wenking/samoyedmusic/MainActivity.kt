package com.wenking.samoyedmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRootViewModel
import com.wenking.samoyedmusic.feature.download.ProductionDownloadRootViewModel
import com.wenking.samoyedmusic.feature.search.SearchHistoryStateOwner
import com.wenking.samoyedmusic.feature.splash.SamoyedBrandSplash
import com.wenking.samoyedmusic.feature.update.AppUpdateRootViewModel
import com.wenking.samoyedmusic.playback.PlaybackConnectionViewModel

class MainActivity : ComponentActivity() {
    private val playbackConnectionViewModel: PlaybackConnectionViewModel by viewModels()
    private val searchHistoryStateOwner: SearchHistoryStateOwner by viewModels {
        SearchHistoryStateOwner.factory(applicationContext)
    }
    private val productionAuthRootViewModel: ProductionAuthRootViewModel by viewModels()
    private val productionDownloadRootViewModel: ProductionDownloadRootViewModel by viewModels()
    private val appUpdateRootViewModel: AppUpdateRootViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FourIssuePadDiagnostics.activityCreate(savedInstanceState != null)
        // Do not replay the launch animation on Activity recreation.
        val showBrandSplash = savedInstanceState == null
        enableEdgeToEdge()
        setContent {
            KugouConceptTheme {
                var splashFinished by rememberSaveable { mutableStateOf(!showBrandSplash) }
                val effectiveSplashFinished = !showBrandSplash || splashFinished
                Box(modifier = Modifier.fillMaxSize()) {
                    SamoyedMusicApp(
                        playerController = playbackConnectionViewModel.playerController,
                        playerLyrics = playbackConnectionViewModel.playerLyrics,
                        searchHistoryStateOwner = searchHistoryStateOwner,
                        authRootViewModel = productionAuthRootViewModel,
                        downloadRootViewModel = productionDownloadRootViewModel,
                        appUpdateController = appUpdateRootViewModel,
                        isSplashFinished = effectiveSplashFinished,
                    )
                    if (showBrandSplash && !splashFinished) {
                        SamoyedBrandSplash(onFinished = { splashFinished = true })
                    }
                }
            }
        }
    }
    override fun onResume() {
        super.onResume()
        productionAuthRootViewModel.onAppForeground()
        (application as SamoyedApplication).onAppForeground()
        productionDownloadRootViewModel.onAppForeground()
    }

    override fun onPause() {
        (application as SamoyedApplication).onAppBackground()
        super.onPause()
    }

    override fun onDestroy() {
        FourIssuePadDiagnostics.activityDestroy(isChangingConfigurations)
        super.onDestroy()
    }

}
