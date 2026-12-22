package com.vendguard.sdk.device

import com.vendguard.sdk.internal.HttpClient
import com.vendguard.sdk.internal.VendGuardHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Lightweight connectivity signal, separate from telemetry and remote actions. */
internal class DevicePresenceMonitor(baseUrl: String, private val headers: Map<String, String>) {
    private val http = HttpClient(baseUrl, timeoutSeconds = 2, retry = false)

    suspend fun run() {
        while (currentCoroutineContext().isActive) {
            var delayMillis = 2_000L
            try {
                http.post("/api/v1/device/presence", "{}", headers)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: VendGuardHttpException) {
                // Older servers or expired credentials need fewer retries. The
                // existing heartbeat remains responsible for registration state.
                if (error.status in listOf(401, 403, 404, 410)) delayMillis = 30_000L
            } catch (_: Exception) {
                // Loss of connectivity expires the server-side presence lease.
            }
            delay(delayMillis)
        }
    }
}
