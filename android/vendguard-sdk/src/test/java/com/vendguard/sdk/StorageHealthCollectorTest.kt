package com.vendguard.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StorageHealthCollectorTest {
    @Test
    fun parsesEmmcValuesAndRespectsBackendDetailLimit() {
        val result = VendGuardStorageHealthCollector.parseEmmcValues("0x01 0x03", "0x01", "SYSFS_USER")
        assertNotNull(result)
        result!!
        assertEquals("SYSFS_USER", result.source)
        assertEquals(10, result.lifeTimeAUsedPercent)
        assertEquals(30, result.lifeTimeBUsedPercent)
        assertEquals(1, result.preEolInfo)
        assertEquals("eMMC", VendGuardStorageHealthCollector.storageChipLabel(result.detail))
        assertTrue(result.detail.toByteArray(Charsets.UTF_8).size <= 160)
    }

    @Test
    fun parsesUfsVersionsOneToFourAndExceededWear() {
        val ufs31 = VendGuardStorageHealthCollector.parseUfsValues("0x02", "0x0b", "0x02", "0x0310", "SYSFS_ROOT")
        assertNotNull(ufs31)
        ufs31!!
        assertEquals("SYSFS_ROOT", ufs31.source)
        assertEquals(20, ufs31.lifeTimeAUsedPercent)
        assertEquals(100, ufs31.lifeTimeBUsedPercent)
        assertEquals(2, ufs31.preEolInfo)
        assertEquals("UFS 3.1", VendGuardStorageHealthCollector.storageChipLabel(ufs31.detail))
        assertTrue(VendGuardStorageHealthCollector.isExceeded(ufs31.detail))
        assertTrue(ufs31.detail.toByteArray(Charsets.UTF_8).size <= 160)

        assertEquals("UFS 1.0", VendGuardStorageHealthCollector.formatUfsVersion("0x0100"))
        assertEquals("UFS 2.2", VendGuardStorageHealthCollector.formatUfsVersion("0220"))
        assertEquals("UFS 4.0", VendGuardStorageHealthCollector.formatUfsVersion("0x0400"))
    }

    @Test
    fun ignoresUndefinedJedecValues() {
        assertNull(VendGuardStorageHealthCollector.parseEmmcValues("0x00 0xff", "0x00", "SYSFS_USER"))
        val partial = VendGuardStorageHealthCollector.parseUfsValues("0x00", "0x04", "0x03", null, "SYSFS_ROOT")
        assertNotNull(partial)
        partial!!
        assertNull(partial.lifeTimeAUsedPercent)
        assertEquals(40, partial.lifeTimeBUsedPercent)
        assertEquals(3, partial.preEolInfo)
    }

    @Test
    fun readsSysfsDirectoriesForEmmcAndUfs() {
        val collector = VendGuardStorageHealthCollector()
        val tempRoot = Files.createTempDirectory("vg-storage-test").toFile()
        try {
            val emmcDir = tempRoot.resolve("mmcblk0/device").apply { mkdirs() }
            emmcDir.resolve("life_time").writeText("0x01 0x02\n")
            emmcDir.resolve("pre_eol_info").writeText("0x01\n")

            val emmc = collector.readEmmcDirectory(emmcDir, "SYSFS_USER")
            assertNotNull(emmc)
            assertEquals(10, emmc!!.lifeTimeAUsedPercent)
            assertEquals(20, emmc.lifeTimeBUsedPercent)

            val ufsController = tempRoot.resolve("1d84000.ufshc").apply { mkdirs() }
            val healthDir = ufsController.resolve("health_descriptor").apply { mkdirs() }
            val descDir = ufsController.resolve("device_descriptor").apply { mkdirs() }
            healthDir.resolve("life_time_estimation_a").writeText("0x05\n")
            healthDir.resolve("life_time_estimation_b").writeText("0x06\n")
            healthDir.resolve("eol_info").writeText("0x02\n")
            descDir.resolve("specification_version").writeText("0x0400\n")

            val ufs = collector.readUfsDirectory(ufsController, "SYSFS_ROOT")
            assertNotNull(ufs)
            assertEquals(50, ufs!!.lifeTimeAUsedPercent)
            assertEquals(60, ufs.lifeTimeBUsedPercent)
            assertEquals(2, ufs.preEolInfo)
            assertEquals("UFS 4.0", VendGuardStorageHealthCollector.storageChipLabel(ufs.detail))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun parsesRootProbeOutputForUfsAndEmmc() {
        val ufs = VendGuardStorageHealthCollector.parseRootProbeOutput("UFS|0x01|0x01|0x01|0x0310")
        assertNotNull(ufs)
        assertEquals("SYSFS_ROOT", ufs!!.source)
        assertEquals("UFS 3.1", VendGuardStorageHealthCollector.storageChipLabel(ufs.detail))

        val emmc = VendGuardStorageHealthCollector.parseRootProbeOutput("EMMC|0x04 0x05|0x02")
        assertNotNull(emmc)
        assertEquals("SYSFS_ROOT", emmc!!.source)
        assertEquals(40, emmc.lifeTimeAUsedPercent)
        assertEquals(50, emmc.lifeTimeBUsedPercent)
        assertEquals(2, emmc.preEolInfo)
    }
}
