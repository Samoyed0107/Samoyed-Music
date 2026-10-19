package com.wenking.samoyedmusic.feature.download

/** Deterministic offline adapter. Test source set keeps fixtures out of the production APK. */
internal class FixtureVipPreparationPort(
    private val result: VipPreparationOperationResult,
) : StandardVipPreparationPort {
    override val supported = true
    override fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure): Boolean =
        syntheticPreparationNeeded(failure)
    var calls = 0
        private set
    override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult {
        calls++
        return result
    }
}

internal fun syntheticPreparationNeeded(failure: DownloadSourceFailure): Boolean =
    failure is DownloadSourceFailure.ProviderFailure &&
        failure.detail in setOf("fixture status=2", "fixture status2")
