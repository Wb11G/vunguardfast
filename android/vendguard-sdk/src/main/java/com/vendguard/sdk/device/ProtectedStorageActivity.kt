package com.vendguard.sdk.device

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.vendguard.sdk.VendGuardEnrollment
import java.io.File

/**
 * Replaces Android Settings' immediate "Clear data / Hapus penyimpanan" wipe for user-space
 * installs so operators or unauthorized users cannot erase enrollment and configuration.
 */
class ProtectedStorageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(75, 98, 93))
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 24)
            text = currentSummary()
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(56, 56, 56, 56)
            setBackgroundColor(Color.rgb(245, 247, 251))
            addView(
                TextView(context).apply {
                    text = "Penyimpanan VendGuard Dilindungi"
                    textSize = 22f
                    setTextColor(Color.rgb(16, 21, 121))
                    gravity = Gravity.CENTER
                },
                matchWrap(),
            )
            addView(
                TextView(context).apply {
                    text = "Pengaturan dan pendaftaran perangkat tidak dapat dihapus dari Pengaturan Android agar layanan kiosk tetap terhubung."
                    textSize = 15f
                    setTextColor(Color.rgb(20, 42, 39))
                    gravity = Gravity.CENTER
                    setPadding(0, 24, 0, 8)
                },
                matchWrap(),
            )
            addView(statusView, matchWrap())
            addView(
                Button(context).apply {
                    text = "Bersihkan Cache Sementara Saja"
                    isAllCaps = false
                    setOnClickListener {
                        val freed = clearTransientCachesOnly()
                        val label = Formatter.formatShortFileSize(context, freed)
                        statusView.text = "Cache sementara dibersihkan ($label).\n${currentSummary()}"
                    }
                },
                matchWrap(),
            )
            addView(
                Button(context).apply {
                    text = "Tutup"
                    isAllCaps = false
                    setOnClickListener { finish() }
                },
                matchWrap().apply { topMargin = 16 },
            )
        }
        setContentView(layout)
    }

    private fun currentSummary(): String {
        val registered = VendGuardEnrollment.hasSavedRegistration(this)
        val cacheBytes = directorySize(cacheDir) + directorySize(codeCacheDir)
        val cacheLabel = Formatter.formatShortFileSize(this, cacheBytes)
        val regText = if (registered) "Registrasi perangkat: Tersimpan & Dilindungi" else "Belum terdaftar"
        return "$regText\nUkuran cache sementara: $cacheLabel"
    }

    /** Clears only transient cache directories without touching SharedPreferences, filesDir, or Keystore. */
    private fun clearTransientCachesOnly(): Long {
        val before = directorySize(cacheDir) + directorySize(codeCacheDir)
        clearChildren(cacheDir)
        clearChildren(codeCacheDir)
        val after = directorySize(cacheDir) + directorySize(codeCacheDir)
        return (before - after).coerceAtLeast(0L)
    }

    private fun clearChildren(dir: File?) {
        dir?.listFiles()?.forEach { child ->
            runCatching { child.deleteRecursively() }
        }
    }

    private fun directorySize(file: File?): Long {
        if (file == null || !file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { directorySize(it) } ?: 0L
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )
}
