package com.wenking.samoyedmusic.feature.download

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteAlbumDownloadProductionContractTest {
    private fun source(path: String): String {
        val root = if (File("src/main").exists()) File("src/main/java/com/wenking/samoyedmusic")
            else File("app/src/main/java/com/wenking/samoyedmusic")
        return File(root, path).readText()
    }

    @Test fun albumDefaultRouteConnectsToSharedNativeDownloadAdmission() {
        assertTrue(source("core/navigation/KcpNavHost.kt").contains("downloadLibrary::admitLiteAlbumDownloads"))
        assertTrue(source("feature/entitydetail/LiteAlbumDetailDestination.kt").contains("onDownloadsAdmitted"))
        assertTrue(source("feature/download/ProductionDownloadRootViewModel.kt").contains("controller.admitNativeAndAwait"))
    }
}
