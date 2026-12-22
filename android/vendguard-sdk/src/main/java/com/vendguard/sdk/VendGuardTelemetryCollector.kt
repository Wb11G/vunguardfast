package com.vendguard.sdk

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import com.vendguard.sdk.device.DeviceBatteryPresence
import com.vendguard.sdk.device.DeviceThermalCollector
import com.vendguard.sdk.model.VendGuardTelemetry

class VendGuardTelemetryCollector(private val context: Context) {
    private val processor = DeviceThermalCollector(context)

    fun collect(): VendGuardTelemetry {
        val memory = ActivityManager.MemoryInfo().also {
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
        }
        val storage = StatFs(context.filesDir.absolutePath)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val present = DeviceBatteryPresence.detect(battery)
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val cpu = processor.collect()
        return VendGuardTelemetry(
            memoryFreeBytes = memory.availMem,
            memoryTotalBytes = memory.totalMem,
            storageFreeBytes = storage.availableBytes,
            storageTotalBytes = storage.totalBytes,
            batteryLevelPercent = if (present == true && scale > 0 && level in 0..scale) (level.toLong() * 100 / scale).toInt() else null,
            batteryPresent = present,
            cpuTemperatureC = cpu?.celsius,
            cpuTemperatureSource = cpu?.source,
            charging = if (present != true) null else when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null
            },
        )
    }
}

