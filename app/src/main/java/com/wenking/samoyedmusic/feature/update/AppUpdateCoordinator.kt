package com.wenking.samoyedmusic.feature.update

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class AppUpdateManualFeedback(
    val id: Long,
    val message: String,
)

@Immutable
data class AppUpdateUiState(
    val availableUpdateDialog: RemoteAppVersion? = null,
    val isManualCheckInProgress: Boolean = false,
    val manualFeedback: AppUpdateManualFeedback? = null,
)

interface AppUpdateController {
    val uiState: StateFlow<AppUpdateUiState>
    fun triggerAutoCheckIfNeeded()
    fun checkManually()
    fun dismissUpdateDialog()
    fun onDownloadActionTriggered()
    fun consumeManualFeedback(id: Long)
}

class AppUpdateCoordinator(
    private val installedVersionCodeProvider: () -> Long,
    private val remoteDataSource: AppUpdateRemoteDataSource,
    private val throttleStore: AppUpdateThrottleStore,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : AppUpdateController {
    constructor(
        installedVersionCode: Long,
        remoteDataSource: AppUpdateRemoteDataSource,
        throttleStore: AppUpdateThrottleStore,
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        clockMillis: () -> Long = System::currentTimeMillis,
    ) : this(
        installedVersionCodeProvider = { installedVersionCode },
        remoteDataSource = remoteDataSource,
        throttleStore = throttleStore,
        scope = scope,
        ioDispatcher = ioDispatcher,
        clockMillis = clockMillis,
    )

    private val autoCheckAttemptedThisLaunch = AtomicBoolean(false)
    private var dismissedVersionCodeThisLaunch: Long? = null
    private var autoCheckJob: Job? = null
    private var manualCheckJob: Job? = null
    private var nextFeedbackId: Long = 0L

    private val mutableUiState = MutableStateFlow(AppUpdateUiState())
    override val uiState: StateFlow<AppUpdateUiState> = mutableUiState.asStateFlow()

    override fun triggerAutoCheckIfNeeded() {
        if (!autoCheckAttemptedThisLaunch.compareAndSet(false, true)) return
        autoCheckJob = scope.launch {
            val lastSuccessAt = withContext(ioDispatcher) {
                throttleStore.readLastSuccessfulAutoCheckAtMillis()
            }
            if (!shouldRunAutoUpdateCheck(lastSuccessAt, clockMillis())) return@launch

            when (val result = remoteDataSource.fetchLatestVersion()) {
                is AppUpdateFetchResult.Failure -> Unit
                is AppUpdateFetchResult.Success -> {
                    val installedVersionCode = withContext(ioDispatcher) {
                        throttleStore.recordSuccessfulAutoCheck(clockMillis())
                        installedVersionCodeProvider()
                    }
                    if (isRemoteVersionNewer(result.remote.versionCode, installedVersionCode) &&
                        dismissedVersionCodeThisLaunch != result.remote.versionCode
                    ) {
                        mutableUiState.update { state ->
                            if (state.availableUpdateDialog?.versionCode == result.remote.versionCode) {
                                state
                            } else {
                                state.copy(availableUpdateDialog = result.remote)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun checkManually() {
        if (manualCheckJob?.isActive == true) return
        autoCheckJob?.cancel()
        autoCheckJob = null
        autoCheckAttemptedThisLaunch.set(true)

        mutableUiState.update { it.copy(isManualCheckInProgress = true) }
        manualCheckJob = scope.launch {
            try {
                when (val result = remoteDataSource.fetchLatestVersion()) {
                    is AppUpdateFetchResult.Failure -> {
                        publishManualFeedback(MANUAL_CHECK_FAILURE_MESSAGE)
                    }
                    is AppUpdateFetchResult.Success -> {
                        val installedVersionCode = withContext(ioDispatcher) {
                            installedVersionCodeProvider()
                        }
                        if (isRemoteVersionNewer(result.remote.versionCode, installedVersionCode)) {
                            mutableUiState.update {
                                it.copy(availableUpdateDialog = result.remote)
                            }
                        } else {
                            publishManualFeedback(MANUAL_CHECK_UP_TO_DATE_MESSAGE)
                        }
                    }
                }
            } finally {
                mutableUiState.update { it.copy(isManualCheckInProgress = false) }
            }
        }
    }

    override fun dismissUpdateDialog() {
        val current = mutableUiState.value.availableUpdateDialog
        if (current != null) {
            dismissedVersionCodeThisLaunch = current.versionCode
        }
        mutableUiState.update { it.copy(availableUpdateDialog = null) }
    }

    override fun onDownloadActionTriggered() {
        val current = mutableUiState.value.availableUpdateDialog
        if (current != null) {
            dismissedVersionCodeThisLaunch = current.versionCode
        }
        mutableUiState.update { it.copy(availableUpdateDialog = null) }
    }

    override fun consumeManualFeedback(id: Long) {
        mutableUiState.update { state ->
            if (state.manualFeedback?.id == id) state.copy(manualFeedback = null) else state
        }
    }

    private fun publishManualFeedback(message: String) {
        val feedback = AppUpdateManualFeedback(
            id = ++nextFeedbackId,
            message = message,
        )
        mutableUiState.update { it.copy(manualFeedback = feedback) }
    }

    companion object {
        const val MANUAL_CHECK_UP_TO_DATE_MESSAGE: String = "当前已是最新版本"
        const val MANUAL_CHECK_FAILURE_MESSAGE: String = "检查失败，请稍后重试"
    }
}

class AppUpdateRootViewModel(
    application: Application,
) : AndroidViewModel(application), AppUpdateController {
    private val coordinator = AppUpdateCoordinator(
        installedVersionCodeProvider = { installedAppVersionCode(application) },
        remoteDataSource = OkHttpAppUpdateRemoteDataSource(),
        throttleStore = SharedPreferencesAppUpdateThrottleStore(application),
        scope = viewModelScope,
    )

    override val uiState: StateFlow<AppUpdateUiState> = coordinator.uiState

    override fun triggerAutoCheckIfNeeded() = coordinator.triggerAutoCheckIfNeeded()

    override fun checkManually() = coordinator.checkManually()

    override fun dismissUpdateDialog() = coordinator.dismissUpdateDialog()

    override fun onDownloadActionTriggered() = coordinator.onDownloadActionTriggered()

    override fun consumeManualFeedback(id: Long) = coordinator.consumeManualFeedback(id)
}
