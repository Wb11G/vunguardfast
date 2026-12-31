package com.vendguard.agent

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.vendguard.sdk.VendGuardConfig
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.VendGuardStorageHealthCollector
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.device.UninstallProtection
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardProfile
import com.vendguard.sdk.screen.BackgroundReliability
import com.vendguard.sdk.screen.ScreenInputService
import com.vendguard.sdk.screen.ScreenShareConsent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class AgentActivity : AppCompatActivity() {
    private val app get() = application as AgentApplication
    private lateinit var statusText: TextView
    private lateinit var readinessText: TextView
    private lateinit var healthSummaryText: TextView
    private lateinit var protectUninstallButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_VendGuardAgent)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_agent)

        val root = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        statusText = findViewById(R.id.agentStatusText)
        readinessText = findViewById(R.id.readinessText)
        healthSummaryText = findViewById(R.id.healthSummaryText)
        protectUninstallButton = findViewById(R.id.protectUninstallButton)

        val config = runCatching { serverConfig(BuildConfig.VG_BASE_URL) }.getOrNull()
        findViewById<TextView>(R.id.serverAddressText).text =
            config?.normalizedBaseUrl?.let { "Server: $it" } ?: "Konfigurasi server pada build belum valid."

        val enrollmentForm = findViewById<View>(R.id.enrollmentForm)
        listOf(R.id.deviceDiagnosticsButton, R.id.registeredDeviceDiagnosticsButton).forEach { buttonId ->
            findViewById<Button>(buttonId).setOnClickListener {
                com.vendguard.sdk.diagnostics.DeviceDiagnosticsActivity.open(this)
            }
        }
        val agentPanel = findViewById<View>(R.id.agentPanel)
        val saveBaseUrl = findViewById<Button>(R.id.saveBaseUrlButton)
        val baseUrlMessage = findViewById<TextView>(R.id.baseUrlMessage)

        lifecycleScope.launch {
            app.status.collect { statusText.text = it }
        }
        lifecycleScope.launch {
            app.enrolled.collect { isEnrolled ->
                if (!isEnrolled) findViewById<Button>(R.id.enrollButton).isEnabled = true
                enrollmentForm.visibility = if (isEnrolled) View.GONE else View.VISIBLE
                agentPanel.visibility = if (isEnrolled) View.VISIBLE else View.GONE
                val savedUrl = VendGuardEnrollment.load(this@AgentActivity)?.baseUrl
                saveBaseUrl.visibility = if (isEnrolled && config != null && savedUrl != null &&
                    savedUrl != config.normalizedBaseUrl) View.VISIBLE else View.GONE
                refreshStatusCards()
            }
        }
        lifecycleScope.launch {
            app.telemetry.collect { refreshStatusCards() }
        }
        lifecycleScope.launch {
            app.storage.collect { refreshStatusCards() }
        }
        lifecycleScope.launch {
            app.vending.collect { refreshStatusCards() }
        }

        findViewById<Button>(R.id.enrollButton).setOnClickListener { button ->
            val target = config ?: run {
                statusText.text = "Konfigurasi server pada build belum valid."
                return@setOnClickListener
            }
            val name = findViewById<EditText>(R.id.machineName).text.toString()
            val deviceType = when (findViewById<android.widget.RadioGroup>(R.id.deviceTypeGroup).checkedRadioButtonId) {
                R.id.typeKiosk -> "KIOSK"
                R.id.typeVending -> "VENDING"
                else -> { statusText.text = "Pilih Kiosk atau Vending."; return@setOnClickListener }
            }
            val code = findViewById<EditText>(R.id.enrollmentCode).text.toString()
            button.isEnabled = false
            lifecycleScope.launch {
                statusText.text = "Mendaftarkan perangkat & mengaktifkan mode agen…"
                runCatching {
                    val actions = buildSet {
                        add(VendGuardActionType.OPEN_MAINTENANCE)
                        add(VendGuardActionType.REFRESH_STATUS)
                        if (DeviceOwnerRebooter(this@AgentActivity).isSupported()) {
                            add(VendGuardActionType.DEVICE_OWNER_REBOOT)
                        }
                    }
                    VendGuardEnrollment(this@AgentActivity, target)
                        .register(VendGuardProfile(name, deviceType), code, actions)
                }.onSuccess { registration ->
                    findViewById<EditText>(R.id.enrollmentCode).text.clear()
                    app.startAgent(registration)
                    ScreenShareConsent.verifyRootMode(this@AgentActivity)
                    app.refreshHealthNow()
                    ScreenShareConsent.prepareLocalPermissions(this@AgentActivity)
                    refreshStatusCards()
                }.onFailure {
                    button.isEnabled = true
                    statusText.text = "Pendaftaran gagal: ${it.message ?: "Periksa kode dan koneksi"}"
                }
            }
        }

        findViewById<Button>(R.id.runBackgroundButton).setOnClickListener {
            ScreenShareConsent.startBackgroundMonitoring(this)
            moveTaskToBack(true)
        }

        saveBaseUrl.setOnClickListener {
            val target = config ?: return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Terapkan konfigurasi build?")
                .setMessage("VendGuard akan memeriksa apakah server baru mengarah ke instalasi yang sama.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Periksa dan simpan") { _, _ ->
                    lifecycleScope.launch {
                        saveBaseUrl.isEnabled = false
                        baseUrlMessage.visibility = View.VISIBLE
                        baseUrlMessage.text = "Memeriksa server…"
                        try {
                            val registration = VendGuardEnrollment(this@AgentActivity, target).updateBaseUrl()
                            app.startAgent(registration)
                            saveBaseUrl.visibility = View.GONE
                            baseUrlMessage.text = "Konfigurasi tersimpan. Menghubungkan kembali."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            baseUrlMessage.text = "Konfigurasi gagal disimpan. Periksa koneksi."
                        } finally {
                            saveBaseUrl.isEnabled = true
                        }
                    }
                }.show()
        }

        findViewById<Button>(R.id.checkHealthButton).setOnClickListener { button ->
            button.isEnabled = false
            lifecycleScope.launch {
                try {
                    app.refreshHealthNow()
                    refreshStatusCards()
                } finally {
                    button.isEnabled = true
                }
            }
        }

        findViewById<Button>(R.id.verifyRootButton).setOnClickListener { button ->
            button.isEnabled = false
            lifecycleScope.launch {
                try {
                    val ok = ScreenShareConsent.verifyRootMode(this@AgentActivity)
                    if (ok) app.refreshHealthNow()
                    statusText.text = if (ok) "Mode Tier 1 (root tanpa popup) & cek eMMC root aktif."
                    else "Akses root (su) tidak tersedia. Menggunakan Tier 2."
                    refreshStatusCards()
                } finally {
                    button.isEnabled = true
                }
            }
        }

        protectUninstallButton.setOnClickListener { button ->
            handleSystemAppProtection(button as Button)
        }

        findViewById<Button>(R.id.accessibilityButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.batteryButton).setOnClickListener {
            BackgroundReliability.openBatterySettings(this)
        }

        findViewById<Button>(R.id.notificationButton).setOnClickListener {
            ScreenShareConsent.openNotificationSettings(this)
        }

        findViewById<Button>(R.id.shareButton).setOnClickListener {
            ScreenShareConsent.open(this)
        }

        maybeAutoBackground(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        maybeAutoBackground(intent)
    }

    private fun maybeAutoBackground(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_BACKGROUND, false) == true &&
            VendGuardEnrollment.load(this) != null
        ) {
            ScreenShareConsent.startBackgroundMonitoring(this)
            moveTaskToBack(true)
        }
    }

    override fun onResume() {
        super.onResume()
        app.activityVisible = true
        UninstallProtection.enforceDeviceOwnerProtection(this)
        if (VendGuardEnrollment.load(this) != null) {
            ScreenShareConsent.startBackgroundMonitoring(this)
        }
        refreshStatusCards()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && VendGuardEnrollment.load(this) != null) {
            ScreenShareConsent.prepareLocalPermissions(this)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        ScreenShareConsent.continueLocalPermissions(this, requestCode)
        refreshStatusCards()
    }

    override fun onPause() {
        app.activityVisible = false
        super.onPause()
    }

    private fun refreshStatusCards() {
        if (!::readinessText.isInitialized || !::healthSummaryText.isInitialized) return
        val rootReady = ScreenShareConsent.isTier1RootReady(this)
        val protection = UninstallProtection.status(this)
        val deviceOwner = protection.isDeviceOwner
        val touchEnabled = ScreenInputService.isEnabled(this)
        val batteryExempt = BackgroundReliability.isBatteryExempt(this)
        val tier = when {
            rootReady -> "Tier 1 · Root tanpa popup (30/60 FPS)"
            touchEnabled && (Build.VERSION.SDK_INT < 29 || deviceOwner ||
                (Build.VERSION.SDK_INT < 34 && Settings.canDrawOverlays(this))) ->
                "Tier 2 · Otomatis (Device Owner + Aksesibilitas)"
            else -> "Standar · Persetujuan Android"
        }
        val deviceOwnerText = when {
            deviceOwner && protection.isUninstallBlockedByPolicy -> "Aktif (anti-uninstall terkunci)"
            deviceOwner -> "Aktif"
            else -> "Tidak aktif"
        }
        readinessText.text = listOf(
            "Jalur remote: $tier",
            "Perlindungan uninstall: ${protection.statusLabel()}",
            "Perlindungan data/cache: ${protection.dataProtectionLabel()}",
            "Pemantau latar belakang: ${if (ScreenShareConsent.monitorActive) "Aktif" else "Menunggu"}",
            "Device Owner: $deviceOwnerText",
            "Kendali sentuh: ${if (touchEnabled) "Aktif" else "Belum aktif"}",
            "Optimasi baterai: ${if (batteryExempt) "Dikecualikan" else "Belum dikecualikan"}",
        ).joinToString("\n")

        if (::protectUninstallButton.isInitialized) {
            protectUninstallButton.text = when {
                protection.isSystemApp -> "App Sistem Aktif ✓ (Anti-Uninstall)"
                protection.needsRebootForSystemApp -> "App Sistem Siap · Ketuk untuk Reboot"
                rootReady -> "Jadikan App Sistem (/system/app · Anti-Uninstall)"
                protection.isUninstallBlockedByPolicy -> "Anti-Uninstall Device Owner Aktif ✓"
                else -> "Aktifkan Anti-Uninstall / Mode Sistem"
            }
        }

        val t = app.telemetry.value
        val s = app.storage.value
        val mem = t?.let { Formatter.formatShortFileSize(this, it.memoryFreeBytes) } ?: "–"
        val disk = t?.let { Formatter.formatShortFileSize(this, it.storageFreeBytes) } ?: "–"
        val temp = t?.cpuTemperatureC?.let { "$it °C" } ?: "–"
        val exceeded = VendGuardStorageHealthCollector.isExceeded(s?.detail)
        val chip = VendGuardStorageHealthCollector.storageChipLabel(s?.detail)
        val eol = VendGuardStorageHealthCollector.preEolLabel(s?.preEolInfo)
        val a = VendGuardStorageHealthCollector.jedecWearBracket(s?.lifeTimeAUsedPercent, exceeded)
        val b = VendGuardStorageHealthCollector.jedecWearBracket(s?.lifeTimeBUsedPercent, exceeded)
        val v = app.vending.value
        val vendingLine = if (v != null) {
            val fridge = v.temperatureC?.let {
                val warn = if (it >= 23.0) " (PANAS ≥23°C)" else " (Normal)"
                "%.1f °C%s".format(it, warn)
            } ?: v.temperatureDisplay.ifBlank { "–" }
            val door = when (v.doorStatus) {
                "OPEN" -> "Terbuka"
                "CLOSED" -> "Tertutup"
                else -> "–"
            }
            val green = v.slots.count { it.health == "GREEN" }
            val yellow = v.slots.count { it.health == "YELLOW" }
            val red = v.slots.count { it.health == "RED" }
            "Vending TCN: Kulkas $fridge · Pintu $door · Jalur H:$green K:$yellow M:$red (Total ${v.slots.size})"
        } else {
            "Vending TCN: Menunggu data dari Fastmart Box"
        }
        healthSummaryText.text = listOf(
            "RAM bebas: $mem · Penyimpanan bebas: $disk · Suhu CPU/SoC: $temp",
            vendingLine,
            "Kesehatan $chip · Pre-EOL: $eol",
            "Umur A: $a · B: $b (${s?.source ?: "Belum diperiksa"})",
            s?.detail.orEmpty(),
        ).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun handleSystemAppProtection(button: Button) {
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                UninstallProtection.enforceDeviceOwnerProtection(this@AgentActivity)
                val protection = UninstallProtection.status(this@AgentActivity)
                if (protection.isSystemApp) {
                    statusText.text = protection.statusLabel()
                    AlertDialog.Builder(this@AgentActivity)
                        .setTitle("App Sistem Aktif")
                        .setMessage("VendGuard sudah berjalan sebagai aplikasi sistem (${protection.sourceDir}) dan tidak dapat di-uninstall secara biasa.")
                        .setPositiveButton("Tutup", null)
                        .show()
                    refreshStatusCards()
                    return@launch
                }
                if (protection.needsRebootForSystemApp) {
                    promptRebootForSystemApp("Paket sistem sudah disiapkan. Reboot perangkat agar Android memuat VendGuard sebagai App Sistem.")
                    refreshStatusCards()
                    return@launch
                }
                val hasRoot = ScreenShareConsent.verifyRootMode(this@AgentActivity)
                if (hasRoot) {
                    statusText.text = "Memasang APK ke /system/app (atau modul Magisk)…"
                    val result = UninstallProtection.installAsSystemAppViaRoot(this@AgentActivity)
                    statusText.text = result.message
                    refreshStatusCards()
                    if (result.success && result.requiresReboot) {
                        promptRebootForSystemApp(result.message)
                    } else if (!result.success) {
                        showNonRootProtectionDialog(protection, result.message)
                    }
                    return@launch
                }
                if (protection.isUninstallBlockedByPolicy) {
                    statusText.text = protection.statusLabel()
                    AlertDialog.Builder(this@AgentActivity)
                        .setTitle("Anti-Uninstall Device Owner Aktif")
                        .setMessage("Perangkat ini non-root, namun Device Owner sudah mengunci VendGuard agar tidak bisa di-uninstall dari pengaturan Android.")
                        .setPositiveButton("Tutup", null)
                        .show()
                } else {
                    showNonRootProtectionDialog(protection, null)
                }
                refreshStatusCards()
            } finally {
                button.isEnabled = true
            }
        }
    }

    private fun promptRebootForSystemApp(message: String) {
        AlertDialog.Builder(this)
            .setTitle("Reboot untuk Mengaktifkan App Sistem")
            .setMessage(message)
            .setNegativeButton("Nanti", null)
            .setPositiveButton("Reboot Sekarang") { _, _ ->
                lifecycleScope.launch {
                    val rebootedByRoot = UninstallProtection.rebootWithRoot(this@AgentActivity)
                    if (!rebootedByRoot) {
                        DeviceOwnerRebooter(this@AgentActivity).schedule(lifecycleScope, delayMillis = 500)
                    }
                }
            }
            .show()
    }

    private fun showNonRootProtectionDialog(
        protection: com.vendguard.sdk.device.ProtectionStatus,
        rootFailureReason: String?,
    ) {
        val details = buildString {
            if (!rootFailureReason.isNullOrBlank()) {
                append(rootFailureReason)
                append("\n\n")
            } else {
                append("Akses root (su) belum tersedia untuk menyalin ke /system/app.\n\n")
            }
            if (protection.isUninstallBlockedByPolicy) {
                append("Device Owner Anti-Uninstall sudah aktif dan memblokir penghapusan maupun hapus cache/data normal.")
            } else {
                append("Untuk mengunci uninstall sekaligus mengunci Hapus Cache & Penyimpanan pada unit non-root maupun root:\n")
                append("1. Jalankan dari PC via USB (pastikan belum ada akun Google di perangkat):\n")
                append("   Provision-VendGuardKiosk.ps1 -PackageName $packageName -SetDeviceOwner\n")
                append("2. Atau aktifkan Device Admin sementara sebagai pengaman tambahan.")
            }
        }
        val builder = AlertDialog.Builder(this)
            .setTitle("Perlindungan Anti-Uninstall")
            .setMessage(details)
            .setNegativeButton("Tutup", null)
        if (!protection.isDeviceAdmin && !protection.isDeviceOwner) {
            builder.setPositiveButton("Aktifkan Device Admin") { _, _ ->
                UninstallProtection.openDeviceAdminActivation(this)
            }
        }
        builder.show()
    }

    private fun serverConfig(url: String): VendGuardConfig =
        VendGuardConfig(url, allowInsecureLan = url.trim().startsWith("http://"))

    companion object {
        const val EXTRA_AUTO_BACKGROUND = "auto_background"
    }
}
