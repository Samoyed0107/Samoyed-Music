package com.wenking.samoyedmusic.core.lite

import com.google.gson.Gson
import java.util.Locale

/** The original SensorInfo superclass. Null readings are omitted by the original Gson policy. */
open class Lite529DescriptorSensors internal constructor() {
    private val accelerometer = false
    private val accelerometerValue: String? = null
    private val gravity = false
    private val gravityValue: String? = null
    private val gyroscope = false
    private val gyroscopeValue: String? = null
    private val light = false
    private val lightValue: String? = null
    private val magnetic = false
    private val magneticValue: String? = null
    private val orientation = false
    private val orientationValue: String? = null
    private val pressure = false
    private val pressureValue: String? = null
    private val step_counter = false
    private val step_counterValue: String? = null
    private val temperature = false
    private val temperatureValue: String? = null
}

/**
 * Lite 5.2.9 DeviceFingerBean, privacy-denied branch; every member is at the JSON root.
 * Declaration order follows the original DEX/Gson output. No install UUID, Android ID,
 * telephony identity, hardware serial or official application state is an input.
 */
class Lite529RegistrationDescriptor internal constructor(e: LitePublicEnvironment) : Lite529DescriptorSensors() {
    private val availableRamSize = e.availableRamBytes
    private val availableRomSize = e.availableRomBlocks
    private val availableSDSize = e.availableSdBlocks
    private val basebandVer = ""
    private val batteryLevel = e.batteryLevel
    private val batteryStatus = e.batteryStatus
    private val bluetoothAddress: String? = null
    private val bluetoothName: String? = null
    private val board = e.board
    private val bootloader = e.bootloader
    private val brand = e.brand
    private val buildHost = e.buildHost
    private val buildId = e.buildId
    private val buildModel = ""
    private val buildSerial = "unknown"
    private val buildTags = e.buildTags
    private val buildTime = e.buildTime
    private val buildType = e.buildType
    private val buildUser = e.buildUser
    private val channelID = e.channelId
    private val cpuInfo = e.supportedAbis.firstOrNull() ?: e.cpuAbi
    private val cpu_abi = e.cpuAbi
    private val cpu_abi2 = e.cpuAbi2
    private val density = e.density
    private val device = e.device
    private val deviceSoftwareVersion: String? = null
    private val display = e.display
    private val elapsedRealTime = e.elapsedRealtimeMillis / 1000L
    private val emulator = e.fingerprint.startsWith("generic") ||
        e.fingerprint.lowercase(Locale.getDefault()).contains("vbox") ||
        e.fingerprint.lowercase(Locale.getDefault()).contains("test-keys") ||
        e.manufacturer.contains("Genymotion") ||
        (e.brand.startsWith("generic") && e.device.startsWith("generic")) || e.product == "google_sdk"
    private val fingerPrint = e.fingerprint
    private val hardware = e.hardware
    private val imei = ""
    private val imsi = ""
    private val incremental = e.incremental
    private val innerVer = if (e.display.contains(e.incremental)) e.display else e.incremental
    private val inputMethodList = ""
    private val ipAddress: String? = null
    private val language = e.language
    private val linuxCoreVer: String? = null
    private val mac: String? = null
    private val manufacturer = e.manufacturer
    private val netWorkType = 0
    private val networkOperator: String? = null
    private val networkOperatorName: String? = null
    private val phoneType = 0
    private val product = e.product
    private val radioVersion = e.radioVersion
    private val release = e.release
    private val scaledDensity = e.scaledDensity
    private val screenHeight = e.heightPixels
    private val screenWidth = e.widthPixels
    private val sdkInt = e.sdkInt
    private val settingsSerial: String? = null
    private val simCountryIso: String? = null
    private val simOperator: String? = null
    private val simOperatorName: String? = null
    private val simSerialNumber: String? = null
    private val simState = 0
    private val totalRamSize = e.totalRamBytes
    private val totalRomSize = e.totalRomBlocks
    private val totalSDSize = e.totalSdBlocks
    private val uuid = ""
    private val wifiBssid: String? = null
    private val wifiSsid: String? = null
    private val xdpi = e.xdpi
    private val ydpi = e.ydpi
}

object Lite529RegistrationDescriptorBuilder {
    private val gson = Gson()

    fun build(environment: LitePublicEnvironment): Lite529RegistrationDescriptor {
        require(environment.sdkInt >= 26) { "Only the source-backed denied serial branch is supported" }
        require(listOf(environment.density, environment.scaledDensity, environment.xdpi, environment.ydpi).all { it.isFinite() })
        return Lite529RegistrationDescriptor(environment)
    }

    fun serialize(descriptor: Lite529RegistrationDescriptor): String = gson.toJson(descriptor)
}
