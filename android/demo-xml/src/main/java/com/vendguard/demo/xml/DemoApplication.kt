package com.vendguard.demo.xml

import android.app.Application
import com.vendguard.sdk.EnrollmentRecovery
import com.vendguard.sdk.KioskView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.vendguard.sdk.device.KioskHome
import com.vendguard.sdk.VendGuardAgent
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.VendGuardTelemetryCollector
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.device.UninstallProtection
import com.vendguard.sdk.maintenance.VendGuardMaintenanceScreen
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardRegistration
import com.vendguard.sdk.model.VendGuardConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DemoApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var agent: VendGuardAgent? = null
    private var connectionObserver: Job? = null
    var mainVisible = false
    var currentTab = KioskView.HOME
    private val mutableHomeRequests = MutableStateFlow(0)
    val homeRequests = mutableHomeRequests.asStateFlow()
    private val mutableDiagnostics = MutableStateFlow<String?>(null)
    val diagnostics = mutableDiagnostics.asStateFlow()
    private val mutableStorage = MutableStateFlow<com.vendguard.sdk.model.VendGuardStorageDiagnostic?>(null)
    val storage = mutableStorage.asStateFlow()
    private val mutableNavigationEnabled = MutableStateFlow(false)
    val navigationEnabled = mutableNavigationEnabled.asStateFlow()
    private val mutableEnrolled = MutableStateFlow(false)
    val enrolled = mutableEnrolled.asStateFlow()
    private val mutableStatus = MutableStateFlow("Belum terhubung")
    val status = mutableStatus.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        UninstallProtection.enforceDeviceOwnerProtection(this)
        EnrollmentRecovery.restore(this, scope, pending = {
            mutableStatus.value = "Menunggu kunci Android. Registrasi tersimpan tetap dipertahankan."
        }, ready = { if (agent == null) startAgent(it) })
    }

    fun startAgent(registration: VendGuardRegistration) {
        agent?.stop()
        connectionObserver?.cancel()
        mutableEnrolled.value = true
        mutableNavigationEnabled.value = VendGuardEnrollment.isKioskNavigationEnabled(registration)
        val rebooter = DeviceOwnerRebooter(this)
        agent = VendGuardAgent(
            this,
            registration,
            mapOf(
                VendGuardActionType.KIOSK_HOME to { navigate(VendGuardActionType.KIOSK_HOME) },
                VendGuardActionType.KIOSK_BACK to { navigate(VendGuardActionType.KIOSK_BACK) },
                VendGuardActionType.KIOSK_DIAGNOSTICS to { navigate(VendGuardActionType.KIOSK_DIAGNOSTICS) },
                VendGuardActionType.OPEN_MAINTENANCE to {
                    VendGuardMaintenanceScreen.open(this, "Pemeliharaan dimulai oleh operator VendGuard.", 60)
                    val opened = withTimeoutOrNull(3_000) {
                        while (!VendGuardMaintenanceScreen.isVisible) delay(100)
                        true
                    }
                    if (opened == true) VendGuardActionResult.success("Pemeliharaan aktif selama maksimal 60 detik")
                    else VendGuardActionResult.failure("Android tidak menampilkan pemeliharaan. Periksa beranda kiosk.")
                },
                VendGuardActionType.REFRESH_STATUS to {
                    val value = VendGuardTelemetryCollector(this).collect()
                    VendGuardActionResult.success("Telemetri diperbarui: RAM bebas ${value.memoryFreeBytes} byte")
                },
                VendGuardActionType.DEVICE_OWNER_REBOOT to {
                    rebooter.schedule(scope)
                },
            ),
        ).also { current ->
            current.currentView = {
                when {
                    VendGuardMaintenanceScreen.isVisible -> KioskView.MAINTENANCE
                    !mainVisible -> KioskView.BACKGROUND
                    mutableDiagnostics.value != null -> KioskView.DIAGNOSTICS
                    else -> currentTab
                }
            }
            current.start(scope)
            connectionObserver = scope.launch {
                launch { current.storageHealth.collect { mutableStorage.value = it } }
                current.connection.collect { state ->
                    mutableStatus.value = when (state) {
                        VendGuardConnectionState.DELETED -> {
                            if (agent === current) {
                                agent = null
                                mutableEnrolled.value = false
                            }
                            "Perangkat dihapus oleh admin. Daftarkan ulang."
                        }
                        VendGuardConnectionState.ONLINE -> "Terhubung"
                        VendGuardConnectionState.CONNECTING -> "Menghubungkan…"
                        VendGuardConnectionState.BACKING_OFF -> "Terputus · mencoba kembali"
                        VendGuardConnectionState.STOPPED -> "Koneksi berhenti"
                    }
                }
            }
        }
    }

    fun toggleNavigation() {
        runCatching {
            VendGuardEnrollment.setKioskNavigation(this, !mutableNavigationEnabled.value)
        }.onSuccess { updated -> updated?.let(::startAgent) }
            .onFailure { mutableStatus.value = "Pengaturan navigasi gagal disimpan." }
    }

    fun showDiagnostics() {
        val telemetry = VendGuardTelemetryCollector(this).collect()
        val memory = android.text.format.Formatter.formatShortFileSize(this, telemetry.memoryFreeBytes)
        val storage = android.text.format.Formatter.formatShortFileSize(this, telemetry.storageFreeBytes)
        mutableDiagnostics.value = "RAM bebas $memory\nPenyimpanan bebas $storage\n" +
            "Suhu CPU/SoC ${telemetry.cpuTemperatureC?.let { "$it °C" } ?: "–"}"
    }

    private suspend fun navigate(type: VendGuardActionType): VendGuardActionResult {
        if (!mutableNavigationEnabled.value) return VendGuardActionResult.failure("Navigasi dinonaktifkan di kiosk")
        if (!mainVisible && !VendGuardMaintenanceScreen.isVisible) {
            if (type == VendGuardActionType.KIOSK_BACK || !KioskHome.resumeManaged(this) { mainVisible }) {
                return VendGuardActionResult.failure("Kiosk belum tampil. Periksa beranda Android dan kunci layar.")
            }
        }
        if (!mutableNavigationEnabled.value) return VendGuardActionResult.failure("Navigasi dinonaktifkan di kiosk")
        if (type == VendGuardActionType.KIOSK_BACK && VendGuardMaintenanceScreen.close()) {
            return VendGuardActionResult.success("Kembali dari mode pemeliharaan")
        }
        VendGuardMaintenanceScreen.close()
        if (type == VendGuardActionType.KIOSK_DIAGNOSTICS) {
            showDiagnostics()
            return VendGuardActionResult.success("Diagnostik kiosk ditampilkan")
        }
        mutableDiagnostics.value = null
        mutableHomeRequests.value++
        return VendGuardActionResult.success("Beranda kiosk aktif")
    }
}

