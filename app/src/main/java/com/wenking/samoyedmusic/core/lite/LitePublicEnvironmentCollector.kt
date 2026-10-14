package com.wenking.samoyedmusic.core.lite

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import java.util.Locale

/** Public readers used by original DeviceFingerModel; denied identity/services are never queried. */
object LitePublicEnvironmentCollector {
    @Suppress("DEPRECATION")
    fun collect(context: Context): LitePublicEnvironment {
        val metrics = context.resources.displayMetrics
        val memory = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.let {
            runCatching { it.getMemoryInfo(memory) }
        }
        val rom = StatFs(Environment.getDataDirectory().path)
        val sd = if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED)
            StatFs(Environment.getExternalStorageDirectory().path) else null
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return LitePublicEnvironment(
            sdkInt = Build.VERSION.SDK_INT, brand = Build.BRAND, product = Build.PRODUCT,
            device = Build.DEVICE, hardware = Build.HARDWARE, manufacturer = Build.MANUFACTURER,
            model = "", density = metrics.density, widthPixels = metrics.widthPixels, heightPixels = metrics.heightPixels,
            release = Build.VERSION.RELEASE, buildId = Build.ID, display = Build.DISPLAY, fingerprint = Build.FINGERPRINT,
            buildType = Build.TYPE, buildTags = Build.TAGS, buildHost = Build.HOST, buildUser = Build.USER,
            incremental = Build.VERSION.INCREMENTAL, board = Build.BOARD, bootloader = Build.BOOTLOADER,
            buildTime = Build.TIME, cpuAbi = Build.CPU_ABI, cpuAbi2 = Build.CPU_ABI2,
            supportedAbis = Build.SUPPORTED_ABIS.toList(), radioVersion = Build.getRadioVersion(),
            scaledDensity = metrics.scaledDensity, xdpi = metrics.xdpi, ydpi = metrics.ydpi,
            availableRamBytes = memory.availMem, totalRamBytes = memory.totalMem,
            availableRomBlocks = rom.availableBlocks, totalRomBlocks = rom.blockCount,
            availableSdBlocks = sd?.availableBlocks ?: 0, totalSdBlocks = sd?.blockCount ?: 0,
            elapsedRealtimeMillis = SystemClock.elapsedRealtime(),
            batteryLevel = battery?.getIntExtra("level", 0) ?: 0,
            batteryStatus = battery?.getIntExtra("status", -1) ?: 0,
            language = Locale.getDefault().language,
            channelId = Lite529OwnApkChannel.read(context.applicationInfo.sourceDir),
        )
    }
}
