package com.vendguard.sdk.diagnostics

import android.content.Context
import com.vendguard.sdk.internal.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Independent checkup upload, using the enrolled device's existing credentials. */
internal class DiagnosticReportSync(
    context: Context,
    private val http: HttpClient,
    private val headers: Map<String, String>,
) {
    private val store = DiagnosticReportStore(context)

    suspend fun run() {
        var sentReport: String? = null
        while (currentCoroutineContext().isActive) {
            val pending = store.load()
            if (pending != null && pending.reportId != sentReport) {
                try {
                    http.post("/api/v1/device/diagnostics/checkup", Json.encodeToString(pending), headers)
                    sentReport = pending.reportId
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A failed checkup sync must not interrupt heartbeat or host actions.
                }
            }
            delay(15_000)
        }
    }
}
