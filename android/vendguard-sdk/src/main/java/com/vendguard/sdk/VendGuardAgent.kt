package com.vendguard.sdk

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.vendguard.sdk.internal.HttpClient
import com.vendguard.sdk.model.ActionResultRequest
import com.vendguard.sdk.model.HeartbeatRequest
import com.vendguard.sdk.model.HeartbeatResponse
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardConnectionState
import com.vendguard.sdk.model.VendGuardRegistration
import com.vendguard.sdk.model.VendGuardMachineTelemetry
import com.vendguard.sdk.model.VendGuardStorageDiagnostic
import com.vendguard.sdk.model.VendGuardRemoteAction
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

typealias VendGuardActionHandler = suspend (VendGuardRemoteAction) -> VendGuardActionResult

class VendGuardAgent(
    context: Context,
    private val registration: VendGuardRegistration,
    private val handlers: Map<VendGuardActionType, VendGuardActionHandler>,
) {
    private val telemetry = VendGuardTelemetryCollector(context.applicationContext)
    private val http = HttpClient(registration.baseUrl)
    private val actionHttp = HttpClient(registration.baseUrl, timeoutSeconds = 4, retry = false)
    private val json = Json { ignoreUnknownKeys = false }
    private var job: Job? = null
    @Volatile private var latestMachineTelemetry: VendGuardMachineTelemetry? = null
    private val mutableConnection = MutableStateFlow(VendGuardConnectionState.STOPPED)
    val connection: StateFlow<VendGuardConnectionState> = mutableConnection.asStateFlow()

    init {
        require(handlers.keys.containsAll(registration.allowedActions)) {
            "Semua aksi yang diiklankan saat enrollment harus memiliki handler"
        }
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            var backoffSeconds = 2L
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
                    )
                    val response = json.decodeFromString<HeartbeatResponse>(
                        http.post(
                            "/api/v1/device/heartbeat",
                            json.encodeToString(heartbeat),
                            authHeaders() + ("X-VendGuard-Action-Poll" to "1"),
                        ),
                    )
                    mutableConnection.value = VendGuardConnectionState.ONLINE
                    val heartbeatAt = SystemClock.elapsedRealtime()
                    response.action?.let { execute(it) }
                    backoffSeconds = 2
                    val nextHeartbeat = heartbeatAt + response.nextHeartbeatSeconds.coerceIn(15, 120) * 1_000
                    waitForHeartbeat(nextHeartbeat, response.nextActionPollSeconds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    mutableConnection.value = VendGuardConnectionState.BACKING_OFF
                    delay(backoffSeconds * 1_000)
                    backoffSeconds = (backoffSeconds * 2).coerceAtMost(60)
                }
            }
        }
    }

    private suspend fun waitForHeartbeat(nextHeartbeat: Long, pollSeconds: Long?) {
        if (pollSeconds != null && VendGuardEnrollment.isKioskNavigationEnabled(registration)) {
            val pollMillis = pollSeconds.coerceIn(2, 15) * 1_000
            while (nextHeartbeat - SystemClock.elapsedRealtime() > pollMillis) {
                delay(pollMillis)
                try {
                    val payload = actionHttp.post("/api/v1/device/actions/poll", "{}", authHeaders())
                    if (payload.isNotBlank()) execute(json.decodeFromString<VendGuardRemoteAction>(payload))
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

    /** Call only after an operator taps diagnostics; this may show the device's root manager prompt. */
    suspend fun checkAndUploadStorageHealth(): VendGuardStorageDiagnostic {
        val result = withContext(Dispatchers.IO) { VendGuardStorageHealthCollector().collect() }
        http.post("/api/v1/device/diagnostics/storage", json.encodeToString(result), authHeaders())
        return result
    }

    private suspend fun execute(action: VendGuardRemoteAction) {
        val handler = handlers[action.type]?.takeIf { action.type in registration.allowedActions }
        val result = if (handler == null) {
            VendGuardActionResult.failure("Aksi tidak termasuk allowlist aplikasi host")
        } else {
            try {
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

