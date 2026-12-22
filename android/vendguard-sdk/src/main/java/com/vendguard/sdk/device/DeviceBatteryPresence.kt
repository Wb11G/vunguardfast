package com.vendguard.sdk.device

import android.content.Intent
import android.os.BatteryManager
import java.io.File

internal object DeviceBatteryPresence {
    fun detect(broadcast: Intent?): Boolean? {
        val reported = broadcast?.takeIf { it.hasExtra(BatteryManager.EXTRA_PRESENT) }
            ?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)
        return resolve(reported, readKernelPresence(File("/sys/class/power_supply")))
    }

    internal fun resolve(androidReported: Boolean?, kernelReported: Boolean?): Boolean? = when {
        androidReported == false || kernelReported == false -> false
        androidReported == true || kernelReported == true -> true
        else -> null
    }

    internal fun readKernelPresence(root: File): Boolean? {
        val supplies = runCatching { root.listFiles()?.toList() }.getOrNull() ?: return null
        val batteryValues = supplies.mapNotNull { supply ->
            val type = runCatching { File(supply, "type").readText().trim() }.getOrNull()
            if (!type.equals("Battery", ignoreCase = true)) return@mapNotNull null
            // Keep an unknown value distinct from a confirmed absent battery.
            val present = runCatching { File(supply, "present").readText().trim() }.getOrNull()
            when (present) {
                "0" -> "absent"
                "1" -> "present"
                else -> "unknown"
            }
        }
        return when {
            "present" in batteryValues -> true
            batteryValues.isNotEmpty() && batteryValues.all { it == "absent" } -> false
            else -> null
        }
    }
}
