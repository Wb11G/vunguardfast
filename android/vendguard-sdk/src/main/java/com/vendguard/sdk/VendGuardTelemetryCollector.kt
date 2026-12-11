package com.vendguard.sdk

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import com.vendguard.sdk.model.VendGuardTelemetry

class VendGuardTelemetryCollector(private val context: Context) {
    fun collect(): VendGuardTelemetry {
        val memory = ActivityManager.MemoryInfo().also {
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
        }
        val storage = StatFs(context.filesDir.absolutePath)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val temperatureTenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        return VendGuardTelemetry(
            memoryFreeBytes = memory.availMem,
            memoryTotalBytes = memory.totalMem,
            storageFreeBytes = storage.availableBytes,
            storageTotalBytes = storage.totalBytes,
            batteryLevelPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            batteryTemperatureC = temperatureTenths.takeIf { it != Int.MIN_VALUE }?.div(10.0),
            charging = when (status) {
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL -> true
                BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_NOT_CHARGING -> false
                else -> null
            },
        )
    }
}

