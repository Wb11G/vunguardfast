package com.vendguard.sdk

import com.vendguard.sdk.device.DeviceBatteryPresence
import com.vendguard.sdk.device.DeviceThermalCollector
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeviceThermalCollectorTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun cpuIsPreferredAndHottestCpuIsReported() {
        val root = folder.newFolder()
        zone(root, 0, "battery", "99000")
        zone(root, 1, "gpu-thermal", "88000")
        zone(root, 2, "soc-thermal", "80000")
        zone(root, 3, "cpu-thermal", "55000")
        zone(root, 4, "cpu0", "61")
        val result = DeviceThermalCollector.readThermalZones(root)!!
        assertEquals(61.0, result.celsius, 0.01)
        assertEquals("SYSFS_CPU", result.source)
    }

    @Test fun onlyExplicitSocIsUsedAsFallback() {
        val root = folder.newFolder()
        zone(root, 0, "battery", "34000")
        zone(root, 1, "gpu", "78000")
        assertNull(DeviceThermalCollector.readThermalZones(root))
        zone(root, 2, "soc-thermal", "59000")
        assertEquals("SYSFS_SOC", DeviceThermalCollector.readThermalZones(root)?.source)
    }

    @Test fun invalidThermalReadingsAreNotReported() {
        for (raw in listOf("", "-1000", "0", "999", "500000", "NaN")) {
            assertNull(DeviceThermalCollector.parseZoneTemperature(raw))
        }
    }

    @Test fun explicitMissingBatteryOverridesSyntheticAndroidLevel() {
        assertEquals(false, DeviceBatteryPresence.resolve(true, false))
        assertEquals(false, DeviceBatteryPresence.resolve(false, null))
        assertEquals(true, DeviceBatteryPresence.resolve(true, null))
        assertNull(DeviceBatteryPresence.resolve(null, null))
    }

    @Test fun kernelBatteryEvidenceDistinguishesAbsentFromUnknown() {
        val root = folder.newFolder()
        assertNull(DeviceBatteryPresence.readKernelPresence(root))
        val battery = File(root, "battery").apply { mkdir() }
        File(battery, "type").writeText("Battery\n")
        assertNull(DeviceBatteryPresence.readKernelPresence(root))
        File(battery, "present").writeText("0")
        assertEquals(false, DeviceBatteryPresence.readKernelPresence(root))
        File(battery, "present").writeText("1")
        assertEquals(true, DeviceBatteryPresence.readKernelPresence(root))
    }

    private fun zone(root: File, index: Int, type: String, raw: String) {
        val path = File(root, "thermal_zone$index").apply { mkdir() }
        File(path, "type").writeText(type)
        File(path, "temp").writeText(raw)
    }
}
