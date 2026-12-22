package com.vendguard.sdk

import com.vendguard.sdk.model.VendGuardStorageDiagnostic
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Reads read-only JEDEC storage health attributes exposed by Linux kernel sysfs:
 * - eMMC: /sys/block/mmcblk[0-2]/device/{life_time,pre_eol_info} & /sys/class/mmc_host/...
 * - UFS (1.0-4.0): ufshcd / *.ufs / *.ufshc health_descriptor/{life_time_estimation_a,life_time_estimation_b,eol_info}
 */
class VendGuardStorageHealthCollector {
    private val emmcBlockDevices = listOf("mmcblk0", "mmcblk1", "mmcblk2")

    internal fun collectAutomatically(): VendGuardStorageDiagnostic {
        for (dir in candidateEmmcDirs()) {
            val result = readEmmcDirectory(dir, "SYSFS_USER")
            if (result != null) return result
        }
        for (dir in candidateUfsDirs()) {
            val result = readUfsDirectory(dir, "SYSFS_USER")
            if (result != null) return result
        }
        return unavailable("Atribut kesehatan eMMC/UFS tidak tersedia tanpa akses root atau tidak diekspos OEM.")
    }

    fun collect(): VendGuardStorageDiagnostic {
        val automatic = collectAutomatically()
        if (automatic.source != "UNAVAILABLE") return automatic

        val shellScript = buildRootProbeScript()
        val process = runCatching {
            ProcessBuilder("su", "-c", shellScript).redirectErrorStream(true).start()
        }.getOrNull() ?: return unavailable("Atribut eMMC/UFS tidak terbaca; root/OEM tidak menyediakan diagnostik.")

        return try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                unavailable("Permintaan root tidak selesai dalam 2 detik.")
            } else {
                val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
                if (process.exitValue() == 0 && output.isNotEmpty()) {
                    parseRootProbeOutput(output)
                        ?: unavailable("Root berjalan tetapi atribut eMMC/UFS tidak disediakan kernel/OEM.")
                } else {
                    unavailable("Root menolak akses atau driver tidak menyediakan nilai eMMC/UFS.")
                }
            }
        } catch (_: Exception) {
            process.destroyForcibly()
            unavailable("Diagnostik eMMC/UFS tidak tersedia pada perangkat ini.")
        }
    }

    private fun candidateEmmcDirs(): List<File> {
        val dirs = mutableListOf<File>()
        for (dev in emmcBlockDevices) {
            dirs += File("/sys/block/$dev/device")
        }
        File("/sys/class/mmc_host").listFiles()?.sortedBy { it.name }?.forEach { host ->
            host.listFiles()?.filter { it.isDirectory && it.name.startsWith("mmc") && it.name.contains(':') }
                ?.sortedBy { it.name }
                ?.forEach { dirs += it }
        }
        return dirs
    }

    private fun candidateUfsDirs(): List<File> {
        val candidates = linkedSetOf<File>()
        val roots = listOf(
            File("/sys/bus/platform/drivers/ufshcd"),
            File("/sys/bus/platform/devices"),
            File("/sys/devices/platform"),
            File("/sys/devices/platform/soc"),
            File("/sys/devices/soc"),
        )
        for (root in roots) {
            root.listFiles()?.sortedBy { it.name }?.forEach { entry ->
                val health = File(entry, "health_descriptor")
                if (entry.isDirectory && health.isDirectory) {
                    candidates += entry
                }
            }
        }
        return candidates.toList()
    }

    internal fun readEmmcDirectory(dir: File, source: String): VendGuardStorageDiagnostic? {
        val life = readText(File(dir, "life_time"))
        val eol = readText(File(dir, "pre_eol_info"))
        if (life == null && eol == null) return null
        return parseEmmcValues(life, eol, source)
    }

    internal fun readUfsDirectory(controllerDir: File, source: String): VendGuardStorageDiagnostic? {
        val healthDir = File(controllerDir, "health_descriptor")
        if (!healthDir.isDirectory) return null
        val lifeA = readText(File(healthDir, "life_time_estimation_a"))
        val lifeB = readText(File(healthDir, "life_time_estimation_b"))
        val eol = readText(File(healthDir, "eol_info")) ?: readText(File(healthDir, "pre_eol_info"))
        if (lifeA == null && lifeB == null && eol == null) return null
        val spec = readText(File(controllerDir, "device_descriptor/specification_version"))
        return parseUfsValues(lifeA, lifeB, eol, spec, source)
    }

    private fun readText(file: File): String? =
        runCatching { file.takeIf(File::canRead)?.readText()?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun buildRootProbeScript(): String = """
        for d in /sys/block/mmcblk0/device /sys/block/mmcblk1/device /sys/block/mmcblk2/device /sys/class/mmc_host/mmc*/mmc*:*; do
          if [ -r "${'$'}d/life_time" ] || [ -r "${'$'}d/pre_eol_info" ]; then
            echo "EMMC|$(cat "${'$'}d/life_time" 2>/dev/null)|$(cat "${'$'}d/pre_eol_info" 2>/dev/null)"
            exit 0
          fi
        done
        for d in /sys/bus/platform/drivers/ufshcd/* /sys/bus/platform/devices/*.ufs /sys/devices/platform/*.ufs /sys/devices/platform/soc/*.ufshc /sys/devices/platform/soc/*.ufs /sys/devices/soc/*.ufshc; do
          h="${'$'}d/health_descriptor"
          if [ -r "${'$'}h/life_time_estimation_a" ] || [ -r "${'$'}h/eol_info" ] || [ -r "${'$'}h/pre_eol_info" ]; then
            e=$(cat "${'$'}h/eol_info" 2>/dev/null)
            [ -n "${'$'}e" ] || e=$(cat "${'$'}h/pre_eol_info" 2>/dev/null)
            echo "UFS|$(cat "${'$'}h/life_time_estimation_a" 2>/dev/null)|$(cat "${'$'}h/life_time_estimation_b" 2>/dev/null)|${'$'}e|$(cat "${'$'}d/device_descriptor/specification_version" 2>/dev/null)"
            exit 0
          fi
        done
    """.trimIndent()

    companion object {
        internal fun parseRootProbeOutput(output: String): VendGuardStorageDiagnostic? {
            val line = output.lineSequence().firstOrNull { it.startsWith("EMMC|") || it.startsWith("UFS|") }
                ?: return null
            val parts = line.split('|')
            return when (parts.firstOrNull()) {
                "EMMC" -> parseEmmcValues(
                    lifeRaw = parts.getOrNull(1)?.trim(),
                    preEolRaw = parts.getOrNull(2)?.trim(),
                    source = "SYSFS_ROOT",
                )
                "UFS" -> parseUfsValues(
                    lifeARaw = parts.getOrNull(1)?.trim(),
                    lifeBRaw = parts.getOrNull(2)?.trim(),
                    eolRaw = parts.getOrNull(3)?.trim(),
                    specVersionRaw = parts.getOrNull(4)?.trim(),
                    source = "SYSFS_ROOT",
                )
                else -> null
            }
        }

        internal fun parseEmmcValues(
            lifeRaw: String?,
            preEolRaw: String?,
            source: String,
        ): VendGuardStorageDiagnostic? {
            val tokens = lifeRaw?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
            val rawA = tokens.getOrNull(0)?.let(::parseHexOrDecByte)
            val rawB = tokens.getOrNull(1)?.let(::parseHexOrDecByte)
            val a = rawA?.let(::jedecWearPercent)
            val b = rawB?.let(::jedecWearPercent)
            val preEol = preEolRaw?.let(::parseHexOrDecByte)?.takeIf { it in 1..3 }
            if (a == null && b == null && preEol == null) return null
            val exceeded = rawA == 0x0B || rawB == 0x0B
            return VendGuardStorageDiagnostic(
                source = source,
                lifeTimeAUsedPercent = a,
                lifeTimeBUsedPercent = b,
                preEolInfo = preEol,
                detail = buildDetail("eMMC", rawA, rawB, exceeded),
            )
        }

        internal fun parseUfsValues(
            lifeARaw: String?,
            lifeBRaw: String?,
            eolRaw: String?,
            specVersionRaw: String?,
            source: String,
        ): VendGuardStorageDiagnostic? {
            val rawA = lifeARaw?.let(::parseHexOrDecByte)
            val rawB = lifeBRaw?.let(::parseHexOrDecByte)
            val a = rawA?.let(::jedecWearPercent)
            val b = rawB?.let(::jedecWearPercent)
            val preEol = eolRaw?.let(::parseHexOrDecByte)?.takeIf { it in 1..3 }
            if (a == null && b == null && preEol == null) return null
            val label = formatUfsVersion(specVersionRaw)
            val exceeded = rawA == 0x0B || rawB == 0x0B
            return VendGuardStorageDiagnostic(
                source = source,
                lifeTimeAUsedPercent = a,
                lifeTimeBUsedPercent = b,
                preEolInfo = preEol,
                detail = buildDetail(label, rawA, rawB, exceeded),
            )
        }

        internal fun formatUfsVersion(raw: String?): String {
            val clean = raw?.trim()?.removePrefix("0x")?.removePrefix("0X")?.takeIf { it.isNotEmpty() }
                ?: return "UFS"
            val code = clean.toIntOrNull(16) ?: return "UFS"
            val major = (code ushr 8) and 0xFF
            val minor = (code ushr 4) and 0x0F
            return if (major in 1..9) "UFS $major.$minor" else "UFS"
        }

        fun jedecWearBracket(percent: Int?, exceeded: Boolean = false): String = when {
            percent == null -> "–"
            exceeded && percent == 100 -> ">100% terpakai"
            percent == 0 -> "0% terpakai"
            else -> "${(percent - 10).coerceAtLeast(0)}-$percent% terpakai"
        }

        fun preEolLabel(preEol: Int?): String = when (preEol) {
            1 -> "Normal"
            2 -> "Perhatian (80%+)"
            3 -> "Kritis (90%+)"
            else -> "–"
        }

        fun storageChipLabel(detail: String?): String {
            if (detail.isNullOrBlank()) return "eMMC / UFS"
            val head = detail.substringBefore(" · ").trim()
            return if (head.startsWith("UFS") || head == "eMMC") head else "eMMC / UFS"
        }

        fun isExceeded(detail: String?): Boolean = detail?.contains("0x0B", ignoreCase = true) == true

        private fun buildDetail(chip: String, rawA: Int?, rawB: Int?, exceeded: Boolean): String {
            val bracketA = jedecWearBracket(rawA?.let(::jedecWearPercent), rawA == 0x0B)
            val bracketB = jedecWearBracket(rawB?.let(::jedecWearPercent), rawB == 0x0B)
            val suffix = if (exceeded) "Melebihi batas umur estimasi (0x0B)." else "Pita JEDEC 10%; bukan siklus presisi."
            return "$chip · A: $bracketA, B: $bracketB · $suffix".take(155)
        }

        private fun jedecWearPercent(value: Int): Int? =
            if (value in 1..11) value.coerceAtMost(10) * 10 else null

        private fun parseHexOrDecByte(raw: String): Int? {
            val token = Regex("0[xX]([0-9a-fA-F]{1,2})|([0-9a-fA-F]{1,2})").find(raw.trim())
                ?.let { it.groups[1]?.value ?: it.groups[2]?.value }
                ?: return null
            return token.toIntOrNull(16)
        }
    }

    private fun unavailable(message: String) = VendGuardStorageDiagnostic(source = "UNAVAILABLE", detail = message)
}
