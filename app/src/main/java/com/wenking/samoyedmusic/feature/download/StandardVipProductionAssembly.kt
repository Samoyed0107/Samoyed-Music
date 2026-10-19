package com.wenking.samoyedmusic.feature.download

import android.app.Application
import com.wenking.samoyedmusic.data.remote.kugou.download.StandardVipProviderPreparationPort

/** Assembly is independent of the debuggable flag; the confirmed intent and
 * authenticated-session gates live in StandardDownloadConfirmationService. */
internal fun productionStandardVipPreparationPort(application: Application): StandardVipPreparationPort =
    StandardVipProviderPreparationPort(application)
