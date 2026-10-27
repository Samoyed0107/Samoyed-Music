package com.wenking.samoyedmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRootViewModel
import com.wenking.samoyedmusic.feature.download.ProductionDownloadRootViewModel
import com.wenking.samoyedmusic.feature.search.SearchHistoryStateOwner
import com.wenking.samoyedmusic.playback.PlaybackConnectionViewModel

class MainActivity : ComponentActivity() {
    private val playbackConnectionViewModel: PlaybackConnectionViewModel by viewModels()
    private val searchHistoryStateOwner: SearchHistoryStateOwner by viewModels {
        SearchHistoryStateOwner.factory(applicationContext)
    }
    private val productionAuthRootViewModel: ProductionAuthRootViewModel by viewModels()
    private val productionDownloadRootViewModel: ProductionDownloadRootViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FourIssuePadDiagnostics.activityCreate(savedInstanceState != null)
        enableEdgeToEdge()
        setContent {
            KugouConceptTheme {
                SamoyedMusicApp(
                    playerController = playbackConnectionViewModel.playerController,
                    playerLyrics = playbackConnectionViewModel.playerLyrics,
                    searchHistoryStateOwner = searchHistoryStateOwner,
                    authRootViewModel = productionAuthRootViewModel,
                    downloadRootViewModel = productionDownloadRootViewModel,
                )
            }
        }
    }
    override fun onResume() {
        super.onResume()
        productionAuthRootViewModel.onAppForeground()
        productionDownloadRootViewModel.onAppForeground()
    }

    override fun onDestroy() {
        FourIssuePadDiagnostics.activityDestroy(isChangingConfigurations)
        super.onDestroy()
    }

}
