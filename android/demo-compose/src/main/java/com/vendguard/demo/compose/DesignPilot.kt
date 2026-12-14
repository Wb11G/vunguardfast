package com.vendguard.demo.compose

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.maintenance.VendGuardMaintenanceScreen
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardProfile
import com.vendguard.sdk.screen.BackgroundReliability
import com.vendguard.sdk.screen.ScreenShareConsent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val light = lightColorScheme(
    primary = Color(0xFF0B6157), onPrimary = Color.White,
    background = Color(0xFFF1F5F3), onBackground = Color(0xFF142A27),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF142A27),
    surfaceVariant = Color(0xFFDCECE7), onSurfaceVariant = Color(0xFF314C46),
    outline = Color(0xFF637A72), secondaryContainer = Color(0xFFDCECE7),
    onSecondaryContainer = Color(0xFF142A27),
)

private val dark = darkColorScheme(
    primary = Color(0xFF83E1C9), onPrimary = Color(0xFF092820),
    background = Color(0xFF121C1B), onBackground = Color(0xFFECF5F0),
    surface = Color(0xFF1C2927), onSurface = Color(0xFFECF5F0),
    surfaceVariant = Color(0xFF2C4740), onSurfaceVariant = Color(0xFFB4C8C0),
    outline = Color(0xFFA1B9B0), secondaryContainer = Color(0xFF2C4740),
    onSecondaryContainer = Color(0xFFECF5F0),
)

private val pilotTabs = listOf("Status", "Setup", "Dukungan")

@Composable
internal fun VendGuardDesignPilot(
    app: DemoApplication,
    batteryExempt: Boolean,
    refreshBatteryExempt: () -> Unit,
    openScreenShare: () -> Unit,
) {
    val activity = LocalContext.current as? Activity
    val scope = rememberCoroutineScope()
    val status by app.status.collectAsState()
    val diagnostics by app.diagnostics.collectAsState()
    val navigationEnabled by app.navigationEnabled.collectAsState()
    val enrolled by app.enrolled.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var machineName by rememberSaveable { mutableStateOf("") }
    var enrollmentCode by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val url = BuildConfig.VG_PILOT_BASE_URL
    val config = remember(url) { runCatching { serverConfig(url) }.getOrNull() }
    var savedUrl by remember { mutableStateOf(VendGuardEnrollment.load(app)?.baseUrl) }
    var confirmConfig by rememberSaveable { mutableStateOf(false) }

    BackHandler(tab != 0) { tab = 0 }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light) {
        if (confirmConfig && config != null) {
            AlertDialog(
                onDismissRequest = { confirmConfig = false },
                title = { Text("Terapkan konfigurasi build?") },
                text = { Text("VendGuard akan memeriksa apakah konfigurasi baru mengarah ke deployment yang sama.") },
                dismissButton = { TextButton(onClick = { confirmConfig = false }) { Text("Batal") } },
                confirmButton = {
                    TextButton(onClick = {
                        confirmConfig = false
                        busy = true
                        message = "Memeriksa konfigurasi server…"
                        scope.launch {
                            try {
                                val registration = VendGuardEnrollment(app, config).updateBaseUrl()
                                app.startAgent(registration)
                                ScreenShareConsent.startBackgroundMonitoring(app)
                                savedUrl = registration.baseUrl
                                message = "Konfigurasi disimpan. Menghubungkan kembali perangkat."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                message = "Konfigurasi belum bisa disimpan. Periksa koneksi dan alamat build."
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text("Periksa dan simpan") }
                },
            )
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Column {
                    Column(Modifier.statusBarsPadding().padding(start = 20.dp, top = 12.dp, bottom = 12.dp)) {
                        Text("VendGuard", style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.semantics { heading() })
                        Text("Perangkat kiosk", style = MaterialTheme.typography.bodyMedium)
                    }
                    SecondaryTabRow(selectedTabIndex = tab) {
                        pilotTabs.forEachIndexed { index, label ->
                            Tab(selected = index == tab, onClick = { tab = index }, text = { Text(label) })
                        }
                    }
                }
            },
        ) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (tab) {
                    0 -> {
                        PilotHeading("Status perangkat")
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(if (enrolled) "Perangkat terdaftar" else "Perangkat belum terdaftar",
                                    style = MaterialTheme.typography.titleMedium)
                                Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            }
                        }
                        if (!enrolled) {
                            Button(onClick = { tab = 1 }) { Text("Siapkan perangkat") }
                        } else {
                            OutlinedButton(onClick = { app.showDiagnostics(); tab = 2 }) { Text("Lihat telemetri lokal") }
                        }
                    }
                    1 -> {
                        PilotHeading("Setup perangkat")
                        if (enrolled) {
                            Text("Perangkat terdaftar. Lihat status agent untuk memeriksa koneksi.")
                            OutlinedButton(onClick = { tab = 0 }) { Text("Lihat status") }
                            if (config != null && savedUrl != null && savedUrl != config.normalizedBaseUrl) {
                                PilotAction("Terapkan konfigurasi build", enabled = !busy, onClick = { confirmConfig = true })
                            }
                        } else {
                            Text("Gunakan kode enrollment dari lokasi perangkat di dashboard.")
                            if (config == null) Text(if (url.isBlank()) "Build pilot belum memiliki konfigurasi server."
                                else "Konfigurasi server pada build belum valid.",
                                color = MaterialTheme.colorScheme.error)
                            OutlinedTextField(machineName, { machineName = it }, label = { Text("Nama mesin") },
                                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(enrollmentCode, { enrollmentCode = it }, label = { Text("Kode enrollment") },
                                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Button(
                                enabled = !busy && config != null && machineName.isNotBlank() && enrollmentCode.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val enrollmentConfig = config ?: return@Button
                                    busy = true
                                    message = "Mendaftarkan perangkat…"
                                    scope.launch {
                                        try {
                                            val allowed = buildSet {
                                                add(VendGuardActionType.OPEN_MAINTENANCE)
                                                add(VendGuardActionType.REFRESH_STATUS)
                                                if (DeviceOwnerRebooter(app).isSupported()) add(VendGuardActionType.DEVICE_OWNER_REBOOT)
                                            }
                                            val registration = VendGuardEnrollment(app, enrollmentConfig)
                                                .register(VendGuardProfile(machineName), enrollmentCode, allowed)
                                            app.startAgent(VendGuardEnrollment.setKioskNavigation(app, true) ?: registration)
                                            ScreenShareConsent.startBackgroundMonitoring(app)
                                            activity?.let {
                                                if (!BackgroundReliability.requestOnce(it)) ScreenShareConsent.requestNotificationPermissionOnce(it)
                                            }
                                            refreshBatteryExempt()
                                            savedUrl = registration.baseUrl
                                            enrollmentCode = ""
                                            message = "Enrollment berhasil"
                                            tab = 0
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            message = "Enrollment gagal. Periksa kode dan koneksi, lalu coba lagi."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text("Daftarkan perangkat") }
                        }
                    }
                    else -> {
                        PilotHeading("Dukungan perangkat")
                        Text("Layar dan navigasi", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = openScreenShare, modifier = Modifier.fillMaxWidth()) { Text("Berbagi layar ke dashboard") }
                        Text("Android dapat meminta persetujuan berbagi layar.")
                        PilotAction(if (navigationEnabled) "Nonaktifkan navigasi dari web" else "Aktifkan navigasi dari web",
                            enabled = enrolled, onClick = app::toggleNavigation)
                        PilotAction("Buka pengaturan kendali sentuh", onClick = {
                            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        })
                        Text("Pemeriksaan lokal", style = MaterialTheme.typography.titleMedium)
                        PilotAction("Lihat telemetri lokal", onClick = app::showDiagnostics)
                        diagnostics?.let {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                                Text(it, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite })
                            }
                        }
                        PilotAction("Buka layar pemeliharaan lokal", onClick = {
                            VendGuardMaintenanceScreen.open(app, "Pemeriksaan lokal oleh petugas.", 30)
                        })
                        Text("Koneksi latar belakang", style = MaterialTheme.typography.titleMedium)
                        Text(if (batteryExempt) "Optimasi baterai: sudah dikecualikan" else
                            "Optimasi baterai: belum dikecualikan. Android dapat membatasi koneksi.")
                        PilotAction("Buka pengaturan baterai", enrolled, onClick = {
                            activity?.let(BackgroundReliability::openBatterySettings)
                        })
                    }
                }
                if (message.isNotBlank() && tab != 2) {
                    Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}

@Composable
private fun PilotHeading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun PilotAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
}
