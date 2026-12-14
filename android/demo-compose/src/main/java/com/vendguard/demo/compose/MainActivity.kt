package com.vendguard.demo.compose

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

class MainActivity : ComponentActivity() {
    private val app get() = application as DemoApplication
    private var batteryExempt by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        app.mainVisible = true
        batteryExempt = BackgroundReliability.isBatteryExempt(this)
        if (VendGuardEnrollment.load(this) != null && !BackgroundReliability.requestOnce(this)) {
            ScreenShareConsent.requestNotificationPermissionOnce(this)
        }
    }

    override fun onPause() {
        app.mainVisible = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VendGuardEnrollment.load(this)?.let {
            ScreenShareConsent.startBackgroundMonitoring(this)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    runCatching { ScreenShareConsent.checkAndPrompt(this@MainActivity) }
                    delay(2_000)
                }
            }
        }
        if (BuildConfig.VG_UI_PILOT) enableEdgeToEdge()
        setContent {
            if (BuildConfig.VG_UI_PILOT) {
                VendGuardDesignPilot(
                    app = app,
                    batteryExempt = batteryExempt,
                    refreshBatteryExempt = { batteryExempt = BackgroundReliability.isBatteryExempt(this) },
                    openScreenShare = { ScreenShareConsent.open(this) },
                )
            } else MaterialTheme {
                VendGuardScreen(
                    app = app,
                    batteryExempt = batteryExempt,
                    refreshBatteryExempt = { batteryExempt = BackgroundReliability.isBatteryExempt(this) },
                    openScreenShare = { ScreenShareConsent.open(this) },
                )
            }
        }
    }
}

@Composable
private fun VendGuardScreen(
    app: DemoApplication,
    batteryExempt: Boolean,
    refreshBatteryExempt: () -> Unit,
    openScreenShare: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by app.status.collectAsState()
    val diagnostics by app.diagnostics.collectAsState()
    val navigationEnabled by app.navigationEnabled.collectAsState()
    val enrolled by app.enrolled.collectAsState()
    var serverUrl by rememberSaveable { mutableStateOf(VendGuardEnrollment.load(app)?.baseUrl.orEmpty()) }
    var enrollmentCode by remember { mutableStateOf("") }
    var machineName by remember { mutableStateOf("") }
    var localMessage by remember { mutableStateOf("") }
    var baseUrlTarget by remember { mutableStateOf<VendGuardConfig?>(null) }
    var savingBaseUrl by remember { mutableStateOf(false) }

    baseUrlTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { baseUrlTarget = null },
            title = { Text("Ganti Base URL VendGuard?") },
            text = { Text("Gunakan alamat tepercaya untuk server VendGuard yang sama.\n\n${target.normalizedBaseUrl}") },
            dismissButton = { TextButton(onClick = { baseUrlTarget = null }) { Text("Batal") } },
            confirmButton = {
                TextButton(onClick = {
                    baseUrlTarget = null
                    savingBaseUrl = true
                    localMessage = "Memeriksa server…"
                    scope.launch {
                        try {
                            val registration = VendGuardEnrollment(app, target).updateBaseUrl()
                            app.startAgent(registration)
                            ScreenShareConsent.startBackgroundMonitoring(context)
                            serverUrl = registration.baseUrl
                            localMessage = "Base URL tersimpan. Menghubungkan kembali perangkat."
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            localMessage = failure.message ?: "Base URL gagal disimpan."
                        } finally {
                            savingBaseUrl = false
                        }
                    }
                }) { Text("Periksa dan simpan") }
            },
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF5F7FB)) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("VendGuard Compose", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color(0xFF143B36))
            Text("Enrollment perangkat dan aksi host yang terlihat", color = Color(0xFF536965))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                serverUrl, { serverUrl = it }, label = { Text("Base URL VendGuard") },
                enabled = !savingBaseUrl, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (enrolled) {
                Button(onClick = {
                    runCatching { serverConfig(serverUrl) }
                        .onSuccess { baseUrlTarget = it }
                        .onFailure { localMessage = it.message ?: "Base URL tidak valid." }
                }, enabled = !savingBaseUrl, modifier = Modifier.fillMaxWidth()) {
                    Text("Simpan Base URL")
                }
            }
            if (!enrolled) {
                OutlinedTextField(enrollmentCode, { enrollmentCode = it }, label = { Text("Kode enrollment") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(machineName, { machineName = it }, label = { Text("Nama mesin") }, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        scope.launch {
                            localMessage = "Mendaftarkan..."
                            runCatching {
                                val actions = buildSet {
                                    add(VendGuardActionType.OPEN_MAINTENANCE)
                                    add(VendGuardActionType.REFRESH_STATUS)
                                    if (DeviceOwnerRebooter(app).isSupported()) {
                                        add(VendGuardActionType.DEVICE_OWNER_REBOOT)
                                    }
                                }
                                VendGuardEnrollment(
                                    app,
                                    serverConfig(serverUrl),
                                ).register(
                                    VendGuardProfile(machineName),
                                    enrollmentCode,
                                    actions,
                                )
                            }.onSuccess {
                                app.startAgent(VendGuardEnrollment.setKioskNavigation(app, true) ?: it)
                                serverUrl = it.baseUrl
                                ScreenShareConsent.startBackgroundMonitoring(context)
                                (context as? android.app.Activity)?.let { activity ->
                                    if (!BackgroundReliability.requestOnce(activity)) {
                                        ScreenShareConsent.requestNotificationPermissionOnce(activity)
                                    }
                                }
                                refreshBatteryExempt()
                                localMessage = "Enrollment berhasil"
                            }.onFailure {
                                localMessage = "Enrollment gagal: ${it.message}"
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Daftarkan perangkat") }
            }
            Text(
                text = if (localMessage.isBlank()) status else "$status\n$localMessage",
                modifier = Modifier.fillMaxWidth().background(Color(0xFFE6F2EF)).padding(16.dp),
                color = Color(0xFF143B36),
            )
            Text(if (batteryExempt) "Optimasi baterai: sudah dikecualikan" else
                "Optimasi baterai: belum dikecualikan. Android dapat membatasi koneksi.")
            Button(onClick = {
                (context as? android.app.Activity)?.let(BackgroundReliability::openBatterySettings)
            }, enabled = enrolled, modifier = Modifier.fillMaxWidth()) {
                Text("Izinkan berjalan di latar belakang")
            }
            Button(
                onClick = app::toggleNavigation,
                enabled = enrolled,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (navigationEnabled) "Nonaktifkan navigasi dari web" else "Aktifkan navigasi dari web")
            }
            diagnostics?.let {
                Text(
                    text = "Diagnostik kiosk\n$it",
                    modifier = Modifier.fillMaxWidth().background(Color(0xFFE6F2EF)).padding(16.dp),
                    color = Color(0xFF143B36),
                )
            }
            Button(
                onClick = { VendGuardMaintenanceScreen.open(app, "Pemeriksaan lokal oleh petugas.", 30) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Buka layar pemeliharaan lokal") }
            Button(
                onClick = app::showDiagnostics,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Lihat telemetri lokal") }
            Button(onClick = openScreenShare, modifier = Modifier.fillMaxWidth()) {
                Text("Berbagi layar ke dashboard")
            }
            Button(onClick = {
                app.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }, modifier = Modifier.fillMaxWidth()) {
                Text("Aktifkan kendali sentuh sekali")
            }
        }
    }
}

internal fun serverConfig(url: String): VendGuardConfig =
    VendGuardConfig(url, allowInsecureLan = url.trim().startsWith("http://"))

