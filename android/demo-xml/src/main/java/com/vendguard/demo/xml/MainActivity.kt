package com.vendguard.demo.xml

import android.os.Bundle
import com.vendguard.sdk.device.KioskHome
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vendguard.sdk.VendGuardConfig
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.VendGuardStorageHealthCollector
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.maintenance.VendGuardMaintenanceScreen
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardProfile
import com.vendguard.sdk.screen.ScreenShareConsent
import com.vendguard.sdk.screen.BackgroundReliability
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : AppCompatActivity() {
    private val app get() = application as DemoApplication
    private lateinit var status: TextView

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        KioskHome.applyPendingWake(this)
    }

    override fun onResume() {
        super.onResume()
        app.mainVisible = true
        if (!ScreenShareConsent.monitorActive) ScreenShareConsent.startBackgroundMonitoring(this)
        val enrolled = VendGuardEnrollment.load(this) != null
        findViewById<TextView>(R.id.homeStatus).text = if (KioskHome.isDefault(this))
            "VendGuard dipilih sebagai beranda Android. Gunakan pengaturan untuk menggantinya."
        else "Khusus unit uji. Pilih VendGuard sebagai beranda agar aplikasi tampil saat Android siap. Pertahankan beranda toko jika memakai aplikasi vending lain."
        findViewById<TextView>(R.id.batteryStatus).text = when {
            !enrolled -> "Daftarkan perangkat sebelum mengatur layanan latar belakang."
            BackgroundReliability.isBatteryExempt(this) -> "Optimasi baterai: sudah dikecualikan"
            else -> "Optimasi baterai: belum dikecualikan. Android dapat membatasi koneksi."
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ScreenShareConsent.prepareLocalPermissions(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        ScreenShareConsent.continueLocalPermissions(this, requestCode)
    }

    override fun onPause() {
        app.mainVisible = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_VendGuardDemo)
        super.onCreate(savedInstanceState)
        KioskHome.applyPendingWake(this)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.statusText)
        val config = runCatching { serverConfig(BuildConfig.VG_BASE_URL) }.getOrNull()
        val root = findViewById<View>(android.R.id.content)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.setBackgroundColor(0xff101579.toInt())
        val saveBaseUrl = findViewById<Button>(R.id.saveBaseUrlButton)
        val baseUrlMessage = findViewById<TextView>(R.id.baseUrlMessage)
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
                            val registration = VendGuardEnrollment(this@MainActivity, target).updateBaseUrl()
                            app.startAgent(registration)
                            ScreenShareConsent.startBackgroundMonitoring(this@MainActivity)
                            saveBaseUrl.visibility = View.GONE
                            baseUrlMessage.text = "Konfigurasi tersimpan. Menghubungkan kembali perangkat."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            baseUrlMessage.text = "Konfigurasi gagal disimpan. Periksa koneksi."
                        } finally {
                            saveBaseUrl.isEnabled = true
                        }
                    }
                }.show()
        }

        findViewById<Button>(R.id.homeSettingsButton).setOnClickListener {
            if (!KioskHome.choose(this)) status.text = "Buka pilihan aplikasi beranda di pengaturan Android."
        }
        findViewById<Button>(R.id.notificationSettingsButton).setOnClickListener {
            ScreenShareConsent.openNotificationSettings(this)
        }
        findViewById<Button>(R.id.batterySettingsButton).setOnClickListener {
            if (VendGuardEnrollment.load(this) != null) {
                BackgroundReliability.openBatterySettings(this)
            } else {
                status.text = "Daftarkan perangkat terlebih dahulu."
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    runCatching { ScreenShareConsent.checkAndPrompt(this@MainActivity) }
                    delay(2_000)
                }
            }
        }

        lifecycleScope.launch {
            app.status.collect { status.text = it }
        }
        val diagnostics = findViewById<TextView>(R.id.kioskDiagnostics)
        lifecycleScope.launch {
            app.diagnostics.collect { details ->
                diagnostics.text = details?.let { "Diagnostik kiosk\n$it" }
                diagnostics.visibility = if (details == null) View.GONE else View.VISIBLE
                if (details != null) diagnostics.requestRectangleOnScreen(android.graphics.Rect(0, 0, 1, 1))
            }
        }
        lifecycleScope.launch {
            app.homeRequests.collect { count ->
                if (count > 0 && app.diagnostics.value == null) {
                    status.requestRectangleOnScreen(android.graphics.Rect(0, 0, 1, 1))
                }
            }
        }
        val navigation = findViewById<Button>(R.id.kioskNavigationButton)
        navigation.setOnClickListener { app.toggleNavigation() }
        lifecycleScope.launch { app.enrolled.collect {
            if (!it) findViewById<Button>(R.id.enrollButton).isEnabled = true
            navigation.isEnabled = it
            findViewById<Button>(R.id.homeSettingsButton).isEnabled = it
            saveBaseUrl.visibility = if (it && config != null && VendGuardEnrollment.load(this@MainActivity)?.baseUrl != config.normalizedBaseUrl) View.VISIBLE else View.GONE
            findViewById<View>(R.id.enrollmentForm).visibility = if (it) View.GONE else View.VISIBLE
            findViewById<Button>(R.id.registeredDeviceDiagnosticsButton).visibility = if (it) View.VISIBLE else View.GONE
        } }
        lifecycleScope.launch {
            app.navigationEnabled.collect {
                navigation.text = if (it) "Nonaktifkan navigasi dari web" else "Aktifkan navigasi dari web"
            }
        }

        listOf(R.id.deviceDiagnosticsButton, R.id.registeredDeviceDiagnosticsButton).forEach { buttonId ->
            findViewById<Button>(buttonId).setOnClickListener {
                com.vendguard.sdk.diagnostics.DeviceDiagnosticsActivity.open(this)
            }
        }
        findViewById<Button>(R.id.enrollButton).setOnClickListener { button ->
            val target = config ?: run {
                status.text = "Konfigurasi server pada build belum valid."
                return@setOnClickListener
            }
            val code = findViewById<EditText>(R.id.enrollmentCode).text.toString()
            val name = findViewById<EditText>(R.id.machineName).text.toString()
            val deviceType = when (findViewById<android.widget.RadioGroup>(R.id.deviceTypeGroup).checkedRadioButtonId) {
                R.id.typeKiosk -> "KIOSK"
                R.id.typeVending -> "VENDING"
                else -> { status.text = "Pilih Kiosk atau Vending."; return@setOnClickListener }
            }
            button.isEnabled = false
            lifecycleScope.launch {
                status.text = "Mendaftarkan..."
                runCatching {
                    val enrollment = VendGuardEnrollment(
                        this@MainActivity,
                        target,
                    )
                    val actions = buildSet {
                        add(VendGuardActionType.OPEN_MAINTENANCE)
                        add(VendGuardActionType.REFRESH_STATUS)
                        if (DeviceOwnerRebooter(this@MainActivity).isSupported()) {
                            add(VendGuardActionType.DEVICE_OWNER_REBOOT)
                        }
                    }
                    enrollment.register(VendGuardProfile(name, deviceType), code, actions)
                }.onSuccess {
                    app.startAgent(VendGuardEnrollment.setKioskNavigation(this@MainActivity, true) ?: it)
                    findViewById<EditText>(R.id.enrollmentCode).text.clear()
                    ScreenShareConsent.startBackgroundMonitoring(this@MainActivity)
                    status.text = "Pendaftaran berhasil"
                }.onFailure {
                    button.isEnabled = true
                    status.text = "Pendaftaran gagal. Periksa kode dan koneksi."
                }
            }
        }
        findViewById<Button>(R.id.maintenanceButton).setOnClickListener {
            VendGuardMaintenanceScreen.open(this, "Pemeriksaan lokal oleh petugas.", 30)
        }
        findViewById<Button>(R.id.telemetryButton).setOnClickListener {
            app.showDiagnostics()
        }
        val storageStatus = findViewById<TextView>(R.id.storageHealthStatus)
        lifecycleScope.launch {
            app.storage.collect { value ->
                storageStatus.text = if (value == null) "Kesehatan eMMC/UFS diperiksa otomatis setelah pendaftaran."
                else {
                    val chip = VendGuardStorageHealthCollector.storageChipLabel(value.detail)
                    val exceeded = VendGuardStorageHealthCollector.isExceeded(value.detail)
                    "Kesehatan $chip · Pre-EOL: ${VendGuardStorageHealthCollector.preEolLabel(value.preEolInfo)}\n" +
                        "Umur A: ${VendGuardStorageHealthCollector.jedecWearBracket(value.lifeTimeAUsedPercent, exceeded)} · " +
                        "B: ${VendGuardStorageHealthCollector.jedecWearBracket(value.lifeTimeBUsedPercent, exceeded)}\n" +
                        value.detail
                }
            }
        }
        findViewById<Button>(R.id.shareButton).setOnClickListener {
            ScreenShareConsent.open(this)
        }
        findViewById<Button>(R.id.inputSettingsButton).setOnClickListener {
            startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun serverConfig(url: String): VendGuardConfig =
        VendGuardConfig(url, allowInsecureLan = url.trim().startsWith("http://"))
}

