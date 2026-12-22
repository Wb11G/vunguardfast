package com.vendguard.sdk.diagnostics

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.format.Formatter
import com.vendguard.sdk.VendGuardTelemetryCollector
import com.vendguard.sdk.VendGuardStorageHealthCollector
import com.vendguard.sdk.device.DeviceBatteryPresence

internal data class FeatureReport(val label: String, val available: Boolean?, val detail: String = "") {
    fun status(): String = when (available) {
        true -> "Tersedia"
        false -> "Tidak tersedia"
        null -> "Belum dapat diperiksa"
    }
}

internal class DiagnosticHardware(private val context: Context) {
    val sensorManager: SensorManager? get() = context.getSystemService(SensorManager::class.java)
    val cameraManager: CameraManager? get() = context.getSystemService(CameraManager::class.java)
    private val packageManager get() = context.packageManager

    fun feature(name: String): Boolean = packageManager.hasSystemFeature(name)
    fun sensor(type: Int): Sensor? = runCatching { sensorManager?.getDefaultSensor(type) }.getOrNull()

    fun allSensors(): List<Sensor> =
        runCatching { sensorManager?.getSensorList(Sensor.TYPE_ALL).orEmpty() }.getOrDefault(emptyList())

    fun isAvailable(test: DiagnosticTest): Boolean? = when (test) {
        DiagnosticTest.PROXIMITY -> sensor(Sensor.TYPE_PROXIMITY) != null
        DiagnosticTest.LIGHT -> sensor(Sensor.TYPE_LIGHT) != null
        DiagnosticTest.MOTION -> sensor(Sensor.TYPE_ACCELEROMETER) != null
        DiagnosticTest.GYROSCOPE -> sensor(Sensor.TYPE_GYROSCOPE) != null
        DiagnosticTest.VIBRATION -> vibrator()?.hasVibrator() == true
        DiagnosticTest.FLASHLIGHT -> feature(PackageManager.FEATURE_CAMERA_FLASH)
        DiagnosticTest.CAMERA_BACK -> feature(PackageManager.FEATURE_CAMERA)
        DiagnosticTest.CAMERA_FRONT -> feature(PackageManager.FEATURE_CAMERA_FRONT)
        DiagnosticTest.SPEAKER -> outputDevice(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) != null
        DiagnosticTest.EARPIECE -> outputDevice(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) != null
        DiagnosticTest.WIFI -> feature(PackageManager.FEATURE_WIFI)
        DiagnosticTest.BLUETOOTH -> feature(PackageManager.FEATURE_BLUETOOTH)
        DiagnosticTest.GPS -> gpsReport().available
        DiagnosticTest.CHARGING, DiagnosticTest.BATTERY_DRAIN -> battery().present
        else -> null
    }

    fun sensorReports(): List<FeatureReport> {
        val types = listOf(
            Sensor.TYPE_ACCELEROMETER to "Accelerometer",
            Sensor.TYPE_GYROSCOPE to "Gyroscope",
            Sensor.TYPE_MAGNETIC_FIELD to "Kompas / magnetometer",
            Sensor.TYPE_PROXIMITY to "Proximity",
            Sensor.TYPE_LIGHT to "Cahaya",
            Sensor.TYPE_PRESSURE to "Barometer",
            Sensor.TYPE_GRAVITY to "Gravitasi",
            Sensor.TYPE_ROTATION_VECTOR to "Rotasi",
            Sensor.TYPE_AMBIENT_TEMPERATURE to "Suhu lingkungan",
            Sensor.TYPE_RELATIVE_HUMIDITY to "Kelembapan",
            Sensor.TYPE_STEP_COUNTER to "Penghitung langkah",
            Sensor.TYPE_LINEAR_ACCELERATION to "Akselerasi linear",
        )
        return types.map { (type, name) ->
            val current = sensor(type)
            FeatureReport(name, current != null, current?.name.orEmpty())
        }
    }

    fun featureReports(): List<FeatureReport> = listOf(
        FeatureReport("Touchscreen", feature(PackageManager.FEATURE_TOUCHSCREEN)),
        FeatureReport("Multi-touch", feature(PackageManager.FEATURE_TOUCHSCREEN_MULTITOUCH)),
        gpsReport(),
        FeatureReport("Wi-Fi", feature(PackageManager.FEATURE_WIFI), wifiState()),
        FeatureReport("Bluetooth", feature(PackageManager.FEATURE_BLUETOOTH), bluetoothState()),
        FeatureReport("NFC", feature(PackageManager.FEATURE_NFC)),
        FeatureReport("USB host", feature(PackageManager.FEATURE_USB_HOST)),
        FeatureReport("Telepon / modem", feature(PackageManager.FEATURE_TELEPHONY)),
        FeatureReport("Mikrofon", feature(PackageManager.FEATURE_MICROPHONE), "Deteksi saja, tanpa merekam."),
        FeatureReport("Kamera belakang", feature(PackageManager.FEATURE_CAMERA)),
        FeatureReport("Kamera depan", feature(PackageManager.FEATURE_CAMERA_FRONT)),
        FeatureReport("Flash", feature(PackageManager.FEATURE_CAMERA_FLASH)),
        FeatureReport("Motor getar", vibrator()?.hasVibrator() == true),
        FeatureReport("Speaker", outputDevice(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) != null),
        FeatureReport("Earpiece", outputDevice(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) != null),
    )

    fun overview(): List<Pair<String, String>> {
        val metrics = context.resources.displayMetrics
        val telemetry = runCatching { VendGuardTelemetryCollector(context).collect() }.getOrNull()
        val storageHealth = runCatching { VendGuardStorageHealthCollector().collectAutomatically() }.getOrNull()
        val battery = battery()
        return listOf(
            "Model" to (Build.MANUFACTURER + " " + Build.MODEL),
            "Android" to (Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT),
            "CPU" to (Runtime.getRuntime().availableProcessors().toString() + " core · " + (Build.SUPPORTED_ABIS.firstOrNull() ?: "–")),
            "Resolusi area tampilan" to (metrics.widthPixels.toString() + " × " + metrics.heightPixels + " px"),
            "Densitas" to (metrics.densityDpi.toString() + " dpi"),
            "RAM bebas / total" to (telemetry?.let {
                Formatter.formatFileSize(context, it.memoryFreeBytes) + " / " + Formatter.formatFileSize(context, it.memoryTotalBytes)
            } ?: "Tidak tersedia"),
            "Penyimpanan bebas / total" to (telemetry?.let {
                Formatter.formatFileSize(context, it.storageFreeBytes) + " / " + Formatter.formatFileSize(context, it.storageTotalBytes)
            } ?: "Tidak tersedia"),
            "Kesehatan eMMC/UFS" to (storageHealth?.takeUnless { it.source == "UNAVAILABLE" }?.let {
                VendGuardStorageHealthCollector.storageChipLabel(it.detail) + " · A: " +
                    VendGuardStorageHealthCollector.jedecWearBracket(it.lifeTimeAUsedPercent) + " · B: " +
                    VendGuardStorageHealthCollector.jedecWearBracket(it.lifeTimeBUsedPercent)
            } ?: "Tidak tersedia tanpa akses tambahan"),
            "Baterai" to (battery.level?.let { "$it%" } ?: "–"),
            "Suhu CPU / SoC" to (telemetry?.cpuTemperatureC?.let { "$it°C" } ?: "–"),
            "Daya eksternal" to battery.plugLabel(),
        )
    }

    fun gpsReport(): FeatureReport {
        val manager = context.getSystemService(LocationManager::class.java)
        val reported = feature(PackageManager.FEATURE_LOCATION_GPS)
        val provider = runCatching {
            manager?.let {
                if (Build.VERSION.SDK_INT >= 31) it.hasProvider(LocationManager.GPS_PROVIDER)
                else LocationManager.GPS_PROVIDER in it.allProviders
            }
        }.getOrNull()
        val enabled = runCatching { manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrNull()
        val available = if (reported || provider == true) true else if (provider == false) false else null
        return FeatureReport("GPS", available, when {
            available != true -> "Tidak ada koordinat yang diambil."
            enabled == true -> "Provider aktif. Fix satelit belum diuji."
            enabled == false -> "Provider tidak aktif. Fix satelit belum diuji."
            else -> "Status provider tidak dapat dibaca. Fix satelit belum diuji."
        })
    }

    fun wifiState(): String = if (!feature(PackageManager.FEATURE_WIFI)) "Tidak tersedia" else runCatching {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        when (wifi?.isWifiEnabled) {
            true -> if (wifiConnected()) "Aktif dan tersambung" else "Aktif, sambungan belum terdeteksi"
            false -> "Tidak aktif"
            null -> "Status radio tidak tersedia"
        }
    }.getOrDefault("Status radio tidak tersedia")

    fun wifiConnected(): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
        manager.allNetworks.any { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(false)

    fun bluetoothState(): String = if (!feature(PackageManager.FEATURE_BLUETOOTH)) "Tidak tersedia" else runCatching {
        when (Settings.Global.getInt(context.contentResolver, "bluetooth_on", -1)) {
            0 -> "Tidak aktif"
            1 -> "Aktif (radio)"
            else -> "Status radio tidak tersedia"
        }
    }.getOrDefault("Status radio tidak tersedia")

    fun outputDevice(type: Int): AudioDeviceInfo? = runCatching {
        context.getSystemService(AudioManager::class.java)
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.type == type }
    }.getOrNull()

    fun headphonesConnected(): Boolean = runCatching {
        context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.any { it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET) } == true
    }.getOrDefault(false)

    fun vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun flashlightId(): String? = runCatching {
        val camera = cameraManager ?: return@runCatching null
        camera.cameraIdList.firstOrNull {
            camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    data class BatterySnapshot(val level: Int?, val plugged: Int?, val status: Int?, val present: Boolean?) {
        fun plugLabel(): String = when {
            present == false -> "– (tanpa baterai)"
            plugged == null -> "Tidak diketahui"
            plugged == 0 -> "Tidak tersambung"
            status == BatteryManager.BATTERY_STATUS_CHARGING -> "Mengisi"
            status == BatteryManager.BATTERY_STATUS_FULL -> "Penuh · tersambung"
            else -> "Tersambung"
        }
    }

    fun battery(): BatterySnapshot {
        val value = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = value?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = value?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val present = DeviceBatteryPresence.detect(value)
        return BatterySnapshot(
            level = if (present == true && scale > 0 && level in 0..scale) (level.toLong() * 100 / scale).toInt() else null,
            plugged = value?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 },
            status = value?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)?.takeIf { it >= 0 },
            present = present,
        )
    }
}
