package com.vendguard.sdk.device

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.UserManager
import android.util.Log
import com.vendguard.sdk.privileged.PrivilegedCaptureBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

enum class SystemAppMode {
    DIRECT_SYSTEM_APP,
    MAGISK_SYSTEMLESS,
}

data class ProtectionStatus(
    val isSystemApp: Boolean,
    val isUpdatedSystemApp: Boolean,
    val isDeviceOwner: Boolean,
    val isDeviceAdmin: Boolean,
    val isUninstallBlockedByPolicy: Boolean,
    val stagedSystemAppMode: SystemAppMode?,
    val sourceDir: String,
    val isAppsControlRestricted: Boolean = false,
) {
    val isProtectedFromNormalUninstall: Boolean
        get() = isSystemApp || isUninstallBlockedByPolicy

    val isProtectedFromNormalDataClear: Boolean
        get() = isAppsControlRestricted || isSystemApp

    val needsRebootForSystemApp: Boolean
        get() = stagedSystemAppMode != null && !isSystemApp

    fun statusLabel(): String = when {
        isSystemApp && isUninstallBlockedByPolicy -> "App Sistem + Device Owner (terlindungi penuh)"
        isSystemApp -> "App Sistem (/system/app · tidak bisa di-uninstall biasa)"
        isUninstallBlockedByPolicy -> "Device Owner Anti-Uninstall aktif"
        needsRebootForSystemApp -> "Menunggu reboot untuk aktif sebagai App Sistem"
        isDeviceAdmin -> "Device Admin aktif (masih bisa dinonaktifkan manual)"
        else -> "App Biasa (masih bisa di-uninstall biasa)"
    }

    fun dataProtectionLabel(): String = when {
        isAppsControlRestricted -> "Hapus cache & penyimpanan dikunci Device Owner"
        isSystemApp -> "Hapus penyimpanan dikunci App Sistem (allowClearUserData=false)"
        else -> "Dilindungi Kelola Ruang (disarankan aktifkan Device Owner untuk kunci cache)"
    }
}

data class SystemAppInstallResult(
    val success: Boolean,
    val mode: SystemAppMode? = null,
    val requiresReboot: Boolean = false,
    val targetPath: String = "",
    val message: String,
)

/**
 * Protects VendGuard from ordinary uninstallation via Device Owner policy
 * (`setUninstallBlocked`) and, on rooted units without custom firmware, promotion
 * into `/system/app` or a Magisk systemless module.
 */
object UninstallProtection {
    private const val PREFS = "vendguard_protection"
    private const val KEY_STAGED_MODE = "staged_system_app_mode"
    private const val MAGISK_MODULE_ID = "vendguard_system_app"

    fun status(context: Context): ProtectionStatus {
        val appContext = context.applicationContext
        val info = appContext.applicationInfo
        val isSystemApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSystemApp = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val policyManager = appContext.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(appContext, VendGuardDeviceAdminReceiver::class.java)
        val isDeviceOwner = runCatching { policyManager.isDeviceOwnerApp(appContext.packageName) }.getOrDefault(false)
        val isDeviceAdmin = runCatching { policyManager.isAdminActive(admin) }.getOrDefault(false)
        val isUninstallBlocked = if (isDeviceOwner) {
            runCatching { policyManager.isUninstallBlocked(admin, appContext.packageName) }.getOrDefault(false)
        } else {
            false
        }
        val userManager = appContext.getSystemService(UserManager::class.java)
        val isAppsControlRestricted = runCatching {
            userManager.userRestrictions.getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)
        }.getOrDefault(false)
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (isSystemApp && prefs.contains(KEY_STAGED_MODE)) {
            prefs.edit().remove(KEY_STAGED_MODE).apply()
        }
        val stagedMode = if (isSystemApp) {
            null
        } else {
            prefs.getString(KEY_STAGED_MODE, null)?.let { raw ->
                SystemAppMode.entries.firstOrNull { it.name == raw }
            }
        }
        return ProtectionStatus(
            isSystemApp = isSystemApp,
            isUpdatedSystemApp = isUpdatedSystemApp,
            isDeviceOwner = isDeviceOwner,
            isDeviceAdmin = isDeviceAdmin,
            isUninstallBlockedByPolicy = isUninstallBlocked,
            stagedSystemAppMode = stagedMode,
            sourceDir = info.sourceDir.orEmpty(),
            isAppsControlRestricted = isAppsControlRestricted,
        )
    }

    /** Enforces uninstall blocking and locks Settings App Info (clear cache/data/force-stop) whenever this app is Device Owner. */
    fun enforceDeviceOwnerProtection(context: Context): Boolean {
        val appContext = context.applicationContext
        val policyManager = appContext.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(appContext, VendGuardDeviceAdminReceiver::class.java)
        val isDeviceOwner = runCatching { policyManager.isDeviceOwnerApp(appContext.packageName) }.getOrDefault(false)
        if (!isDeviceOwner) return false
        return runCatching {
            if (!policyManager.isUninstallBlocked(admin, appContext.packageName)) {
                policyManager.setUninstallBlocked(admin, appContext.packageName, true)
            }
            val userManager = appContext.getSystemService(UserManager::class.java)
            if (!userManager.userRestrictions.getBoolean(UserManager.DISALLOW_APPS_CONTROL, false)) {
                policyManager.addUserRestriction(admin, UserManager.DISALLOW_APPS_CONTROL)
            }
            policyManager.isUninstallBlocked(admin, appContext.packageName)
        }.onFailure { error ->
            Log.w("VendGuard", "Gagal menerapkan perlindungan Device Owner", error)
        }.getOrDefault(false)
    }

    /** Fallback for non-root units that already have user accounts blocking Device Owner provisioning. */
    fun openDeviceAdminActivation(activity: Activity): Boolean {
        val admin = ComponentName(activity.applicationContext, VendGuardDeviceAdminReceiver::class.java)
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Mengaktifkan Device Admin mencegah VendGuard dihapus secara langsung dari peluncur atau pengaturan tanpa izin admin.",
            )
        return runCatching {
            activity.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    suspend fun installAsSystemAppViaRoot(context: Context): SystemAppInstallResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val current = status(appContext)
        if (current.isSystemApp && !current.isUpdatedSystemApp) {
            return@withContext SystemAppInstallResult(
                success = true,
                requiresReboot = false,
                targetPath = current.sourceDir,
                message = "Aplikasi sudah terpasang sebagai App Sistem (${current.sourceDir}).",
            )
        }
        if (!PrivilegedCaptureBridge.isRootReady(appContext, allowPrompt = true)) {
            return@withContext SystemAppInstallResult(
                success = false,
                message = "Akses root (su) belum tersedia. Untuk unit non-root, gunakan Device Owner (-SetDeviceOwner) agar tidak bisa di-uninstall.",
            )
        }
        val sourceApk = current.sourceDir.takeIf { it.isNotBlank() && File(it).isFile }
            ?: return@withContext SystemAppInstallResult(
                success = false,
                message = "Lokasi file APK terpasang tidak ditemukan untuk dipromosikan ke /system/app.",
            )
        val libDir = File(sourceApk).parentFile?.let { parent ->
            File(parent, "lib").takeIf { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }?.absolutePath
        }
        val folder = systemFolderName(appContext.packageName)
        val script = buildRootSystemAppScript(sourceApk, libDir, folder)
        val execution = executeSuScript(script, timeoutSeconds = 20)
        val result = parseSystemAppOutput(execution.output, execution.exitCode)
        if (result.success && result.mode != null) {
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STAGED_MODE, result.mode.name)
                .apply()
        }
        result
    }

    suspend fun rebootWithRoot(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!PrivilegedCaptureBridge.isRootReady(context, allowPrompt = false)) return@withContext false
        val execution = executeSuScript("sync; svc power reboot || reboot", timeoutSeconds = 5)
        execution.exitCode == 0
    }

    internal fun systemFolderName(packageName: String): String = when (packageName) {
        "com.vendguard.agent" -> "VendGuardAgent"
        "com.vendguard.demo.compose" -> "VendGuardDemoCompose"
        "com.vendguard.demo.xml" -> "VendGuardDemoXml"
        else -> "VendGuard_" + packageName.replace(Regex("[^A-Za-z0-9]"), "_")
    }

    internal fun buildRootSystemAppScript(
        sourceApkPath: String,
        nativeLibDir: String?,
        folderName: String,
    ): String {
        val safeApk = shellSingleQuote(sourceApkPath)
        val safeLib = shellSingleQuote(nativeLibDir.orEmpty())
        val safeFolder = shellSingleQuote(folderName)
        return """
            SRC_APK=$safeApk
            SRC_LIB=$safeLib
            FOLDER=$safeFolder
            install_into_dir() {
              TARGET_DIR="${'$'}1"
              mkdir -p "${'$'}TARGET_DIR" || return 1
              cp -f "${'$'}SRC_APK" "${'$'}TARGET_DIR/${'$'}FOLDER.apk" || return 1
              if [ -n "${'$'}SRC_LIB" ] && [ -d "${'$'}SRC_LIB" ]; then
                rm -rf "${'$'}TARGET_DIR/lib"
                cp -rf "${'$'}SRC_LIB" "${'$'}TARGET_DIR/lib" || return 1
                chmod -R 0755 "${'$'}TARGET_DIR/lib" 2>/dev/null || true
              fi
              chmod 0755 "${'$'}TARGET_DIR" || return 1
              chmod 0644 "${'$'}TARGET_DIR/${'$'}FOLDER.apk" || return 1
              chcon -R u:object_r:system_file:s0 "${'$'}TARGET_DIR" 2>/dev/null || true
              [ -s "${'$'}TARGET_DIR/${'$'}FOLDER.apk" ]
            }
            mount -o rw,remount /system 2>/dev/null || mount -o rw,remount / 2>/dev/null || mount -o rw,remount /system_root 2>/dev/null || true
            for BASE in /system/app /system_root/system/app; do
              if [ -d "${'$'}BASE" ]; then
                mkdir -p "${'$'}BASE/${'$'}FOLDER" 2>/dev/null || true
                if touch "${'$'}BASE/${'$'}FOLDER/.vg_write_test" 2>/dev/null; then
                  rm -f "${'$'}BASE/${'$'}FOLDER/.vg_write_test"
                  if install_into_dir "${'$'}BASE/${'$'}FOLDER"; then
                    sync
                    mount -o ro,remount /system 2>/dev/null || mount -o ro,remount / 2>/dev/null || mount -o ro,remount /system_root 2>/dev/null || true
                    echo "VG_MODE=DIRECT_SYSTEM_APP"
                    echo "VG_TARGET=${'$'}BASE/${'$'}FOLDER/${'$'}FOLDER.apk"
                    exit 0
                  fi
                fi
              fi
            done
            if [ -d /data/adb/modules ]; then
              MOD_DIR="/data/adb/modules/$MAGISK_MODULE_ID"
              mkdir -p "${'$'}MOD_DIR/system/app/${'$'}FOLDER" || exit 1
              rm -f "${'$'}MOD_DIR/disable" "${'$'}MOD_DIR/remove" 2>/dev/null || true
              cat <<'EOF' > "${'$'}MOD_DIR/module.prop"
            id=$MAGISK_MODULE_ID
            name=VendGuard System App
            version=v2.0
            versionCode=200
            author=VendGuard
            description=Memasang VendGuard sebagai aplikasi sistem agar tidak dapat di-uninstall secara biasa.
            EOF
              if install_into_dir "${'$'}MOD_DIR/system/app/${'$'}FOLDER"; then
                chmod 0755 "${'$'}MOD_DIR" "${'$'}MOD_DIR/system" "${'$'}MOD_DIR/system/app" 2>/dev/null || true
                chmod 0644 "${'$'}MOD_DIR/module.prop" 2>/dev/null || true
                sync
                echo "VG_MODE=MAGISK_SYSTEMLESS"
                echo "VG_TARGET=${'$'}MOD_DIR/system/app/${'$'}FOLDER/${'$'}FOLDER.apk"
                exit 0
              fi
            fi
            echo "VG_MODE=READONLY_UNSUPPORTED"
            exit 2
        """.trimIndent()
    }

    internal fun parseSystemAppOutput(output: String, exitCode: Int): SystemAppInstallResult {
        val modeRaw = Regex("""(?m)^VG_MODE=([A-Z0-9_]+)\s*$""").find(output)?.groupValues?.get(1)
        val target = Regex("""(?m)^VG_TARGET=(.+?)\s*$""").find(output)?.groupValues?.get(1).orEmpty()
        return when {
            exitCode == 0 && modeRaw == SystemAppMode.DIRECT_SYSTEM_APP.name -> SystemAppInstallResult(
                success = true,
                mode = SystemAppMode.DIRECT_SYSTEM_APP,
                requiresReboot = true,
                targetPath = target,
                message = "APK berhasil disalin ke partisi sistem ($target). Reboot perangkat agar status App Sistem aktif.",
            )
            exitCode == 0 && modeRaw == SystemAppMode.MAGISK_SYSTEMLESS.name -> SystemAppInstallResult(
                success = true,
                mode = SystemAppMode.MAGISK_SYSTEMLESS,
                requiresReboot = true,
                targetPath = target,
                message = "Partisi /system read-only; modul sistemless Magisk dibuat ($target). Reboot perangkat agar App Sistem aktif.",
            )
            modeRaw == "READONLY_UNSUPPORTED" -> SystemAppInstallResult(
                success = false,
                message = "Partisi /system terkunci read-only dan Magisk (/data/adb/modules) tidak ditemukan. Gunakan Device Owner (-SetDeviceOwner) untuk memblokir uninstall.",
            )
            else -> SystemAppInstallResult(
                success = false,
                message = "Gagal memasang sebagai App Sistem (kode=$exitCode): ${output.trim().take(160)}",
            )
        }
    }

    private fun shellSingleQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    private data class SuExecution(val exitCode: Int, val output: String)

    private fun executeSuScript(script: String, timeoutSeconds: Long): SuExecution = runCatching {
        val process = ProcessBuilder("su").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { writer ->
            writer.write(script)
            writer.write("\nexit\n")
            writer.flush()
        }
        val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            SuExecution(124, "Batas waktu perintah root habis.")
        } else {
            val out = process.inputStream.bufferedReader().use { it.readText() }
            SuExecution(process.exitValue(), out)
        }
    }.getOrElse { error ->
        SuExecution(1, error.message ?: "Gagal menjalankan perintah root")
    }
}
