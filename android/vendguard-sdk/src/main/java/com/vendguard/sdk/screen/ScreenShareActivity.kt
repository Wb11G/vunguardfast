package com.vendguard.sdk.screen

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.device.DeviceOwnerRebooter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Visible activity that forwards an operator request to Android's screen consent dialog. */
class ScreenShareActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pendingId: String? = null
    private var pendingQuality = 720
    private var pendingCodec = "jpeg"
    private var pendingFps = 30
    private var pendingKeepalive = false
    private lateinit var message: TextView
    private lateinit var share: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(NotificationManager::class.java).cancel(ScreenRequestMonitorService.REQUEST_ID)
        if (intent.getStringExtra(REQUEST_ID) != null && DeviceOwnerRebooter(this).isSupported() &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            if (Build.VERSION.SDK_INT >= 27) {
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
            }
        }
        pendingId = savedInstanceState?.getString("pendingId")
        pendingQuality = savedInstanceState?.getInt("pendingQuality") ?: 720
        pendingCodec = savedInstanceState?.getString("pendingCodec") ?: "jpeg"
        pendingFps = savedInstanceState?.getInt("pendingFps") ?: 30
        pendingKeepalive = savedInstanceState?.getBoolean("pendingKeepalive") ?: false
        message = TextView(this).apply {
            text = "Operator harus meminta sesi dari detail perangkat di dashboard."
            textSize = 18f
        }
        share = Button(this).apply {
            text = "Periksa permintaan operator"
            setOnClickListener { checkNotifications() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(message)
            addView(share)
            addView(Button(context).apply {
                text = "Hentikan berbagi layar"
                setOnClickListener {
                    stopService(Intent(this@ScreenShareActivity, ScreenShareService::class.java))
                    stopService(Intent(this@ScreenShareActivity, com.vendguard.sdk.privileged.PrivilegedScreenService::class.java))
                    message.text = "Berbagi layar dihentikan."
                    share.isEnabled = true
                }
            })
        })
        if (savedInstanceState == null && intent.getStringExtra(REQUEST_ID) != null) {
            checkNotifications()
        }
    }

    private fun checkNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
        } else {
            findRequest()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == NOTIFICATIONS) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) findRequest()
            else message.text = "Aktifkan notifikasi agar tombol berhenti selalu tersedia saat layar dibagikan."
        }
    }

    private fun findRequest() {
        if (ScreenShareConsent.sharingActive) {
            message.text = "Berbagi layar sudah aktif. Gunakan tombol Hentikan untuk menutup sesi."
            return
        }
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            message.text = "Aktifkan notifikasi VendGuard sebelum berbagi layar."
            return
        }
        val registration = VendGuardEnrollment.load(this) ?: run {
            message.text = "Daftarkan perangkat terlebih dahulu."
            return
        }
        share.isEnabled = false
        scope.launch {
            try {
                val request = ScreenRelayClient(registration).pending()
                if (request == null) {
                    message.text = "Belum ada permintaan. Minta operator membuka sesi di dashboard."
                    return@launch
                }
                if (isFinishing || intent.getStringExtra(REQUEST_ID)?.let { it != request.id } == true) return@launch
                if (request.androidControl && !ScreenInputService.isReady()) {
                    message.text = "Aktifkan Kendali sentuh VendGuard di Pengaturan Android, lalu coba lagi."
                    return@launch
                }
                message.text = "Permintaan dari ${request.operator}. Setujui dialog Android untuk membagikan layar."
                pendingId = request.id
                pendingQuality = request.quality
                pendingCodec = request.codec
                pendingFps = request.fps
                pendingKeepalive = request.keepalive
                if (request.androidConsent) ScreenInputService.disarmAutoConsent()
                else if (ScreenInputService.isReady()) ScreenInputService.armAutoConsent(request.id)
                startActivityForResult(ScreenShareConsent.createSystemConsentIntent(this@ScreenShareActivity, request.androidConsent && !request.androidControl), CONSENT)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message.text = "Permintaan layar tidak dapat diperiksa. Cek koneksi dan versi server."
            } finally {
                share.isEnabled = true
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingId", pendingId)
        outState.putInt("pendingQuality", pendingQuality)
        outState.putString("pendingCodec", pendingCodec)
        outState.putInt("pendingFps", pendingFps)
        outState.putBoolean("pendingKeepalive", pendingKeepalive)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Compatible with Android API 24 activity result delivery")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CONSENT) return
        ScreenInputService.disarmAutoConsent()
        val id = pendingId
        pendingId = null
        if (resultCode != RESULT_OK || data == null || id == null) {
            message.text = "Berbagi layar dibatalkan."
            share.isEnabled = false
            val saved = VendGuardEnrollment.load(this)
            if (saved == null || id == null) {
                finish()
            } else {
                // Clear this request only. An offline server will expire it independently.
                scope.launch {
                    try {
                        kotlinx.coroutines.withTimeoutOrNull(2_000) { ScreenRelayClient(saved).stop(id) }
                    } catch (_: java.io.IOException) {
                        // No video or input has started.
                    } finally {
                        finish()
                    }
                }
            }
            return
        }
        try {
            ContextCompat.startForegroundService(
                this, Intent(this, ScreenShareService::class.java)
                    .putExtra(ScreenShareService.SESSION, id)
                    .putExtra(ScreenShareService.QUALITY, pendingQuality)
                    .putExtra(ScreenShareService.CODEC, pendingCodec)
                    .putExtra(ScreenShareService.TARGET_FPS, pendingFps)
                    .putExtra(ScreenShareService.KEEPALIVE, pendingKeepalive)
                    .putExtra(ScreenShareService.CONSENT, data),
            )
            message.text = "Menghubungkan sesi layar. Hentikan kapan saja melalui notifikasi atau tombol di bawah."
            finish()
        } catch (_: RuntimeException) {
            message.text = "Android tidak dapat memulai sesi. Coba lagi dari layar ini."
        }
    }

    override fun onDestroy() {
        ScreenInputService.disarmAutoConsent()
        scope.cancel()
        super.onDestroy()
    }

    internal companion object {
        private const val CONSENT = 700
        private const val NOTIFICATIONS = 701
        const val REQUEST_ID = "com.vendguard.screen.request"
    }
}
