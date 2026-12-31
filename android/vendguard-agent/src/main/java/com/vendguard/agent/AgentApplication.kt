package com.vendguard.agent

import android.app.Application
import android.text.format.Formatter
import com.vendguard.agent.vending.VendingCommandDispatcher
import com.vendguard.sdk.EnrollmentRecovery
import com.vendguard.sdk.KioskView
import com.vendguard.sdk.VendGuardAgent
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.VendGuardStorageHealthCollector
import com.vendguard.sdk.VendGuardTelemetryCollector
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.device.UninstallProtection
import com.vendguard.sdk.maintenance.VendGuardMaintenanceScreen
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardConnectionState
import com.vendguard.sdk.model.VendGuardRegistration
import com.vendguard.sdk.model.VendGuardStorageDiagnostic
import com.vendguard.sdk.model.VendGuardTelemetry
import com.vendguard.sdk.model.VendGuardVendingTelemetry
import com.vendguard.sdk.screen.ScreenShareConsent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AgentApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var agent: VendGuardAgent? = null
    private var connectionObserver: Job? = null
    var activityVisible = false

    private val mutableEnrolled = MutableStateFlow(false)
    val enrolled = mutableEnrolled.asStateFlow()

    private val mutableStatus = MutableStateFlow("Belum terdaftar")
    val status = mutableStatus.asStateFlow()

    private val mutableTelemetry = MutableStateFlow<VendGuardTelemetry?>(null)
    val telemetry = mutableTelemetry.asStateFlow()

    private val mutableStorage = MutableStateFlow<VendGuardStorageDiagnostic?>(null)
    val storage = mutableStorage.asStateFlow()

    private val mutableVending = MutableStateFlow<VendGuardVendingTelemetry?>(null)
    val vending = mutableVending.asStateFlow()

    @Volatile
    private var lastVendingRawJson: String? = null

    override fun onCreate() {
        super.onCreate()
        UninstallProtection.enforceDeviceOwnerProtection(this)
        lastVendingRawJson = getSharedPreferences("vendguard_vending_cache", MODE_PRIVATE)
            .getString("last_payload", null)
        EnrollmentRecovery.restore(this, scope, pending = {
            mutableStatus.value = "Menunggu kunci Android. Registrasi tersimpan tetap dipertahankan."
        }, ready = {
            if (agent == null) startAgent(it)
        })
    }

    fun startAgent(registration: VendGuardRegistration) {
        agent?.stop()
        connectionObserver?.cancel()
        mutableEnrolled.value = true
        ScreenShareConsent.startBackgroundMonitoring(this)
        val rebooter = DeviceOwnerRebooter(this)
        val current = VendGuardAgent(
            this,
            registration,
            mapOf(
                VendGuardActionType.OPEN_MAINTENANCE to {
                    VendGuardMaintenanceScreen.open(this, "Pemeliharaan dimulai oleh operator VendGuard.", 60)
                    val opened = withTimeoutOrNull(3_000) {
                        while (!VendGuardMaintenanceScreen.isVisible) delay(100)
                        true
                    }
                    if (opened == true) VendGuardActionResult.success("Pemeliharaan aktif selama maksimal 60 detik")
                    else VendGuardActionResult.failure("Android tidak dapat membuka layar pemeliharaan")
                },
                VendGuardActionType.REFRESH_STATUS to {
                    val value = VendGuardTelemetryCollector(this).collect()
                    mutableTelemetry.value = value
                    val emmc = mutableStorage.value
                    val chip = VendGuardStorageHealthCollector.storageChipLabel(emmc?.detail)
                    val eolLabel = VendGuardStorageHealthCollector.preEolLabel(emmc?.preEolInfo)
                    val mem = Formatter.formatShortFileSize(this, value.memoryFreeBytes)
                    val disk = Formatter.formatShortFileSize(this, value.storageFreeBytes)
                    VendGuardActionResult.success(
                        "Kesehatan diperbarui: RAM bebas $mem · Storage bebas $disk · $chip $eolLabel",
                    )
                },
                VendGuardActionType.DEVICE_OWNER_REBOOT to {
                    rebooter.schedule(scope)
                },
            ),
        )
        agent = current
        current.currentView = {
            when {
                VendGuardMaintenanceScreen.isVisible -> KioskView.MAINTENANCE
                activityVisible -> KioskView.SETUP
                else -> KioskView.BACKGROUND
            }
        }
        current.vendingCommandHandler = { cmd ->
            VendingCommandDispatcher.dispatch(this, cmd)
        }
        lastVendingRawJson?.let { cached ->
            current.updateVendingTelemetry(cached)?.let { mutableVending.value = it }
        }
        current.start(scope)
        mutableTelemetry.value = VendGuardTelemetryCollector(this).collect()
        connectionObserver = scope.launch {
            launch { current.storageHealth.collect { mutableStorage.value = it } }
            launch { current.vendingTelemetry.collect { if (it != null) mutableVending.value = it } }
            current.connection.collect { state ->
                mutableStatus.value = when (state) {
                    VendGuardConnectionState.DELETED -> {
                        if (agent === current) {
                            agent = null
                            mutableEnrolled.value = false
                        }
                        "Perangkat dihapus oleh admin. Daftarkan ulang."
                    }
                    VendGuardConnectionState.ONLINE -> "Agen aktif · Terhubung ke server"
                    VendGuardConnectionState.CONNECTING -> "Agen aktif · Menghubungkan…"
                    VendGuardConnectionState.BACKING_OFF -> "Agen aktif · Terputus, mencoba ulang"
                    VendGuardConnectionState.STOPPED -> "Agen berhenti"
                }
            }
        }
    }

    suspend fun refreshHealthNow(): VendGuardStorageDiagnostic {
        mutableTelemetry.value = VendGuardTelemetryCollector(this).collect()
        val current = agent
        val result = if (current != null) {
            runCatching { current.checkAndUploadStorageHealth(allowRootPrompt = true) }
                .getOrElse { VendGuardStorageHealthCollector().collect() }
        } else {
            VendGuardStorageHealthCollector().collect()
        }
        mutableStorage.value = result
        return result
    }

    fun onVendingTelemetryReceived(rawJson: String) {
        lastVendingRawJson = rawJson
        getSharedPreferences("vendguard_vending_cache", MODE_PRIVATE)
            .edit()
            .putString("last_payload", rawJson)
            .apply()
        agent?.updateVendingTelemetry(rawJson)?.let { parsed ->
            mutableVending.value = parsed
        }
    }
}
