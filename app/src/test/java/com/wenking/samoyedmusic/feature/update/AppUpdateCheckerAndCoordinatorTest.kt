package com.wenking.samoyedmusic.feature.update

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.BuildConfig
import com.sun.net.httpserver.HttpServer
import com.wenking.samoyedmusic.feature.settings.SettingsDocumentId
import com.wenking.samoyedmusic.feature.settings.settingsDocument
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUpdateCheckerAndCoordinatorTest {

    private class InMemoryThrottleStore(
        private var storedTimestamp: Long? = null,
    ) : AppUpdateThrottleStore {
        val recordedTimestamps = mutableListOf<Long>()

        override fun readLastSuccessfulAutoCheckAtMillis(): Long? = storedTimestamp

        override fun recordSuccessfulAutoCheck(timestampMillis: Long) {
            storedTimestamp = timestampMillis
            recordedTimestamps += timestampMillis
        }
    }

    private class CountingRemoteDataSource(
        private val provider: suspend () -> AppUpdateFetchResult,
    ) : AppUpdateRemoteDataSource {
        val requestCount = AtomicInteger(0)

        override suspend fun fetchLatestVersion(): AppUpdateFetchResult {
            requestCount.incrementAndGet()
            return provider()
        }
    }

    @Test
    fun repositoryVersionManifestRetainsPublishedBeta2BeforeCandidateRelease() {
        val repoRoot = File(System.getProperty("user.dir") ?: ".").let { cwd ->
            if (File(cwd, "update/version.json").exists()) cwd else cwd.parentFile
        }
        val manifestFile = File(repoRoot, "update/version.json")
        assertTrue("Expected update/version.json at ${manifestFile.absolutePath}", manifestFile.exists())

        val parsed = parseRemoteAppVersion(manifestFile.readText())
        assertNotNull("update/version.json must be valid JSON matching contract", parsed)
        assertEquals(2L, parsed!!.versionCode)
        assertEquals("1.0.0-beta.2", parsed.versionName)
        assertEquals("v1.0.0-beta.2", parsed.displayVersionName)
        assertTrue(parsed.releaseNotes.isNotEmpty())
        assertEquals(3, BuildConfig.VERSION_CODE)
        assertEquals("1.0.0-beta.3", BuildConfig.VERSION_NAME)
        assertEquals("com.wenking.samoyedmusic", BuildConfig.APPLICATION_ID)
        assertFalse(isRemoteVersionNewer(parsed.versionCode, installedVersionCode = BuildConfig.VERSION_CODE.toLong()))
    }

    @Test
    fun versionComparisonUsesNumericVersionCodeOnly() {
        assertFalse(isRemoteVersionNewer(remoteVersionCode = 1L, installedVersionCode = 1L))
        assertTrue(isRemoteVersionNewer(remoteVersionCode = 2L, installedVersionCode = 1L))
        assertFalse(isRemoteVersionNewer(remoteVersionCode = 1L, installedVersionCode = 2L))
        // Numeric comparison must treat 10 > 9 even though "10" < "9" lexicographically.
        assertTrue(isRemoteVersionNewer(remoteVersionCode = 10L, installedVersionCode = 9L))
    }

    @Test
    fun parseRemoteAppVersionRejectsInvalidOrMalformedJson() {
        val invalidPayloads = listOf(
            "",
            "   ",
            "not-json",
            "[]",
            """{"versionName":"1.0.0-beta.2","releaseNotes":[]}""",
            """{"versionCode":"2","versionName":"1.0.0-beta.2","releaseNotes":[]}""",
            """{"versionCode":1.5,"versionName":"1.0.0-beta.2","releaseNotes":[]}""",
            """{"versionCode":0,"versionName":"1.0.0-beta.2","releaseNotes":[]}""",
            """{"versionCode":-3,"versionName":"1.0.0-beta.2","releaseNotes":[]}""",
            """{"versionCode":2,"versionName":"","releaseNotes":[]}""",
            """{"versionCode":2,"versionName":"1.0.0-beta.2","releaseNotes":"not-array"}""",
            """{"versionCode":2,"versionName":"1.0.0-beta.2","releaseNotes":[123]}""",
        )
        invalidPayloads.forEach { payload ->
            assertNull("Expected null for invalid payload: $payload", parseRemoteAppVersion(payload))
        }

        val valid = parseRemoteAppVersion(
            """{"versionCode":2,"versionName":"1.0.0-beta.2","releaseNotes":["修复播放异常","优化平板界面"]}""",
        )
        assertNotNull(valid)
        assertEquals(2L, valid!!.versionCode)
        assertEquals("1.0.0-beta.2", valid.versionName)
        assertEquals("v1.0.0-beta.2", valid.displayVersionName)
        assertEquals(listOf("修复播放异常", "优化平板界面"), valid.releaseNotes)
    }

    @Test
    fun autoCheck_remoteEqualOrLower_doesNotShowDialog() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storeEqual = InMemoryThrottleStore()
        val remoteEqual = CountingRemoteDataSource {
            AppUpdateFetchResult.Success(RemoteAppVersion(versionCode = 1L, versionName = "1.0.0-beta.1"))
        }
        val coordinatorEqual = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = remoteEqual,
            throttleStore = storeEqual,
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { 1_000_000L },
        )
        coordinatorEqual.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(1, remoteEqual.requestCount.get())
        assertNull(coordinatorEqual.uiState.value.availableUpdateDialog)
        assertNull(coordinatorEqual.uiState.value.manualFeedback)
        assertEquals(listOf(1_000_000L), storeEqual.recordedTimestamps)

        val storeLower = InMemoryThrottleStore()
        val remoteLower = CountingRemoteDataSource {
            AppUpdateFetchResult.Success(RemoteAppVersion(versionCode = 1L, versionName = "1.0.0-beta.1"))
        }
        val coordinatorLower = AppUpdateCoordinator(
            installedVersionCode = 3L,
            remoteDataSource = remoteLower,
            throttleStore = storeLower,
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { 2_000_000L },
        )
        coordinatorLower.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(1, remoteLower.requestCount.get())
        assertNull(coordinatorLower.uiState.value.availableUpdateDialog)
    }

    @Test
    fun autoCheck_remoteHigher_showsDialogAndRespectsLaterAndDownloadDismissal() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = InMemoryThrottleStore()
        val nextRelease = RemoteAppVersion(
            versionCode = 2L,
            versionName = "1.0.0-beta.2",
            releaseNotes = listOf("优化云盘播放稳定性", "改进平板弹窗布局"),
        )
        val remote = CountingRemoteDataSource { AppUpdateFetchResult.Success(nextRelease) }
        var now = 10_000_000L
        val coordinator = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = remote,
            throttleStore = store,
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { now },
        )

        coordinator.triggerAutoCheckIfNeeded()
        // Repeated trigger calls (e.g. recomposition / layout switch) must not re-fetch.
        coordinator.triggerAutoCheckIfNeeded()
        advanceUntilIdle()

        assertEquals(1, remote.requestCount.get())
        assertEquals(nextRelease, coordinator.uiState.value.availableUpdateDialog)

        // Tap "稍后再说"
        coordinator.dismissUpdateDialog()
        assertNull(coordinator.uiState.value.availableUpdateDialog)

        // Same launch must not re-check or re-show automatically
        coordinator.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(1, remote.requestCount.get())
        assertNull(coordinator.uiState.value.availableUpdateDialog)

        // Manual check still works and shows the dialog again; tapping "前往下载" dismisses it
        coordinator.checkManually()
        advanceUntilIdle()
        assertEquals(2, remote.requestCount.get())
        assertEquals(nextRelease, coordinator.uiState.value.availableUpdateDialog)

        coordinator.onDownloadActionTriggered()
        assertNull(coordinator.uiState.value.availableUpdateDialog)
        // Returning from browser triggers no new check or dialog
        coordinator.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(2, remote.requestCount.get())
        assertNull(coordinator.uiState.value.availableUpdateDialog)
    }

    @Test
    fun twelveHourThrottle_blocksWithinWindowAndAllowsAtTwelveHoursAcrossLaunches() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = RuntimeEnvironment.getApplication()
        val store = SharedPreferencesAppUpdateThrottleStore(context)
        context.getSharedPreferences(SharedPreferencesAppUpdateThrottleStore.PREFERENCES_NAME, 0)
            .edit().clear().commit()

        val remote = CountingRemoteDataSource {
            AppUpdateFetchResult.Success(
                RemoteAppVersion(versionCode = 2L, versionName = "1.0.0-beta.2", releaseNotes = listOf("新功能")),
            )
        }
        var now = 100_000_000L

        // Launch 1: no prior record -> checks and persists timestamp
        val launch1 = AppUpdateCoordinator(1L, remote, store, this, dispatcher) { now }
        launch1.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(1, remote.requestCount.get())
        assertNotNull(launch1.uiState.value.availableUpdateDialog)
        launch1.dismissUpdateDialog()

        // Launch 2: 11h 59m 59s later (fresh store simulating process restart) -> throttled
        now += AppUpdateContract.AUTO_CHECK_INTERVAL_MILLIS - 1_000L
        val launch2 = AppUpdateCoordinator(1L, remote, SharedPreferencesAppUpdateThrottleStore(context), this, dispatcher) { now }
        launch2.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(1, remote.requestCount.get())
        assertNull(launch2.uiState.value.availableUpdateDialog)

        // Manual check during throttle window is NOT blocked
        launch2.checkManually()
        advanceUntilIdle()
        assertEquals(2, remote.requestCount.get())
        assertNotNull(launch2.uiState.value.availableUpdateDialog)

        // Launch 3: full 12h after Launch 1 -> allowed again and can remind again
        now += 1_000L
        val launch3 = AppUpdateCoordinator(1L, remote, SharedPreferencesAppUpdateThrottleStore(context), this, dispatcher) { now }
        launch3.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals(3, remote.requestCount.get())
        assertNotNull(launch3.uiState.value.availableUpdateDialog)
    }

    @Test
    fun autoCheckFailure_isSilentAndDoesNotRecordThrottleAndDoesNotRetryInSameLaunch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = InMemoryThrottleStore()
        val remote = CountingRemoteDataSource { AppUpdateFetchResult.Failure }
        val coordinator = AppUpdateCoordinator(1L, remote, store, this, dispatcher) { 50_000L }

        coordinator.triggerAutoCheckIfNeeded()
        coordinator.triggerAutoCheckIfNeeded()
        advanceUntilIdle()

        assertEquals(1, remote.requestCount.get())
        assertNull(coordinator.uiState.value.availableUpdateDialog)
        assertNull(coordinator.uiState.value.manualFeedback)
        assertTrue("Failed auto-check must not persist success timestamp", store.recordedTimestamps.isEmpty())
    }

    @Test
    fun manualCheck_reportsUpToDateAndFailureFeedbackClearly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val upToDateCoordinator = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = CountingRemoteDataSource {
                AppUpdateFetchResult.Success(RemoteAppVersion(1L, "1.0.0-beta.1"))
            },
            throttleStore = InMemoryThrottleStore(storedTimestamp = 100L),
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { 200L },
        )
        upToDateCoordinator.checkManually()
        advanceUntilIdle()
        assertNull(upToDateCoordinator.uiState.value.availableUpdateDialog)
        assertEquals(
            AppUpdateCoordinator.MANUAL_CHECK_UP_TO_DATE_MESSAGE,
            upToDateCoordinator.uiState.value.manualFeedback?.message,
        )

        val failureCoordinator = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = CountingRemoteDataSource { AppUpdateFetchResult.Failure },
            throttleStore = InMemoryThrottleStore(storedTimestamp = 100L),
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { 200L },
        )
        failureCoordinator.checkManually()
        advanceUntilIdle()
        assertNull(failureCoordinator.uiState.value.availableUpdateDialog)
        assertEquals(
            AppUpdateCoordinator.MANUAL_CHECK_FAILURE_MESSAGE,
            failureCoordinator.uiState.value.manualFeedback?.message,
        )
    }

    @Test
    fun okHttpRemoteDataSource_verifiesHttpSuccess404InvalidJsonTimeoutAndZeroCredentialHeaders() = runTest {
        val capturedHeaders = AtomicReference<Map<String, List<String>>>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/ok") { exchange ->
            capturedHeaders.set(exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.toList() })
            val body = """{"versionCode":2,"versionName":"1.0.0-beta.2","releaseNotes":["修复本地扫描","优化界面细节"]}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/not-found") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.createContext("/bad-json") { exchange ->
            val body = "{broken-json".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/slow") { exchange ->
            try {
                Thread.sleep(600L)
                val body = """{"versionCode":2,"versionName":"1.0.0-beta.2","releaseNotes":[]}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } catch (_: Exception) {
                exchange.close()
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val fastTimeoutClient = OkHttpClient.Builder()
                .connectTimeout(200, TimeUnit.MILLISECONDS)
                .readTimeout(200, TimeUnit.MILLISECONDS)
                .callTimeout(250, TimeUnit.MILLISECONDS)
                .build()

            val okResult = OkHttpAppUpdateRemoteDataSource("$base/ok", fastTimeoutClient).fetchLatestVersion()
            assertTrue(okResult is AppUpdateFetchResult.Success)
            val remote = (okResult as AppUpdateFetchResult.Success).remote
            assertEquals(2L, remote.versionCode)
            assertEquals("1.0.0-beta.2", remote.versionName)
            assertEquals(listOf("修复本地扫描", "优化界面细节"), remote.releaseNotes)

            // Verify zero credentials, cookies, or Kugou signatures were sent
            val headers = capturedHeaders.get()
            assertNotNull(headers)
            assertFalse("Must not send Authorization header", headers.containsKey("authorization"))
            assertFalse("Must not send Cookie header", headers.containsKey("cookie"))
            assertFalse("Must not send dfid header", headers.keys.any { "dfid" in it || "token" in it || "kugou" in it })

            assertEquals(
                AppUpdateFetchResult.Failure,
                OkHttpAppUpdateRemoteDataSource("$base/not-found", fastTimeoutClient).fetchLatestVersion(),
            )
            assertEquals(
                AppUpdateFetchResult.Failure,
                OkHttpAppUpdateRemoteDataSource("$base/bad-json", fastTimeoutClient).fetchLatestVersion(),
            )
            assertEquals(
                AppUpdateFetchResult.Failure,
                OkHttpAppUpdateRemoteDataSource("$base/slow", fastTimeoutClient).fetchLatestVersion(),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun releasesIntentPointsToExactGithubReleasesUrl() {
        val intent = buildAppUpdateReleasesIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(AppUpdateContract.RELEASES_URL, intent.dataString)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(
            "https://github.com/Samoyed0107/Samoyed-Music/releases",
            AppUpdateContract.RELEASES_URL,
        )
        assertEquals(
            "https://raw.githubusercontent.com/Samoyed0107/Samoyed-Music/main/update/version.json",
            AppUpdateContract.MANIFEST_URL,
        )
    }

    @Test
    fun versionSettingsDocumentRemovesOutdatedNoUpdateCheckStatement() {
        val doc = settingsDocument(SettingsDocumentId.Version, "1.0.0-beta.1")
        val combined = doc.paragraphs.joinToString("\n")
        assertFalse(combined.contains("不提供检查更新"))
        assertTrue(combined.contains("检查更新"))
        assertTrue(combined.contains("GitHub Releases"))
    }

    private class RetainedUpdateTestViewModel(
        private val remote: AppUpdateRemoteDataSource,
        private val store: AppUpdateThrottleStore,
    ) : ViewModel() {
        val coordinator = AppUpdateCoordinator(
            installedVersionCode = 1L,
            remoteDataSource = remote,
            throttleStore = store,
            scope = viewModelScope,
            ioDispatcher = Dispatchers.Main.immediate,
            clockMillis = { 10_000L },
        )
    }

    @Test
    fun throttledLaunch_doesNotConstructOkHttpClientOrReadPackageManagerEagerly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val clientCreated = AtomicInteger(0)
        val versionCodeRead = AtomicInteger(0)
        val remote = OkHttpAppUpdateRemoteDataSource(
            manifestUrl = "http://127.0.0.1:1/unused",
            clientProvider = {
                clientCreated.incrementAndGet()
                OkHttpClient()
            },
        )
        val store = InMemoryThrottleStore(storedTimestamp = 1_000_000L)
        val coordinator = AppUpdateCoordinator(
            installedVersionCodeProvider = {
                versionCodeRead.incrementAndGet()
                1L
            },
            remoteDataSource = remote,
            throttleStore = store,
            scope = this,
            ioDispatcher = dispatcher,
            clockMillis = { 1_000_000L + 60_000L },
        )
        assertEquals(0, clientCreated.get())
        assertEquals(0, versionCodeRead.get())

        coordinator.triggerAutoCheckIfNeeded()
        advanceUntilIdle()
        assertEquals("Throttled startup must not initialize OkHttpClient", 0, clientCreated.get())
        assertEquals("Throttled startup must not query PackageManager versionCode", 0, versionCodeRead.get())
    }

    @Test
    fun activityRecreation_retainsViewModelAndDoesNotDuplicateCheckOrDialog() {
        val requests = AtomicInteger(0)
        val release = RemoteAppVersion(2L, "1.0.0-beta.2", listOf("修复问题"))
        val remote = object : AppUpdateRemoteDataSource {
            override suspend fun fetchLatestVersion(): AppUpdateFetchResult {
                requests.incrementAndGet()
                return AppUpdateFetchResult.Success(release)
            }
        }
        val store = InMemoryThrottleStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                RetainedUpdateTestViewModel(remote, store) as T
        }

        val controller = org.robolectric.Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val vmBefore = ViewModelProvider(controller.get(), factory)[RetainedUpdateTestViewModel::class.java]
        vmBefore.coordinator.triggerAutoCheckIfNeeded()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertEquals(1, requests.get())
        assertEquals(release, vmBefore.coordinator.uiState.value.availableUpdateDialog)

        // Dismiss via "稍后再说", then recreate Activity (configuration change / layout switch)
        vmBefore.coordinator.dismissUpdateDialog()
        assertNull(vmBefore.coordinator.uiState.value.availableUpdateDialog)

        controller.configurationChange()
        val vmAfter = ViewModelProvider(controller.get(), factory)[RetainedUpdateTestViewModel::class.java]
        assertTrue("Expected ViewModel retained across configuration change", vmBefore === vmAfter)
        vmAfter.coordinator.triggerAutoCheckIfNeeded()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertEquals("Activity recreation must not trigger duplicate HTTP request", 1, requests.get())
        assertNull("Activity recreation must not re-show dismissed dialog", vmAfter.coordinator.uiState.value.availableUpdateDialog)
    }
}
