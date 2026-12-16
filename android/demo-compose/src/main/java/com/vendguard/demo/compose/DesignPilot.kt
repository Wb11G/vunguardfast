package com.vendguard.demo.compose

import androidx.activity.ComponentActivity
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.vendguard.sdk.VendGuardTelemetryCollector
import com.vendguard.sdk.model.VendGuardTelemetry
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    primary = Color(0xFF101579), onPrimary = Color.White,
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF14172D),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF14172D),
    surfaceVariant = Color(0xFFEFF1FB), onSurfaceVariant = Color(0xFF474E69),
    outline = Color(0xFF727995), secondaryContainer = Color(0xFFEFF1FB),
    onSecondaryContainer = Color(0xFF14172D),
)

private val dark = darkColorScheme(
    primary = Color(0xFFBBC4FF), onPrimary = Color(0xFF11154B),
    background = Color(0xFF101223), onBackground = Color(0xFFEFF1FF),
    surface = Color(0xFF191C33), onSurface = Color(0xFFEFF1FF),
    surfaceVariant = Color(0xFF292E50), onSurfaceVariant = Color(0xFFC1C7E0),
    outline = Color(0xFFA8B0CF), secondaryContainer = Color(0xFF292E50),
    onSecondaryContainer = Color(0xFFEFF1FF),
)

private val pilotTabs = listOf("Status", "Setup", "Dukungan")

@Composable
internal fun VendGuardDesignPilot(
    app: DemoApplication,
    homeSelected: Boolean,
    batteryExempt: Boolean,
    refreshBatteryExempt: () -> Unit,
    openScreenShare: () -> Unit,
) {
    val activity = LocalContext.current as? ComponentActivity
    val scope = rememberCoroutineScope()
    val status by app.status.collectAsState()
    val diagnostics by app.diagnostics.collectAsState()
    val navigationEnabled by app.navigationEnabled.collectAsState()
    val enrolled by app.enrolled.collectAsState()
    var tab by rememberSaveable { mutableStateOf(if (enrolled) 0 else 1) }
    var lastHomeRequest by rememberSaveable { mutableStateOf(0) }
    val homeRequests by app.homeRequests.collectAsState()
    LaunchedEffect(homeRequests) {
        if (homeRequests != lastHomeRequest && app.diagnostics.value == null) tab = 0
        lastHomeRequest = homeRequests
    }
    LaunchedEffect(tab) {
        app.currentTab = when (tab) {
            1 -> com.vendguard.sdk.KioskView.SETUP
            2 -> com.vendguard.sdk.KioskView.SUPPORT
            else -> com.vendguard.sdk.KioskView.HOME
        }
    }
    val registration = remember(enrolled) { VendGuardEnrollment.load(app) }
    val health by app.storage.collectAsState()
    var sample by remember { mutableStateOf<VendGuardTelemetry?>(null) }
    LaunchedEffect(activity, enrolled, tab) {
        if (enrolled && tab == 0) activity?.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                sample = withContext(Dispatchers.Default) { VendGuardTelemetryCollector(app).collect() }
                delay(15_000)
            }
        }
    }
    var returnTab by rememberSaveable { mutableStateOf(0) }
    fun openDiagnostics() {
        returnTab = tab
        app.showDiagnostics()
        tab = 3
    }
    fun closeDiagnostics() {
        tab = returnTab
        app.closeDiagnostics()
    }
    LaunchedEffect(diagnostics) {
        if (diagnostics != null && tab != 3) {
            returnTab = 0
            tab = 3
        } else if (diagnostics == null && tab == 3) tab = 0
    }
    var machineName by rememberSaveable { mutableStateOf("") }
    var enrollmentCode by remember { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val url = BuildConfig.VG_PILOT_BASE_URL
    val config = remember(url) { runCatching { serverConfig(url) }.getOrNull() }
    var savedUrl by remember { mutableStateOf(VendGuardEnrollment.load(app)?.baseUrl) }
    var confirmConfig by rememberSaveable { mutableStateOf(false) }

    BackHandler(tab != (if (enrolled) 0 else 1)) {
        if (tab == 3) closeDiagnostics() else tab = if (enrolled) 0 else 1
    }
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
                    Row(Modifier.fillMaxWidth().background(Color(0xFF101579)).statusBarsPadding()
                        .padding(horizontal = 18.dp).heightIn(min = 58.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        if (tab == 3) TextButton(onClick = { closeDiagnostics() }) {
                            Text("‹ Kembali", color = Color.White)
                        }
                        Text(if (tab == 3) "Diagnostik" else "VendGuard", fontSize = 22.sp,
                            color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                    }
                    if (tab != 3) SecondaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                        pilotTabs.forEachIndexed { index, label ->
                            Tab(selected = index == tab, onClick = { tab = index }, text = { Text(label) })
                        }
                    }
                }
            },
        ) { insets ->
            val scroll = key(tab) { rememberScrollState() }
            Column(
                Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(scroll).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (tab) {
                    0 -> {
                        PilotHeading(registration?.profile?.name ?: "Status perangkat")
                        Text(if (enrolled || status.startsWith("Menunggu kunci")) status else "Perangkat belum terdaftar",
                            color = if (status == "Terhubung") {
                                if (isSystemInDarkTheme()) Color(0xFF87E9AF) else Color(0xFF086637)
                            } else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (!enrolled) {
                            PilotAction("Siapkan perangkat", onClick = { tab = 1 })
                        } else {
                            DataPanel("Koneksi", listOf("Navigasi web" to if (navigationEnabled) "Aktif" else "Nonaktif",
                                "Pengecualian baterai" to if (batteryExempt) "Aktif" else "Tidak aktif"))
                            DataPanel("Perangkat", listOf(
                                "RAM bebas" to capacity(sample?.memoryFreeBytes),
                                "Penyimpanan bebas" to capacity(sample?.storageFreeBytes),
                                "Suhu baterai" to (sample?.batteryTemperatureC?.let { "$it °C" } ?: "–")))
                            Button(onClick = { openDiagnostics() }, modifier = actionSize, shape = corners) {
                                Text("Buka diagnostik")
                            }
                        }
                    }
                    1 -> {
                        PilotHeading(if (enrolled) "Setup perangkat" else "Daftarkan perangkat")
                        if (enrolled) {
                            Text("Perangkat terdaftar. Lihat status agent untuk memeriksa koneksi.")
                            OutlinedButton(onClick = { tab = 0 }) { Text("Lihat status") }
                            Text("Saat setup, periksa notifikasi permintaan, optimasi baterai, dan kendali sentuh di Pengaturan Android.")
                            OutlinedButton(onClick = { tab = 2 }) { Text("Periksa izin perangkat") }
                            if (config != null && savedUrl != null && savedUrl != config.normalizedBaseUrl) {
                                PilotAction("Terapkan konfigurasi build", enabled = !busy, onClick = { confirmConfig = true })
                            }
                        } else {
                            Text("Gunakan kode pendaftaran atau pemulihan dari admin VendGuard.")
                            if (config == null) Text(if (url.isBlank()) "Build belum memiliki konfigurasi server."
                                else "Konfigurasi server pada build belum valid.",
                                color = MaterialTheme.colorScheme.error)
                            OutlinedTextField(machineName, { machineName = it }, label = { Text("Nama mesin") },
                                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(enrollmentCode, { enrollmentCode = it }, label = { Text("Kode pendaftaran") },
                                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Button(
                                enabled = !busy && config != null && machineName.isNotBlank() && enrollmentCode.isNotBlank(),
                                modifier = actionSize, shape = corners,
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
                                            refreshBatteryExempt()
                                            savedUrl = registration.baseUrl
                                            enrollmentCode = ""
                                            message = "Pendaftaran berhasil"
                                            tab = 0
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            message = "Pendaftaran gagal. Periksa kode dan koneksi, lalu coba lagi."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                            ) { Text("Daftarkan perangkat") }
                        }
                    }
                    2 -> {
                        PilotHeading("Dukungan perangkat")
                        Text("Layar dan navigasi", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = openScreenShare, modifier = actionSize, shape = corners) { Text("Berbagi layar ke dashboard") }
                        Text("Android dapat meminta persetujuan berbagi layar.")
                        PilotAction(if (navigationEnabled) "Nonaktifkan navigasi dari web" else "Aktifkan navigasi dari web",
                            enabled = enrolled, onClick = app::toggleNavigation)
                        PilotAction("Aktifkan remote root (Tier 1)", enabled = enrolled && !busy, onClick = {
                            busy = true
                            scope.launch {
                                val ok = ScreenShareConsent.verifyRootMode(app)
                                message = if (ok) "Mode Tier 1 (root tanpa popup) aktif."
                                else "Akses root (su) belum tersedia atau ditolak. Menggunakan Tier 2."
                                busy = false
                            }
                        })
                        PilotAction("Buka pengaturan kendali sentuh", onClick = {
                            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        })
                        Text("Pemeriksaan lokal", style = MaterialTheme.typography.titleMedium)
                        PilotAction("Buka diagnostik", onClick = { openDiagnostics() })
                        PilotAction("Buka layar pemeliharaan lokal", onClick = {
                            VendGuardMaintenanceScreen.open(app, "Pemeriksaan lokal oleh petugas.", 30)
                        })
                        Text("Setelah listrik menyala", style = MaterialTheme.typography.titleMedium)
                        Text(if (homeSelected) "VendGuard dipilih sebagai beranda Android. Buka pengaturan untuk menggantinya."
                            else "Khusus unit uji. Pilih VendGuard sebagai beranda agar aplikasi tampil saat Android siap. Pertahankan beranda toko jika memakai aplikasi vending lain.")
                        PilotAction("Pilih beranda Android", enabled = enrolled, onClick = {
                            if (activity == null || !com.vendguard.sdk.device.KioskHome.choose(activity)) {
                                message = "Buka pilihan aplikasi beranda di pengaturan Android."
                            }
                        })
                        PilotAction("Atur notifikasi permintaan", enabled = enrolled, onClick = {
                            activity?.let(ScreenShareConsent::openNotificationSettings)
                        })
                        Text("Koneksi latar belakang", style = MaterialTheme.typography.titleMedium)
                        Text(if (batteryExempt) "Optimasi baterai: sudah dikecualikan" else
                            "Optimasi baterai: belum dikecualikan. Android dapat membatasi koneksi.")
                        PilotAction("Buka pengaturan baterai", enrolled, onClick = {
                            activity?.let(BackgroundReliability::openBatterySettings)
                        })
                    }
                    3 -> {
                        DataPanel("Kesehatan eMMC", listOf(
                            "Life time A" to wear(health?.lifeTimeAUsedPercent),
                            "Life time B" to wear(health?.lifeTimeBUsedPercent),
                            "Pre-EOL" to when (health?.preEolInfo) {
                                1 -> "Normal"
                                2 -> "Perhatian"
                                3 -> "Kritis"
                                else -> "–"
                            }))
                        Text(health?.detail ?: if (enrolled) "Pemeriksaan eMMC berjalan otomatis."
                            else "Daftarkan perangkat untuk memulai pemeriksaan eMMC.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        DataPanel("Penyimpanan Android", listOf("Bebas" to capacity(diagnostics?.storageFreeBytes),
                            "Total" to capacity(diagnostics?.storageTotalBytes)))
                        DataPanel("Perangkat", listOf("RAM bebas" to capacity(diagnostics?.memoryFreeBytes),
                            "Suhu baterai" to (diagnostics?.batteryTemperatureC?.let { "$it °C" } ?: "–")))
                        PilotAction("Perbarui telemetri lokal", onClick = app::showDiagnostics)
                    }
                }
                if (message.isNotBlank() && tab <= 2) {
                    Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}

@Composable
private fun PilotHeading(text: String) {
    Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun PilotAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = actionSize, shape = corners) { Text(label) }
}

private val corners = RoundedCornerShape(8.dp)
private val actionSize = Modifier.fillMaxWidth().heightIn(min = 50.dp)
private fun capacity(bytes: Long?) = bytes?.let { "%.1f GB".format(it / 1_000_000_000.0) } ?: "–"
private fun wear(value: Int?) = value?.let { "≈ $it% terpakai" } ?: "–"

@Composable
private fun DataPanel(title: String, values: List<Pair<String, String>>) {
    val colors = MaterialTheme.colorScheme
    Card(shape = corners, border = BorderStroke(1.dp, colors.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = colors.surface)) {
        Text(title, Modifier.fillMaxWidth().background(colors.surfaceVariant).padding(14.dp, 10.dp)
            .semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        values.forEachIndexed { i, (label, value) ->
            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
            Row(Modifier.fillMaxWidth().padding(14.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1.3f))
                Text(value, Modifier.weight(1f), textAlign = TextAlign.End, fontWeight = FontWeight.Medium)
            }
        }
    }
}
