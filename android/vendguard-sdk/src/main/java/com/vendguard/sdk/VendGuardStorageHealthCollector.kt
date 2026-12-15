package com.vendguard.sdk

import com.vendguard.sdk.model.VendGuardStorageDiagnostic
import java.io.File
import java.util.concurrent.TimeUnit

/** Reads standard eMMC EXT_CSD sysfs attributes on explicit operator request only. */
class VendGuardStorageHealthCollector {
    fun collect(): VendGuardStorageDiagnostic {
        val paths = listOf(
            "/sys/block/mmcblk0/device/life_time",
            "/sys/block/mmcblk0/device/pre_eol_info",
        )
        val userValues = paths.map { path -> runCatching { File(path).takeIf(File::canRead)?.readText()?.trim() }.getOrNull() }
        if (userValues.any { it != null }) return map(userValues, "SYSFS_USER")
        val command = paths.joinToString("; ") { "cat $it 2>/dev/null" }
        val process = runCatching { ProcessBuilder("su", "-c", command).redirectErrorStream(true).start() }.getOrNull()
            ?: return unavailable("Atribut eMMC tidak terbaca; root/OEM tidak menyediakan diagnostik.")
        return try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                unavailable("Permintaan root tidak selesai dalam 2 detik.")
            } else {
                val lines = process.inputStream.bufferedReader().use { it.readLines() }
                if (process.exitValue() == 0) map(lines.take(2).map(String::trim), "SYSFS_ROOT")
                else unavailable("Root menolak akses atau driver tidak menyediakan nilai eMMC.")
            }
        } catch (_: Exception) {
            process.destroyForcibly()
            unavailable("Diagnostik eMMC tidak tersedia pada perangkat ini.")
        }
    }

    private fun map(values: List<String?>, source: String): VendGuardStorageDiagnostic {
        val wear = values.getOrNull(0)?.split(Regex("\\s+"))?.takeIf { it.size >= 2 }
            ?.mapNotNull(::extCsdPercent)
        val preEol = values.getOrNull(1)?.let(::extCsdValue)?.takeIf { it in 1..3 }
        val a = wear?.getOrNull(0)
        val b = wear?.getOrNull(1)
        if (a == null && b == null && preEol == null) return unavailable("eMMC life_time/pre_eol_info tidak disediakan OEM.")
        return VendGuardStorageDiagnostic(
            source = source,
            lifeTimeAUsedPercent = a,
            lifeTimeBUsedPercent = b,
            preEolInfo = preEol,
            detail = "life_time adalah pita estimasi 10%; bukan angka siklus presisi.",
        )
    }

    private fun extCsdPercent(raw: String): Int? = extCsdValue(raw)?.let { value ->
        if (value == 0) 0 else ((value.coerceAtMost(10)) * 10)
    }

    private fun extCsdValue(raw: String): Int? {
        val token = Regex("0[xX]([0-9a-fA-F]{1,2})|([0-9a-fA-F]{1,2})").find(raw)?.let { it.groups[1]?.value ?: it.groups[2]?.value }
            ?: return null
        return token.toIntOrNull(16)
    }

    private fun unavailable(message: String) = VendGuardStorageDiagnostic(source = "UNAVAILABLE", detail = message)
}
