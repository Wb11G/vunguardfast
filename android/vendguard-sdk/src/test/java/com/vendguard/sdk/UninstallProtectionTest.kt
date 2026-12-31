package com.vendguard.sdk

import com.vendguard.sdk.device.ProtectionStatus
import com.vendguard.sdk.device.SystemAppMode
import com.vendguard.sdk.device.UninstallProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UninstallProtectionTest {
    @Test
    fun systemFolderNameMapsKnownAndCustomPackages() {
        assertEquals("VendGuardAgent", UninstallProtection.systemFolderName("com.vendguard.agent"))
        assertEquals("VendGuardDemoCompose", UninstallProtection.systemFolderName("com.vendguard.demo.compose"))
        assertEquals("VendGuardDemoXml", UninstallProtection.systemFolderName("com.vendguard.demo.xml"))
        assertEquals("VendGuard_com_example_kiosk_1", UninstallProtection.systemFolderName("com.example.kiosk-1"))
    }

    @Test
    fun rootScriptTargetsDirectSystemAppAndMagiskFallback() {
        val script = UninstallProtection.buildRootSystemAppScript(
            sourceApkPath = "/data/app/~~abc==/com.vendguard.agent-xyz==/base.apk",
            nativeLibDir = "/data/app/~~abc==/com.vendguard.agent-xyz==/lib",
            folderName = "VendGuardAgent",
        )
        assertTrue(script.contains("'/data/app/~~abc==/com.vendguard.agent-xyz==/base.apk'"))
        assertTrue(script.contains("'/data/app/~~abc==/com.vendguard.agent-xyz==/lib'"))
        assertTrue(script.contains("FOLDER='VendGuardAgent'"))
        assertTrue(script.contains("/system/app /system_root/system/app"))
        assertTrue(script.contains("/data/adb/modules/vendguard_system_app"))
        assertTrue(script.contains("chmod 0644"))
        assertTrue(script.contains("VG_MODE=DIRECT_SYSTEM_APP"))
        assertTrue(script.contains("VG_MODE=MAGISK_SYSTEMLESS"))
    }

    @Test
    fun parseSystemAppOutputHandlesAllModes() {
        val direct = UninstallProtection.parseSystemAppOutput(
            "VG_MODE=DIRECT_SYSTEM_APP\nVG_TARGET=/system/app/VendGuardAgent/VendGuardAgent.apk\n",
            0,
        )
        assertTrue(direct.success)
        assertEquals(SystemAppMode.DIRECT_SYSTEM_APP, direct.mode)
        assertTrue(direct.requiresReboot)
        assertEquals("/system/app/VendGuardAgent/VendGuardAgent.apk", direct.targetPath)

        val magisk = UninstallProtection.parseSystemAppOutput(
            "VG_MODE=MAGISK_SYSTEMLESS\nVG_TARGET=/data/adb/modules/vendguard_system_app/system/app/VendGuardAgent/VendGuardAgent.apk\n",
            0,
        )
        assertTrue(magisk.success)
        assertEquals(SystemAppMode.MAGISK_SYSTEMLESS, magisk.mode)
        assertTrue(magisk.requiresReboot)

        val readonly = UninstallProtection.parseSystemAppOutput("VG_MODE=READONLY_UNSUPPORTED\n", 2)
        assertFalse(readonly.success)
        assertTrue(readonly.message.contains("Device Owner"))

        val failed = UninstallProtection.parseSystemAppOutput("permission denied", 1)
        assertFalse(failed.success)
    }

    @Test
    fun protectionStatusLabelsAndFlagsReflectProtectionState() {
        val full = ProtectionStatus(
            isSystemApp = true,
            isUpdatedSystemApp = false,
            isDeviceOwner = true,
            isDeviceAdmin = true,
            isUninstallBlockedByPolicy = true,
            stagedSystemAppMode = null,
            sourceDir = "/system/app/VendGuardAgent/VendGuardAgent.apk",
            isAppsControlRestricted = true,
        )
        assertTrue(full.isProtectedFromNormalUninstall)
        assertTrue(full.isProtectedFromNormalDataClear)
        assertFalse(full.needsRebootForSystemApp)
        assertTrue(full.statusLabel().contains("App Sistem + Device Owner"))
        assertTrue(full.dataProtectionLabel().contains("dikunci Device Owner"))

        val sysOnly = full.copy(
            isDeviceOwner = false,
            isDeviceAdmin = false,
            isUninstallBlockedByPolicy = false,
            isAppsControlRestricted = false,
        )
        assertTrue(sysOnly.isProtectedFromNormalDataClear)
        assertTrue(sysOnly.dataProtectionLabel().contains("allowClearUserData=false"))

        val deviceOwnerOnly = full.copy(isSystemApp = false, sourceDir = "/data/app/base.apk")
        assertTrue(deviceOwnerOnly.isProtectedFromNormalUninstall)
        assertTrue(deviceOwnerOnly.statusLabel().contains("Device Owner Anti-Uninstall"))

        val stagedReboot = deviceOwnerOnly.copy(
            isDeviceOwner = false,
            isDeviceAdmin = false,
            isUninstallBlockedByPolicy = false,
            stagedSystemAppMode = SystemAppMode.MAGISK_SYSTEMLESS,
            isAppsControlRestricted = false,
        )
        assertFalse(stagedReboot.isProtectedFromNormalUninstall)
        assertFalse(stagedReboot.isProtectedFromNormalDataClear)
        assertTrue(stagedReboot.needsRebootForSystemApp)
        assertTrue(stagedReboot.statusLabel().contains("Menunggu reboot"))
        assertTrue(stagedReboot.dataProtectionLabel().contains("Kelola Ruang"))

        val unprotected = stagedReboot.copy(stagedSystemAppMode = null)
        assertFalse(unprotected.isProtectedFromNormalUninstall)
        assertTrue(unprotected.statusLabel().contains("masih bisa di-uninstall"))
    }
}
