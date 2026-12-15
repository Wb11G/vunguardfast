package com.vendguard.demo.xml

import android.app.Application
import com.vendguard.sdk.VendGuardAgent
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.VendGuardTelemetryCollector
import com.vendguard.sdk.VendGuardStorageHealthCollector
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.maintenance.VendGuardMaintenanceScreen
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardRegistration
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
    private val mutableDiagnostics = MutableStateFlow<String?>(null)
    val diagnostics = mutableDiagnostics.asStateFlow()
    private val mutableNavigationEnabled = MutableStateFlow(false)
    val navigationEnabled = mutableNavigationEnabled.asStateFlow()
    private val mutableEnrolled = MutableStateFlow(false)
    val enrolled = mutableEnrolled.asStateFlow()
    private val mutableStatus = MutableStateFlow("Belum terhubung")
    val status = mutableStatus.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        VendGuardEnrollment.load(this)?.let(::startAgent)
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
                    VendGuardActionResult.success("Layar pemeliharaan dibuka selama maksimal 60 detik")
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
            current.start(scope)
            connectionObserver = scope.launch { current.connection.collect { mutableStatus.value = "Agent: $it" } }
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
        mutableDiagnostics.value = "RAM bebas ${telemetry.memoryFreeBytes} byte · " +
            "Penyimpanan bebas ${telemetry.storageFreeBytes} byte · " +
            "Suhu baterai ${telemetry.batteryTemperatureC ?: "–"} °C"
    }

    fun checkStorageHealth() {
        scope.launch {
            val current = agent
            val result = if (current != null) {
                runCatching { current.checkAndUploadStorageHealth() }
                    .getOrElse { VendGuardStorageHealthCollector().collect() }
            } else {
                VendGuardStorageHealthCollector().collect()
            }
            mutableDiagnostics.value = (mutableDiagnostics.value.orEmpty() + "\n" +
                "eMMC: A ${result.lifeTimeAUsedPercent?.let { "≈ $it% terpakai" } ?: "–"}, " +
                "B ${result.lifeTimeBUsedPercent?.let { "≈ $it% terpakai" } ?: "–"}, " +
                "Pre-EOL ${result.preEolInfo ?: "–"} · ${result.detail}").trim()
        }
    }

    private fun navigate(type: VendGuardActionType): VendGuardActionResult {
        if (!mutableNavigationEnabled.value || (!mainVisible && !VendGuardMaintenanceScreen.isVisible)) {
            return VendGuardActionResult.failure("Navigasi memerlukan layar kiosk aktif dan izin pada setup lokal")
        }
        if (type == VendGuardActionType.KIOSK_BACK && VendGuardMaintenanceScreen.close()) {
            return VendGuardActionResult.success("Kembali dari mode pemeliharaan")
        }
        VendGuardMaintenanceScreen.close()
        if (type == VendGuardActionType.KIOSK_DIAGNOSTICS) {
            showDiagnostics()
            return VendGuardActionResult.success("Diagnostik kiosk ditampilkan")
        }
        mutableDiagnostics.value = null
        return VendGuardActionResult.success("Beranda kiosk aktif")
    }
}

