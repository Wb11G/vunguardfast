package com.vendguard.sdk.device

import android.content.Context
import android.os.HardwarePropertiesManager
import java.io.File
import java.util.Locale

internal data class ProcessorTemperature(val celsius: Double, val source: String)

internal class DeviceThermalCollector(
    private val context: Context,
    private val thermalRoot: File = File("/sys/class/thermal"),
) {
    fun collect(): ProcessorTemperature? {
        val androidCpu = runCatching {
            context.getSystemService(HardwarePropertiesManager::class.java)
                ?.getDeviceTemperatures(HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                    HardwarePropertiesManager.TEMPERATURE_CURRENT)
                ?.map { it.toDouble() }
                ?.filter(::validCelsius)
                ?.maxOrNull()
        }.getOrNull()
        if (androidCpu != null) return ProcessorTemperature(androidCpu, "ANDROID_CPU")
        return readThermalZones(thermalRoot)
    }

    companion object {
        private val zoneName = Regex("thermal_zone[0-9]+")
        private val cpuType = Regex("^(cpu(?:ss)?[0-9]*|bigcore[0-9]*|littlecore[0-9]*)([-_].*)?$")
        private val socType = Regex("^soc[0-9]*([-_].*)?$")

        internal fun classify(type: String): String? {
            val name = type.trim().lowercase(Locale.ROOT)
            if (listOf("battery", "batt", "gpu", "skin", "board", "charger", "memory").any { name.contains(it) }) return null
            return when {
                cpuType.matches(name) -> "SYSFS_CPU"
                socType.matches(name) -> "SYSFS_SOC"
                else -> null
            }
        }

        internal fun validCelsius(value: Double): Boolean =
            value.isFinite() && value > 0.0 && value <= 150.0

        internal fun parseZoneTemperature(raw: String): Double? {
            val value = raw.trim().toDoubleOrNull() ?: return null
            // Linux thermal zones normally report millidegrees Celsius; some vendor drivers expose Celsius.
            val celsius = if (value >= 1000.0) value / 1000.0 else value
            return celsius.takeIf(::validCelsius)
        }

        internal fun readThermalZones(root: File): ProcessorTemperature? {
            val zones = runCatching { root.listFiles()?.filter { zoneName.matches(it.name) }.orEmpty() }
                .getOrDefault(emptyList())
            val values = zones.mapNotNull { zone ->
                runCatching {
                    val source = classify(File(zone, "type").readText()) ?: return@runCatching null
                    val temperature = parseZoneTemperature(File(zone, "temp").readText()) ?: return@runCatching null
                    ProcessorTemperature(temperature, source)
                }.getOrNull()
            }
            return values.filter { it.source == "SYSFS_CPU" }.maxByOrNull { it.celsius }
                ?: values.filter { it.source == "SYSFS_SOC" }.maxByOrNull { it.celsius }
        }
    }
}
