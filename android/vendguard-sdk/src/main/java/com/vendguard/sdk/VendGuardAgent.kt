package com.vendguard.sdk

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.PowerManager
import android.provider.Settings
import com.vendguard.sdk.device.KioskHome
import com.vendguard.sdk.privileged.PrivilegedCaptureBridge
import com.vendguard.sdk.screen.ScreenShareConsent
import com.vendguard.sdk.screen.ScreenShareService
import com.vendguard.sdk.internal.HttpClient
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.device.UninstallProtection
import com.vendguard.sdk.model.ActionResultRequest
import com.vendguard.sdk.model.HeartbeatRequest
import com.vendguard.sdk.model.HeartbeatResponse
import com.vendguard.sdk.model.RemoteReadiness
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardConnectionState
import com.vendguard.sdk.model.VendGuardRegistration
import com.vendguard.sdk.model.VendGuardMachineTelemetry
import com.vendguard.sdk.model.VendGuardStorageDiagnostic
import com.vendguard.sdk.model.VendGuardRemoteAction
import com.vendguard.sdk.model.VendGuardVendingCommand
import com.vendguard.sdk.model.VendGuardVendingTelemetry
import com.vendguard.sdk.model.VendingCommandWire
import com.vendguard.sdk.screen.BackgroundReliability
import com.vendguard.sdk.screen.ScreenInputService
import com.vendguard.sdk.screen.ScreenRequestMonitorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class KioskView { HOME, SETUP, SUPPORT, DIAGNOSTICS, MAINTENANCE, BACKGROUND }

typealias VendGuardActionHandler = suspend (VendGuardRemoteAction) -> VendGuardActionResult

class VendGuardAgent(
    context: Context,
    private val registration: VendGuardRegistration,
    private val handlers: Map<VendGuardActionType, VendGuardActionHandler>,
) {
    private val appContext = context.applicationContext
    private val telemetry = VendGuardTelemetryCollector(appContext)
    private val http = HttpClient(registration.baseUrl)
    private val actionHttp = HttpClient(registration.baseUrl, timeoutSeconds = 4, retry = false)
    private val json = Json { ignoreUnknownKeys = false }
    private val lenientJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var job: Job? = null
    @Volatile private var confirmedRoot: Boolean? = null
    @Volatile private var latestMachineTelemetry: VendGuardMachineTelemetry? = null
    @Volatile private var pendingVendingJson: String? = null
    @Volatile private var pendingVendingVersion: Long = 0L
    private val mutableConnection = MutableStateFlow(VendGuardConnectionState.STOPPED)
    val connection: StateFlow<VendGuardConnectionState> = mutableConnection.asStateFlow()
    private val mutableStorage = MutableStateFlow<VendGuardStorageDiagnostic?>(null)
    val storageHealth: StateFlow<VendGuardStorageDiagnostic?> = mutableStorage.asStateFlow()
    private val mutableVending = MutableStateFlow<VendGuardVendingTelemetry?>(null)
    val vendingTelemetry: StateFlow<VendGuardVendingTelemetry?> = mutableVending.asStateFlow()

    /** Optional Phase 2 handler for remote vending controller commands (forwarded via IPC to Fastmart Box). */
    var vendingCommandHandler: (suspend (VendGuardVendingCommand) -> VendGuardActionResult)? = null

    init {
        require(handlers.keys.containsAll(registration.allowedActions)) {
            "Semua aksi yang diiklankan saat enrollment harus memiliki handler"
        }
    }

    /** The host supplies a screen name on the main thread, never pixels or form values. */
    var currentView: (() -> KioskView)? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        UninstallProtection.enforceDeviceOwnerProtection(appContext)
        job = scope.launch(Dispatchers.IO) {
            launch { monitorStorageHealth() }
            launch { syncVendingTelemetryLoop() }
            launch { pollVendingCommandsLoop() }
            launch { com.vendguard.sdk.diagnostics.DiagnosticReportSync(appContext, http, authHeaders()).run() }
            launch { com.vendguard.sdk.device.DevicePresenceMonitor(registration.baseUrl, authHeaders()).run() }
            var backoffSeconds = 2L
            var readinessSupported = false
            var recoveryV2 = false
            while (isActive) {
                try {
                    mutableConnection.value = VendGuardConnectionState.CONNECTING
                    val heartbeat = HeartbeatRequest(
                        sdkVersion = VendGuardEnrollment.SDK_VERSION,
                        androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
                        model = Build.MANUFACTURER + " " + Build.MODEL,
                        allowedActions = registration.allowedActions.sortedBy { it.name },
                        telemetry = telemetry.collect(),
                        machineTelemetry = latestMachineTelemetry,
                        remoteReadiness = if (readinessSupported) try {
                            readiness(recoveryV2)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null // A failed device probe must not block heartbeats or app commands.
                        } else null,
                    )
                    val response = json.decodeFromString<HeartbeatResponse>(
                        http.post(
                            "/api/v1/device/heartbeat",
                            json.encodeToString(heartbeat),
                            authHeaders() + mapOf("X-VendGuard-Action-Poll" to "1", "X-VendGuard-Remote-Readiness" to "1",
                                "X-VendGuard-Recovery" to "2"),
                        ),
                    )
                    val initialReport = response.supportsRemoteReadiness && !readinessSupported
                    readinessSupported = response.supportsRemoteReadiness
                    recoveryV2 = response.supportsRecoveryV2
                    mutableConnection.value = VendGuardConnectionState.ONLINE
                    val heartbeatAt = SystemClock.elapsedRealtime()
                    response.action?.let { execute(it) }
                    backoffSeconds = 2
                    if (initialReport || response.action != null) {
                        delay(2_000)
                        continue
                    }
                    val nextHeartbeat = heartbeatAt + response.nextHeartbeatSeconds.coerceIn(15, 120) * 1_000
                    waitForHeartbeat(nextHeartbeat, response.nextActionPollSeconds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (error is com.vendguard.sdk.internal.VendGuardHttpException && error.status == 410 && error.message?.contains("\"device_deleted\"") == true) {
                        val saved = VendGuardEnrollment.load(appContext)
                        if (saved?.deviceId == registration.deviceId && saved.deviceToken == registration.deviceToken) {
                            VendGuardEnrollment.clear(appContext)
                        }
                        mutableConnection.value = VendGuardConnectionState.DELETED
                        job?.cancel()
                        return@launch
                    }
                    readinessSupported = false
                    mutableConnection.value = VendGuardConnectionState.BACKING_OFF
                    delay(backoffSeconds * 1_000)
                    backoffSeconds = (backoffSeconds * 2).coerceAtMost(60)
                }
            }
        }
    }

    private suspend fun readiness(extended: Boolean): RemoteReadiness {
        val manager = appContext.getSystemService(NotificationManager::class.java)
        val lock = appContext.getSystemService(KeyguardManager::class.java)
        val isDeviceOwner = DeviceOwnerRebooter(appContext).isSupported()
        val touchEnabled = ScreenInputService.isEnabled(appContext)
        val touchReady = ScreenInputService.isReady()
        val rootReady = PrivilegedCaptureBridge.isRootReady(appContext)
        val hasRoot = if (rootReady || confirmedRoot == true) true else confirmedRoot
        val tier = when {
            rootReady -> "PRIVILEGED_ROOT"
            touchEnabled && touchReady && (Build.VERSION.SDK_INT < 29 || isDeviceOwner ||
                (Build.VERSION.SDK_INT < 34 && Settings.canDrawOverlays(appContext))) -> "AUTO_CONSENT"
            else -> "ANDROID_CONSENT"
        }
        val basic = RemoteReadiness(
            apiLevel = Build.VERSION.SDK_INT,
            deviceOwner = isDeviceOwner,
            touchEnabled = touchEnabled,
            batteryExempt = BackgroundReliability.isBatteryExempt(appContext),
            notificationsEnabled = manager.areNotificationsEnabled(),
            monitorRunning = ScreenRequestMonitorService.running,
            deviceLocked = lock.isDeviceLocked || lock.isKeyguardLocked,
        )
        if (!extended) return basic
        val now = SystemClock.elapsedRealtime()
        return basic.copy(
            captureTier = tier,
            hasRoot = hasRoot,
            homeSelected = KioskHome.isDefault(appContext),
            screenInteractive = appContext.getSystemService(PowerManager::class.java).isInteractive,
            touchReady = touchReady,
            requestNotifications = ScreenRequestMonitorService.channelOpen(manager, ScreenRequestMonitorService.REQUEST_CHANNEL),
            sessionNotifications = ScreenRequestMonitorService.channelOpen(manager, ScreenShareService.CHANNEL),
            pollAgeSeconds = ScreenRequestMonitorService.pollAgeSeconds(now),
            uptimeSeconds = now / 1_000,
            sharing = ScreenShareConsent.sharingActive,
            hostView = withContext(Dispatchers.Main.immediate) { currentView?.invoke()?.name },
        )
    }

    private suspend fun waitForHeartbeat(nextHeartbeat: Long, pollSeconds: Long?) {
        if (pollSeconds != null && VendGuardEnrollment.isKioskNavigationEnabled(registration)) {
            val pollMillis = pollSeconds.coerceIn(2, 15) * 1_000
            while (nextHeartbeat - SystemClock.elapsedRealtime() > pollMillis) {
                delay(pollMillis)
                try {
                    val payload = actionHttp.post("/api/v1/device/actions/poll", "{}", authHeaders())
                    if (payload.isNotBlank()) {
                        execute(json.decodeFromString<VendGuardRemoteAction>(payload))
                        delay(500) // Report the resulting host state without waiting 30 seconds.
                        return
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // After a polling error, use the next regular heartbeat before retrying.
                    break
                }
            }
        }
        delay((nextHeartbeat - SystemClock.elapsedRealtime()).coerceAtLeast(0))
    }

    fun stop() {
        job?.cancel()
        job = null
        mutableConnection.value = VendGuardConnectionState.STOPPED
    }

    /** Forward readings received by the host vending app; this never talks to the machine controller. */
    fun updateMachineTelemetry(value: VendGuardMachineTelemetry) {
        require(value.doorStatus == null || value.doorStatus in setOf("OPEN", "CLOSED", "UNKNOWN"))
        require((value.temperatureDisplay?.length ?: 0) <= 64 && value.temperatureDisplay?.contains('\n') != true)
        latestMachineTelemetry = value
    }

    /** Accepts a full JSON vending snapshot from the Fastmart Box IPC bridge and queues upload. */
    fun updateVendingTelemetry(rawJson: String): VendGuardVendingTelemetry? {
        val parsed = runCatching { lenientJson.decodeFromString<VendGuardVendingTelemetry>(rawJson) }.getOrNull()
            ?: return null
        val door = parsed.doorStatus.takeIf { it in setOf("OPEN", "CLOSED", "UNKNOWN") }
        val temp = parsed.temperatureDisplay.takeIf { it.isNotBlank() && it.length <= 64 && !it.contains('\n') }
        if (door != null || temp != null) {
            latestMachineTelemetry = VendGuardMachineTelemetry(
                doorStatus = door ?: latestMachineTelemetry?.doorStatus,
                temperatureDisplay = temp ?: latestMachineTelemetry?.temperatureDisplay,
            )
        }
        mutableVending.value = parsed
        pendingVendingJson = lenientJson.encodeToString(parsed)
        pendingVendingVersion += 1L
        return parsed
    }

    private suspend fun syncVendingTelemetryLoop() {
        var uploadedVersion = 0L
        while (kotlin.coroutines.coroutineContext.isActive) {
            val targetVersion = pendingVendingVersion
            val payload = pendingVendingJson
            if (payload != null && targetVersion != uploadedVersion) {
                try {
                    http.post("/api/v1/device/vending/telemetry", payload, authHeaders())
                    uploadedVersion = targetVersion
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    delay(5_000L)
                    continue
                }
            }
            delay(1_500L)
        }
    }

    private suspend fun pollVendingCommandsLoop() {
        while (kotlin.coroutines.coroutineContext.isActive) {
            val handler = vendingCommandHandler
            if (handler == null) {
                delay(5_000L)
                continue
            }
            var waitMs = 3_000L
            try {
                val payload = actionHttp.post("/api/v1/device/vending/commands/poll", "{}", authHeaders())
                if (payload.isNotBlank()) {
                    val wire = lenientJson.decodeFromString<VendingCommandWire>(payload)
                    val cmd = VendGuardVendingCommand(
                        id = wire.id,
                        commandType = wire.commandType,
                        payloadJson = wire.payload.toString(),
                        expiresAt = wire.expiresAt,
                    )
                    val result = try {
                        handler(cmd)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        VendGuardActionResult.failure(error.message ?: "Eksekusi perintah vending gagal")
                    }
                    runCatching {
                        http.post(
                            "/api/v1/device/vending/commands/${cmd.id}/result",
                            json.encodeToString(ActionResultRequest(result.success, result.message.take(500))),
                            authHeaders(),
                        )
                    }
                    waitMs = 500L
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: com.vendguard.sdk.internal.VendGuardHttpException) {
                if (error.status in listOf(401, 403, 404, 410)) waitMs = 30_000L
            } catch (_: Exception) {
                waitMs = 8_000L
            }
            delay(waitMs)
        }
    }

    private suspend fun monitorStorageHealth() {
        val collector = VendGuardStorageHealthCollector()
        while (kotlin.coroutines.coroutineContext.isActive) {
            // Use su automatically only when root was already granted so unapproved devices never see prompts.
            val useRoot = PrivilegedCaptureBridge.isRootReady(appContext, allowPrompt = false)
            val result = if (useRoot) collector.collect() else collector.collectAutomatically()
            if (result.source == "SYSFS_ROOT") {
                confirmedRoot = true
                PrivilegedCaptureBridge.markRootConfirmed(appContext, true)
            }
            mutableStorage.value = result
            val sent = try {
                http.post("/api/v1/device/diagnostics/storage", json.encodeToString(result), authHeaders())
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.io.IOException) {
                false
            }
            delay(if (sent) 6 * 60 * 60 * 1_000L else 15 * 60 * 1_000L)
        }
    }

    /** Call only after an operator taps diagnostics or during trusted agent refresh. */
    suspend fun checkAndUploadStorageHealth(allowRootPrompt: Boolean = true): VendGuardStorageDiagnostic {
        val collector = VendGuardStorageHealthCollector()
        val result = withContext(Dispatchers.IO) {
            if (allowRootPrompt || PrivilegedCaptureBridge.isRootReady(appContext, allowPrompt = false)) {
                collector.collect()
            } else {
                collector.collectAutomatically()
            }
        }
        // Only report positive evidence from an authorized diagnostic.
        if (result.source == "SYSFS_ROOT") {
            confirmedRoot = true
            PrivilegedCaptureBridge.markRootConfirmed(appContext, true)
        }
        mutableStorage.value = result
        http.post("/api/v1/device/diagnostics/storage", json.encodeToString(result), authHeaders())
        return result
    }

    suspend fun checkAndUploadStorageHealth(): VendGuardStorageDiagnostic =
        checkAndUploadStorageHealth(allowRootPrompt = true)

    private suspend fun execute(action: VendGuardRemoteAction) {
        val handler = handlers[action.type]?.takeIf { action.type in registration.allowedActions }
        val result = if (handler == null) {
            VendGuardActionResult.failure("Aksi tidak termasuk allowlist aplikasi host")
        } else {
            try {
                if (action.type == VendGuardActionType.REFRESH_STATUS) {
                    runCatching { checkAndUploadStorageHealth(allowRootPrompt = false) }
                }
                withContext(Dispatchers.Main.immediate) { handler(action) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                VendGuardActionResult.failure(error.message ?: "Handler gagal")
            }
        }
        runCatching {
            http.post(
                "/api/v1/device/actions/${action.id}/result",
                json.encodeToString(ActionResultRequest(result.success, result.message.take(500))),
                authHeaders(),
            )
        }
    }

    private fun authHeaders(): Map<String, String> = mapOf(
        "X-Device-Id" to registration.deviceId,
        "Authorization" to "Bearer ${registration.deviceToken}",
    )
}

