package com.vendguard.demo.xml

import android.os.Bundle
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

    override fun onResume() {
        super.onResume()
        app.mainVisible = true
        val enrolled = VendGuardEnrollment.load(this) != null
        findViewById<TextView>(R.id.batteryStatus).text = when {
            !enrolled -> "Daftarkan perangkat sebelum mengatur layanan latar belakang."
            BackgroundReliability.isBatteryExempt(this) -> "Optimasi baterai: sudah dikecualikan"
            else -> "Optimasi baterai: belum dikecualikan. Android dapat membatasi koneksi."
        }
        if (enrolled && !BackgroundReliability.requestOnce(this)) {
            ScreenShareConsent.requestNotificationPermissionOnce(this)
        }
    }

    override fun onPause() {
        app.mainVisible = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.statusText)
        val baseUrl = findViewById<EditText>(R.id.serverUrl)
        val saveBaseUrl = findViewById<Button>(R.id.saveBaseUrlButton)
        val baseUrlMessage = findViewById<TextView>(R.id.baseUrlMessage)
        VendGuardEnrollment.load(this)?.let {
            baseUrl.setText(it.baseUrl)
            ScreenShareConsent.startBackgroundMonitoring(this)
        }
        saveBaseUrl.setOnClickListener {
            val target = runCatching { serverConfig(baseUrl.text.toString()) }.getOrElse {
                baseUrl.error = it.message
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Ganti Base URL VendGuard?")
                .setMessage("Gunakan alamat tepercaya untuk server VendGuard yang sama.\n\n${target.normalizedBaseUrl}")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Periksa dan simpan") { _, _ ->
                    lifecycleScope.launch {
                        saveBaseUrl.isEnabled = false
                        baseUrl.isEnabled = false
                        baseUrlMessage.visibility = View.VISIBLE
                        baseUrlMessage.text = "Memeriksa server…"
                        try {
                            val registration = VendGuardEnrollment(this@MainActivity, target).updateBaseUrl()
                            app.startAgent(registration)
                            ScreenShareConsent.startBackgroundMonitoring(this@MainActivity)
                            baseUrl.setText(registration.baseUrl)
                            baseUrlMessage.text = "Base URL tersimpan. Menghubungkan kembali perangkat."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            baseUrlMessage.text = failure.message ?: "Base URL gagal disimpan."
                        } finally {
                            saveBaseUrl.isEnabled = true
                            baseUrl.isEnabled = true
                        }
                    }
                }.show()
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
        val navigation = findViewById<Button>(R.id.kioskNavigationButton)
        navigation.setOnClickListener { app.toggleNavigation() }
        lifecycleScope.launch { app.enrolled.collect {
            navigation.isEnabled = it
            saveBaseUrl.visibility = if (it) View.VISIBLE else View.GONE
            findViewById<View>(R.id.enrollmentForm).visibility = if (it) View.GONE else View.VISIBLE
        } }
        lifecycleScope.launch {
            app.navigationEnabled.collect {
                navigation.text = if (it) "Nonaktifkan navigasi dari web" else "Aktifkan navigasi dari web"
            }
        }

        findViewById<Button>(R.id.enrollButton).setOnClickListener {
            val server = findViewById<EditText>(R.id.serverUrl).text.toString()
            val code = findViewById<EditText>(R.id.enrollmentCode).text.toString()
            val name = findViewById<EditText>(R.id.machineName).text.toString()
            lifecycleScope.launch {
                status.text = "Mendaftarkan..."
                runCatching {
                    val enrollment = VendGuardEnrollment(
                        this@MainActivity,
                        serverConfig(server),
                    )
                    val actions = buildSet {
                        add(VendGuardActionType.OPEN_MAINTENANCE)
                        add(VendGuardActionType.REFRESH_STATUS)
                        if (DeviceOwnerRebooter(this@MainActivity).isSupported()) {
                            add(VendGuardActionType.DEVICE_OWNER_REBOOT)
                        }
                    }
                    enrollment.register(VendGuardProfile(name), code, actions)
                }.onSuccess {
                    app.startAgent(VendGuardEnrollment.setKioskNavigation(this@MainActivity, true) ?: it)
                    baseUrl.setText(it.baseUrl)
                    ScreenShareConsent.startBackgroundMonitoring(this@MainActivity)
                    if (!BackgroundReliability.requestOnce(this@MainActivity)) {
                        ScreenShareConsent.requestNotificationPermissionOnce(this@MainActivity)
                    }
                    status.text = "Enrollment berhasil"
                }.onFailure {
                    status.text = "Enrollment gagal: ${it.message}"
                }
            }
        }
        findViewById<Button>(R.id.maintenanceButton).setOnClickListener {
            VendGuardMaintenanceScreen.open(this, "Pemeriksaan lokal oleh petugas.", 30)
        }
        findViewById<Button>(R.id.telemetryButton).setOnClickListener {
            app.showDiagnostics()
        }
        findViewById<Button>(R.id.storageHealthButton).setOnClickListener {
            app.checkStorageHealth()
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

