package com.wenking.samoyedmusic.playback

import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.PlatformLyricsMetadataBridge
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouAuthenticatedSourceRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudFallbackCandidateRepository
import com.wenking.samoyedmusic.data.remote.kugou.KugouRemotePlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.AndroidValidatedNetworkMonitor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.cloud.provider.remote.BackendCloudReadRepository
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.KugouLiteUnifiedPlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.KugouLiteVipSourceResolver
import com.wenking.samoyedmusic.feature.recent.AudioRecentPlaybackRecorder
import com.wenking.samoyedmusic.feature.recent.ProductionPlaybackHistoryRepositoryProvider
import com.wenking.samoyedmusic.feature.player.SharedPlayerLyricsRuntime
import com.wenking.samoyedmusic.playback.oem.BluetoothAudioRouteMonitor
import com.wenking.samoyedmusic.playback.oem.MultiOemLyricsPublisher
import com.wenking.samoyedmusic.playback.oem.shouldProjectLyricTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import com.wenking.samoyedmusic.data.remote.kugou.liteaudio.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

@UnstableApi
internal fun createPlaybackMediaSourceFactory(
    defaultDataSourceFactory: DataSource.Factory,
    registry: DeferredRemoteMediaSourceRegistry,
    explicitlyUnsupportedProtectedVariant: (android.net.Uri) -> Boolean = { false },
): MediaSource.Factory {
    val playbackDataSource = LocalPlaybackDataSourceFactory(
        delegate = defaultDataSourceFactory,
        explicitlyUnsupportedProtectedVariant = explicitlyUnsupportedProtectedVariant,
    )
    val loadErrorPolicy = remoteMediaLoadErrorHandlingPolicy()
    val catalogFactory = DefaultMediaSourceFactory(
        DataSource.Factory { RemoteHttpBodyDataSource(playbackDataSource.createDataSource()) },
    ).setLoadErrorHandlingPolicy(loadErrorPolicy)
    val cloudChildFactory = DefaultMediaSourceFactory(
        CloudSafeMediaDataSourceFactory(),
    ).setLoadErrorHandlingPolicy(loadErrorPolicy)
    return DeferredRemoteMediaSourceFactory(
        delegate = DefaultMediaSourceFactory(playbackDataSource),
        registry = registry,
        catalogChildFactory = catalogFactory,
        cloudChildFactory = cloudChildFactory,
    )
}

@UnstableApi
private fun remoteMediaLoadErrorHandlingPolicy(): LoadErrorHandlingPolicy =
    object : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            when (loadErrorInfo.exception.remoteMediaHttpStatus()) {
                401, 403, 404, 410 -> C.TIME_UNSET
                else -> super.getRetryDelayMsFor(loadErrorInfo)
            }
    }

/** Executable production assembly seam: a Lite source may never receive Standard authority. */
internal data class PlaybackServiceAuthRuntimes(
    val standard: ProductionAuthRuntime,
    val lite: ProductionAuthRuntime,
) {
    init {
        require(standard.sessionNamespace == KugouSessionNamespace.STANDARD)
        require(lite.sessionNamespace == KugouSessionNamespace.LITE)
        require(standard !== lite)
    }
}

internal fun playbackServiceAuthRuntimes(runtimes: ProductionAuthRuntimes?): PlaybackServiceAuthRuntimes? =
    runtimes?.let { PlaybackServiceAuthRuntimes(it.standard, it.lite) }

internal fun playbackServiceCloudContext(
    source: PlaybackSourceContext.PrivateMusicCloudResolution,
    standardContext: AuthenticatedRequestContext?,
    liteContext: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val namespace = source.membershipId.sessionNamespace
    val candidate = when (namespace) {
        KugouSessionNamespace.STANDARD -> standardContext
        KugouSessionNamespace.LITE -> liteContext
        else -> null
    }
    return candidate?.takeIf { context ->
        context.accountIdentity == source.membershipId.accountIdentity &&
            context.sessionNamespace == namespace &&
            context.sessionGeneration.namespace == namespace
    }
}

internal fun playbackServiceCloudFallbackContext(
    entry: PlaybackQueueEntry,
    standardContext: AuthenticatedRequestContext?,
    liteContext: AuthenticatedRequestContext?,
): AuthenticatedRequestContext? {
    val namespace = when (entry.remoteBinding?.provenance?.backendOrNull) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
        null -> return null
    }
    val candidate = when (namespace) {
        KugouSessionNamespace.STANDARD -> standardContext
        KugouSessionNamespace.LITE -> liteContext
        else -> null
    }
    return candidate?.takeIf { context ->
        context.sessionNamespace == namespace &&
            context.sessionGeneration.namespace == namespace
    }
}

/** Registered-device rebinding publishes a runtime context with its dispatch executor. */
internal fun playbackServiceRegisteredLiteDeviceAuthority(
    expected: AuthenticatedRequestContext,
    rebound: AuthenticatedRequestContext,
    published: AuthenticatedRequestContext?,
    revision: Long,
): LitePlaybackAuthAuthority? {
    if (expected.sessionNamespace != KugouSessionNamespace.LITE ||
        rebound.accountIdentity != expected.accountIdentity ||
        rebound.sessionGeneration != expected.sessionGeneration ||
        rebound.sessionNamespace != expected.sessionNamespace ||
        published == null ||
        published.accountIdentity != rebound.accountIdentity ||
        published.sessionGeneration != rebound.sessionGeneration ||
        published.sessionNamespace != rebound.sessionNamespace ||
        published.deviceContext != rebound.deviceContext
    ) return null
    return LitePlaybackAuthAuthority(published, revision)
}

internal data class PlaybackAudioPolicy(val playWithOtherApps: Boolean) {
    val handleAudioFocus: Boolean get() = !playWithOtherApps

    companion object {
        val Default = PlaybackAudioPolicy(playWithOtherApps = true)
    }
}

internal class PlaybackAudioPolicyApplier(
    private val audioAttributes: AudioAttributes,
    private val applyAudioAttributes: (AudioAttributes, Boolean) -> Unit,
) {
    private var appliedPreference: PlaybackAudioPreference? = null

    fun apply(preference: PlaybackAudioPreference) {
        if (appliedPreference == preference) return
        applyAudioAttributes(
            audioAttributes,
            PlaybackAudioPolicy(preference.playWithOtherApps).handleAudioFocus,
        )
        appliedPreference = preference
    }
}

@UnstableApi
internal class PlaybackMediaSessionCallback(
    private val ownPackageName: String,
    private val ownUid: Int,
    private val dispatcher: PlaybackDomainCommandDispatcher,
    private val snapshotProvider: () -> PlaybackEngineSnapshot,
    private val playRequestHandler: () -> Unit = {},
) : MediaSession.Callback {
    private val ownControllers = mutableSetOf<MediaSession.ControllerInfo>()
    private val commandHandler = PlaybackSessionCommandHandler(dispatcher)

    private fun isOwnAppController(controller: MediaSession.ControllerInfo): Boolean =
        PlaybackSessionCommandPolicy.isOwnAppController(
            controllerPackageName = controller.packageName,
            controllerUid = controller.uid,
            packageNameVerified = controller.isPackageNameVerified(),
            ownPackageName = ownPackageName,
            ownUid = ownUid,
        )

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailablePlayerCommands(PlaybackSessionCommandPolicy.safePlayerCommands())
            .setAvailableSessionCommands(
                PlaybackSessionCommandPolicy.sessionCommandsFor(
                    controllerPackageName = controller.packageName,
                    controllerUid = controller.uid,
                    packageNameVerified = controller.isPackageNameVerified(),
                    ownPackageName = ownPackageName,
                    ownUid = ownUid,
                ),
            )
            .build()

    override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
        if (isOwnAppController(controller)) {
            ownControllers += controller
            session.setSessionExtras(controller, PlaybackSessionBundleCodec.encodeSnapshot(snapshotProvider()))
        }
    }

    override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
        ownControllers -= controller
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val action = customCommand.customAction
        val resultCode = when {
            !isOwnAppController(controller) -> SessionResult.RESULT_ERROR_PERMISSION_DENIED
            action !in PlaybackSessionContract.domainActions -> SessionResult.RESULT_ERROR_NOT_SUPPORTED
            commandHandler.handle(action, args) -> SessionResult.RESULT_SUCCESS
            else -> SessionResult.RESULT_ERROR_BAD_VALUE
        }
        return Futures.immediateFuture(SessionResult(resultCode))
    }

    override fun onPlayerInteractionFinished(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        playerCommands: Player.Commands,
    ) {
        onPlayerInteractionFinished(
            playerCommandIds = if (playerCommands.contains(Player.COMMAND_PLAY_PAUSE)) {
                setOf(Player.COMMAND_PLAY_PAUSE)
            } else {
                emptySet()
            },
            finalPlayWhenReady = session.player.playWhenReady,
        )
    }

    internal fun onPlayerInteractionFinished(
        playerCommandIds: Set<Int>,
        finalPlayWhenReady: Boolean,
    ) {
        if (Player.COMMAND_PLAY_PAUSE in playerCommandIds && finalPlayWhenReady) {
            playRequestHandler()
        }
    }

    fun publishSnapshot(session: MediaSession, snapshot: PlaybackEngineSnapshot) {
        val extras = PlaybackSessionBundleCodec.encodeSnapshot(snapshot)
        ownControllers.toList().forEach { controller -> session.setSessionExtras(controller, extras) }
    }

    fun release() {
        ownControllers.clear()
    }
}

internal class PlaybackSessionCommandHandler(
    private val dispatcher: PlaybackDomainCommandDispatcher,
) {
    fun handle(action: String, args: Bundle): Boolean {
        val payload = PlaybackSessionBundleCodec.decodeCommand(action, args) ?: return false
        return dispatcher.dispatch(action, payload)
    }
}

@UnstableApi
class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var coordinator: ServicePlaybackCoordinator? = null
    private var sessionCallback: PlaybackMediaSessionCallback? = null
    private var serviceJob: Job? = null
    private var remoteSourceStateMachine: RemotePlaybackSourceStateMachine? = null
    private var cloudSourceStateMachine: CloudPlaybackSourceStateMachine? = null
    private var oemLyricsPublisher: MultiOemLyricsPublisher? = null
    private var bluetoothAudioRouteMonitor: BluetoothAudioRouteMonitor? = null
    private var colorOsPresentationPlayer: com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer? = null
    private var networkMonitor: AndroidValidatedNetworkMonitor? = null

    override fun onCreate() {
        super.onCreate()
        SharedPlayerLyricsRuntime.attachContext(this)
        check(player == null && mediaSession == null) { "PlaybackService already initialized" }

        val serviceJob = SupervisorJob()
        val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
        val playbackAudioPreferenceOwner = PlaybackAudioPreferenceOwner.production(this)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val remoteMaterializationRegistry = DeferredRemoteMediaSourceRegistry()
        val mediaSourceFactory = createPlaybackMediaSourceFactory(
            defaultDataSourceFactory = DefaultDataSource.Factory(this),
            registry = remoteMaterializationRegistry,
            explicitlyUnsupportedProtectedVariant = contentResolver::isExplicitlyUnsupportedKgmPlaybackVariant,
        )
        val audioEffectPreference = AudioEffectPreferenceOwner.production(this)
        val servicePlayer = ExoPlayer.Builder(this, AudioEffectRenderersFactory(this, audioEffectPreference.preset))
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .also { exoPlayer ->
            exoPlayer.setHandleAudioBecomingNoisy(true)
            if (com.wenking.samoyedmusic.BuildConfig.DEBUG) exoPlayer.addAnalyticsListener(SharedAudioRuntimeDiagnostics())
        }
        val audioPolicyApplier = PlaybackAudioPolicyApplier(
            audioAttributes = audioAttributes,
            applyAudioAttributes = servicePlayer::setAudioAttributes,
        )
        audioPolicyApplier.apply(playbackAudioPreferenceOwner.currentPreference)
        serviceScope.launch {
            playbackAudioPreferenceOwner.preference.collect { preference ->
                audioPolicyApplier.apply(preference)
            }
        }
        val playbackQualityPreferenceOwner = GlobalPlaybackQualityPreferenceOwner.production(this)
        // Local playback must remain usable when this package has no network authority.
        // Do not start account restoration or construct a remotely executable Standard port then.
        val providerNetworkAllowed = checkSelfPermission(android.Manifest.permission.INTERNET) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val playbackAuthRuntimes = playbackServiceAuthRuntimes(
            if (providerNetworkAllowed) ProductionAuthRuntimes.production(application) else null,
        )
        val productionAuthRuntime = playbackAuthRuntimes?.standard
        val liteProductionAuthRuntime = playbackAuthRuntimes?.lite
        val litePurchasedPlaybackEvidenceSource = liteProductionAuthRuntime?.let(::KugouPurchasedPlaybackEvidenceSource)
        val remoteSourceStateMachine = RemotePlaybackSourceStateMachine(
            scope = serviceScope,
            repository = BackendBoundAudioSourceRepository(
                standard = if (productionAuthRuntime == null) com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository {
                    com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult.Failure(
                        com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure.Unavailable("Network authority is unavailable."))
                } else KugouRemotePlaybackSourceRepository(
                    authenticatedSourceDataSource = KugouAuthenticatedSourceRemoteDataSource(
                        KugouAuthenticatedTrackerClient(productionAuthRuntime),
                    ),
                    purchasedPlaybackEvidenceSource = KugouPurchasedPlaybackEvidenceSource(productionAuthRuntime),
                ),
                lite = if (providerNetworkAllowed) {
                    KugouLiteUnifiedPlaybackSourceRepository(
                        freeStandard = KugouLitePlaybackSourceRepository.production(this),
                        vip = KugouLiteVipSourceResolver.production(
                            requireNotNull(liteProductionAuthRuntime),
                            purchasedPlaybackEvidenceSource = litePurchasedPlaybackEvidenceSource,
                        )::resolve,
                        shortVip = KugouLiteVipShortPathResolver.production(
                            requireNotNull(liteProductionAuthRuntime),
                            purchasedPlaybackEvidenceSource = litePurchasedPlaybackEvidenceSource,
                        )::resolve,
                        // Capture both generation and exact auth context before any 529 suspend.
                        sessionGeneration = {
                            requireNotNull(playbackAuthRuntimes).lite.currentSessionGeneration()
                        },
                        authenticatedAttempt = {
                            requireNotNull(playbackAuthRuntimes).lite.mediaAuthAvailability() is
                                com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability.Available
                        },
                        authenticatedContext = {
                            requireNotNull(liteProductionAuthRuntime).authenticatedRequestContext
                        },
                        authAuthorityRevision = {
                            requireNotNull(liteProductionAuthRuntime).currentAuthTransitionRevision()
                        },
                        prepareLiteDeviceWithAuthority = { expectedAuthority, awaitAuthRefresh ->
                            val registration = (application as? com.wenking.samoyedmusic.SamoyedApplication)
                                ?.liteProductionRegistration
                            if (registration == null) {
                                LitePlaybackDevicePreparation(false)
                            } else {
                                val receipt = registration.ensureDeviceInitializedForLiteUseDetailed()
                                val deviceReady = receipt.result in setOf(
                                    com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult.ALREADY_REGISTERED,
                                    com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult.PROVIDER_ACCEPTED,
                                )
                                val migratedAuthority =
                                    if (
                                        awaitAuthRefresh &&
                                        deviceReady &&
                                        expectedAuthority != null &&
                                        expectedAuthority.revision != null
                                    ) {
                                        liteProductionAuthRuntime.recoverAfterLiteDeviceRegistration(
                                            expected = expectedAuthority.context,
                                            expectedRevision = expectedAuthority.revision,
                                            registration = receipt,
                                        )?.let { recovery ->
                                            LitePlaybackAuthAuthority(
                                                recovery.recoveredContext,
                                                recovery.finalRevision.value,
                                                recovery,
                                            )
                                        }
                                    } else if (deviceReady && expectedAuthority != null &&
                                        expectedAuthority.context.deviceContext.dfid != receipt.registeredDfid
                                    ) {
                                        liteProductionAuthRuntime.rebindRegisteredDeviceIfCurrent(
                                            expectedAuthority.context,
                                        )?.let { rebound ->
                                            playbackServiceRegisteredLiteDeviceAuthority(
                                                expectedAuthority.context,
                                                rebound,
                                                liteProductionAuthRuntime.authenticatedRequestContext,
                                                liteProductionAuthRuntime.currentAuthTransitionRevision(),
                                            )
                                        }
                                    } else {
                                        null
                                    }
                                LitePlaybackDevicePreparation(
                                    deviceReady = deviceReady,
                                    authenticatedAuthority = migratedAuthority,
                                    causedRegistration =
                                        !awaitAuthRefresh &&
                                            receipt.result ==
                                                com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult.PROVIDER_ACCEPTED,
                                )
                            }
                        },
                    )
                } else {
                    KugouLitePlaybackSourceRepository.offline(this)
                },
            ),
            requestedQualityProvider = { playbackQualityPreferenceOwner.currentPreference.audioQuality },
        )
        val cloudSourceStateMachine = CloudPlaybackSourceStateMachine(
            scope = serviceScope,
            repository = com.wenking.samoyedmusic.data.remote.kugou.BackendCloudPlaybackSourceRepository(
                standard = com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository(
                    isCurrent = { playbackAuthRuntimes?.standard?.isCurrent(it) == true },
                    expectedNamespace = KugouSessionNamespace.STANDARD,
                ),
                lite = com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository(
                    isCurrent = { playbackAuthRuntimes?.lite?.isCurrent(it) == true },
                    expectedNamespace = KugouSessionNamespace.LITE,
                    requestFactory = { ref -> com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest(ref) },
                ),
            ),
            contextProvider = { productionAuthRuntime?.authenticatedRequestContext },
            sourceContextProvider = { source ->
                playbackServiceCloudContext(
                    source = source,
                    standardContext = playbackAuthRuntimes?.standard?.authenticatedRequestContext,
                    liteContext = playbackAuthRuntimes?.lite?.authenticatedRequestContext,
                )
            },
        )
        val remoteCloudFallbackOrchestrator = RemoteCloudFallbackOrchestrator(
            scope = serviceScope,
            candidateRepository = KugouCloudFallbackCandidateRepository(BackendCloudReadRepository()),
            contextProvider = { entry ->
                playbackServiceCloudFallbackContext(
                    entry = entry,
                    standardContext = playbackAuthRuntimes?.standard?.authenticatedRequestContext,
                    liteContext = playbackAuthRuntimes?.lite?.authenticatedRequestContext,
                )
            },
            cloudSourceStateMachine = cloudSourceStateMachine,
        )
        playbackAuthRuntimes?.let { runtimes ->
            serviceScope.launch {
                runtimes.standard.state.collect {
                    remoteCloudFallbackOrchestrator.onAuthorityChanged()
                    cloudSourceStateMachine.onAuthChanged()
                }
            }
            serviceScope.launch {
                runtimes.lite.state.collect {
                    remoteCloudFallbackOrchestrator.onAuthorityChanged()
                    cloudSourceStateMachine.onAuthChanged()
                }
            }
        }
        val playbackNetworkMonitor = if (providerNetworkAllowed &&
            checkSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) AndroidValidatedNetworkMonitor(application, includeValidatedHandoffs = true) else null
        val serviceCoordinator = ServicePlaybackCoordinator(
            engine = Media3PlaybackEngine(servicePlayer),
            modePreferenceStore = SharedPreferencesPlaybackModePreferenceStore(this),
            sessionPersistence = AudioSessionPersistence.production(this),
            remoteSourceStateMachine = remoteSourceStateMachine,
            remoteMaterializationRegistry = remoteMaterializationRegistry,
            cloudSourceStateMachine = cloudSourceStateMachine,
            remoteCloudFallbackOrchestrator = remoteCloudFallbackOrchestrator,
            publishDestructiveAuthority = PlaybackServiceOccurrenceAuthority::publish,
            postRemoteRecovery = { recover ->
                serviceScope.launch {
                    yield() // Let Media3 finish delivering the failed state and releasing the old source.
                    recover()
                }
            },
            hasValidatedNetwork = { playbackNetworkMonitor?.hasValidatedNetwork() == true },
        )
        playbackNetworkMonitor?.start {
            serviceScope.launch {
                if (playbackNetworkMonitor.hasValidatedNetwork()) serviceCoordinator.onValidatedNetworkAvailable()
            }
        }
        serviceScope.launch {
            while (true) {
                delay(250)
                serviceCoordinator.sampleAndExpireRemoteSources()
            }
        }
        val sessionCallback = PlaybackMediaSessionCallback(
            ownPackageName = packageName,
            ownUid = applicationInfo.uid,
            dispatcher = PlaybackDomainCommandDispatcher(serviceCoordinator),
            snapshotProvider = { serviceCoordinator.snapshot },
            playRequestHandler = serviceCoordinator::onPlayRequested,
        )
        // A single presentation wrapper exposes whole-document lyrics through MediaSession
        // on every build/device without replacing the real ExoPlayer's deferred media sources.
        val colorOsPresentation = com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer(
            servicePlayer,
            deferPrepare = serviceCoordinator::shouldDeferNativePrepare,
            onPauseRequested = serviceCoordinator::onPauseRequested,
            pauseBeforeStop = serviceCoordinator::isOrdinaryRemotePlayback,
            onStopRequested = serviceCoordinator::onStopRequested,
            manualNavigation = serviceCoordinator::navigateManually,
        )
        val serviceSession = MediaSession.Builder(this, colorOsPresentation)
            .setCallback(sessionCallback)
            .build()
        val systemLyricsPreferenceOwner = SystemLyricsPreferenceOwner.production(this)
        val bluetoothRouteMonitor = BluetoothAudioRouteMonitor(this)
        fun syncPlatformMetadata(force: Boolean) {
            runCatching {
                val (item, metadata) = colorOsPresentation.currentPresentedItemAndMetadata() ?: return@runCatching
                PlatformLyricsMetadataBridge.syncCurrentMetadata(serviceSession, item, metadata, force)
            }
        }
        fun updateTitleProjectionPolicy() {
            runCatching {
                colorOsPresentation.setTitleProjectionEnabled(
                    shouldProjectLyricTitle(
                        preference = systemLyricsPreferenceOwner.currentPreference,
                        bluetoothAudioConnected = bluetoothRouteMonitor.isBluetoothConnected(),
                    ),
                )
            }
        }
        colorOsPresentation.setPlatformMetadataSyncListener(::syncPlatformMetadata)
        updateTitleProjectionPolicy()
        bluetoothRouteMonitor.start { updateTitleProjectionPolicy() }
        serviceScope.launch {
            systemLyricsPreferenceOwner.preference.collect { updateTitleProjectionPolicy() }
        }
        val recentPlaybackRecorder = AudioRecentPlaybackRecorder(
            ProductionPlaybackHistoryRepositoryProvider.get(this),
        )
        val oemLyricsPublisher = MultiOemLyricsPublisher(
            context = this,
            player = servicePlayer,
            playerLyrics = SharedPlayerLyricsRuntime.playerLyrics,
            scope = serviceScope,
            colorOsLineObserver = colorOsPresentation::updateLyricLine,
            descriptionLineObserver = colorOsPresentation::updateDescriptionLyricLine,
            colorOsDocumentObserver = colorOsPresentation::updateLyricDocument,
            colorOsDocumentReapplyObserver = colorOsPresentation::republishCurrentLyricDocument,
        )
        serviceCoordinator.setSnapshotObserver { snapshot ->
            colorOsPresentation.updateRecoveringRemoteOccurrence(
                serviceCoordinator.deferredSeekOccurrenceId()?.value
                    ?: serviceCoordinator.freshRemoteRecoveryOccurrenceId()?.value,
                serviceCoordinator.isFreshRemoteRecoveryInProgress(),
            )
            recentPlaybackRecorder.onSnapshot(snapshot)
            sessionCallback.publishSnapshot(serviceSession, snapshot)
            oemLyricsPublisher.onPlaybackSnapshot(snapshot)
            if (systemLyricsPreferenceOwner.currentPreference.carBluetoothLyrics) {
                updateTitleProjectionPolicy()
            }
            syncPlatformMetadata(false)
        }

        serviceScope.launch {
            AudioSessionPersistence.production(this@PlaybackService).read()?.let(serviceCoordinator::restoreSessionIfEmpty)
        }

        player = servicePlayer
        coordinator = serviceCoordinator
        mediaSession = serviceSession
        this.sessionCallback = sessionCallback
        this.serviceJob = serviceJob
        this.remoteSourceStateMachine = remoteSourceStateMachine
        this.cloudSourceStateMachine = cloudSourceStateMachine
        this.oemLyricsPublisher = oemLyricsPublisher
        this.bluetoothAudioRouteMonitor = bluetoothRouteMonitor
        this.colorOsPresentationPlayer = colorOsPresentation
        networkMonitor = playbackNetworkMonitor
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        networkMonitor?.stop()
        networkMonitor = null
        bluetoothAudioRouteMonitor?.stop()
        bluetoothAudioRouteMonitor = null
        colorOsPresentationPlayer?.setPlatformMetadataSyncListener(null)
        colorOsPresentationPlayer = null
        oemLyricsPublisher?.close()
        oemLyricsPublisher = null
        cloudSourceStateMachine?.release()
        cloudSourceStateMachine = null
        remoteSourceStateMachine?.release()
        remoteSourceStateMachine = null
        serviceJob?.cancel()
        serviceJob = null
        coordinator?.release()
        coordinator = null
        sessionCallback?.release()
        sessionCallback = null
        mediaSession?.release()
        mediaSession = null
        player?.release()
        player = null
        super.onDestroy()
    }
}
