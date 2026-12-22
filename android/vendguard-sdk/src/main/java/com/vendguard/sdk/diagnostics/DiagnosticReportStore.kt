package com.vendguard.sdk.diagnostics

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
internal data class DiagnosticReportEntry(
    val test: String,
    val status: String,
    val detail: String = "",
)

@Serializable
internal data class DiagnosticReport(
    val reportId: String,
    val results: List<DiagnosticReportEntry>,
)

internal class DiagnosticReportStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("vendguard_hardware_checkup", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): DiagnosticReport? = runCatching {
        preferences.getString("report", null)?.let { json.decodeFromString<DiagnosticReport>(it) }
    }.getOrNull()

    fun save(results: Map<DiagnosticTest, DiagnosticResult>, details: Map<DiagnosticTest, String>) {
        val report = DiagnosticReport(
            reportId = UUID.randomUUID().toString(),
            results = DiagnosticTest.entries.map { test ->
                DiagnosticReportEntry(test.name, (results[test] ?: DiagnosticResult.NOT_RUN).name,
                    details[test].orEmpty().take(160))
            },
        )
        preferences.edit().putString("report", json.encodeToString(report)).apply()
    }
}
