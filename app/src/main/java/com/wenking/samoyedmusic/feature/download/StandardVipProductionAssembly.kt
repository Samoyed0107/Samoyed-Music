package com.wenking.samoyedmusic.feature.download

import android.app.Application
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadPrivilegeAuthority
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.data.remote.kugou.download.StandardDownloadPrivilegeAuthority
import com.wenking.samoyedmusic.data.remote.kugou.download.StandardVipProviderPreparationPort
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import java.io.File
import kotlinx.coroutines.currentCoroutineContext

/** Assembly is independent of the debuggable flag; the confirmed intent and
 * authenticated-session gates live in StandardDownloadConfirmationService. */
internal fun productionStandardVipPreparationPort(
    application: Application,
    runtime: ProductionAuthRuntime = ProductionAuthRuntime.production(application),
    privilege: StandardDownloadPrivilegeAuthority = KugouStandardDownloadPrivilegeAuthority(runtime),
): StandardVipPreparationPort = StandardVipProviderPreparationPort(application, runtime, privilege)

/** The ViewModel and offline integration tests use this exact Standard dependency graph.
 * Each query captures the live account; the graph never caches a logged-in snapshot.
 * Lite's anonymous repository deliberately has no input here. */
internal class StandardVipProductionAssembly(
    privilege: StandardDownloadPrivilegeAuthority,
    sources: DownloadSourceRepository,
    ledger: VipPreparationLedger,
    private val authority: () -> VipPreparationAuthority?,
    port: StandardVipPreparationPort,
    hydrate: suspend (DownloadRequestIdentity, Map<AudioQuality, String>, String?) -> Pair<String, String?>? =
        { _, _, _ -> null },
) {
    val capabilities: DownloadQualityCapabilityRepository = KugouStandardDownloadQualityCapabilityRepository(privilege)
    val preparationEnabled = port.supported
    val transferSources = if (preparationEnabled) PreparedStandardTransferSource(sources, capabilities, authority) else null
    val confirmation = StandardDownloadConfirmationService(
        admissionRepository = DownloadSourceStandardAdmissionRepository(sources),
        sourceRepository = sources,
        ledger = ledger,
        authority = authority,
        isCurrent = { it == authority() },
        targetFor = { song, quality -> resolveVipPreparationTarget(song, quality, capabilities, hydrate) },
        port = port,
        transferSources = transferSources,
        enabledAtAssembly = preparationEnabled,
    )

    suspend fun admitTransfer(
        coordinator: ManagedDownloadCoordinator,
        request: DownloadRequestIdentity,
        presentation: ManagedDownloadPresentationMetadata,
        partial: File,
        timestamp: Long,
    ): ManagedDownloadAdmission {
        val expected = currentCoroutineContext()[StandardTransferAuthorization]
        if (preparationEnabled && request.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD)) {
            val captured = checkNotNull(if (expected == null) authority() else expected.authority) {
                "A current Standard Download account is required before task admission."
            }
            check(captured == authority()) {
                "The captured Standard Download account/session changed before task admission."
            }
            // Direct download/batch entrypoints may not have visited the quality confirmation
            // service. They still need fresh read-only exact authorization, never preparation.
            val guarded = transferSources!!
            val authorized = if (guarded.authorizedAccountNamespace(request) == null) {
                guarded.authorizeExisting(request, captured)
            } else {
                // Preserve the confirmed fingerprint, including exact file size, across durable
                // admission. This read may validate it but may never renew changed metadata.
                guarded.resolve(request) is DownloadSourceResult.Success
            }
            check(authorized) {
                "The exact current-account Download source could not be authorized."
            }
            FourIssuePadDiagnostics.standardDownloadStage(
                FourIssuePadDiagnostics.nextDownloadQueryId(), "D8",
                quality = request.requestedQuality, result = "AUTHORIZED",
            )
            val owner = checkNotNull(transferSources.authorizedAccountNamespace(request)) {
                "Current Standard Download authorization changed before task admission."
            }
            return coordinator.admitTransfer(request, presentation, partial, timestamp, accountNamespace = owner)
        }
        return coordinator.admitTransfer(request, presentation, partial, timestamp)
    }
}
