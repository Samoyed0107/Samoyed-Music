package com.wenking.samoyedmusic.feature.localmusic

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Build
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreAudioPermissionContract
import com.wenking.samoyedmusic.feature.video.download.hasVideoDownloadNotificationRuntimePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 30, 31, 32, 33, 35])
class AndroidMediaPermissionCompatibilityTest {
    @Test
    fun localAudioReadsOnlyWithTheOsSpecificPermission() {
        val app: Application = RuntimeEnvironment.getApplication()
        val expected = if (Build.VERSION.SDK_INT < 33) {
            Manifest.permission.READ_EXTERNAL_STORAGE
        } else {
            Manifest.permission.READ_MEDIA_AUDIO
        }
        assertEquals(expected, MediaStoreAudioPermissionContract.requiredPermission)
        shadowOf(app).denyPermissions(expected)
        assertFalse(MediaStoreAudioPermissionContract.isGranted(app))
        shadowOf(app).grantPermissions(expected)
        assertTrue(MediaStoreAudioPermissionContract.isGranted(app))
    }

    @Test
    fun disablingNotificationsOnLegacyDevicesCannotPromptForAnUnknownRuntimePermission() {
        val app: Application = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        if (Build.VERSION.SDK_INT < 33) {
            assertTrue(hasVideoDownloadNotificationRuntimePermission(app))
        } else {
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            assertFalse(hasVideoDownloadNotificationRuntimePermission(app))
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            assertTrue(hasVideoDownloadNotificationRuntimePermission(app))
        }
    }
}
