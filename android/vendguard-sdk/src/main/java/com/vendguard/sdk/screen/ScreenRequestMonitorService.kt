package com.vendguard.sdk.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.device.DeviceOwnerRebooter
import com.vendguard.sdk.model.VendGuardRegistration
import com.vendguard.sdk.privileged.PrivilegedCaptureBridge
import com.vendguard.sdk.privileged.PrivilegedScreenService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Keeps an enrolled kiosk reachable after its Activity goes to the background. */
class ScreenRequestMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager get() = getSystemService(NotificationManager::class.java)
    private var monitorJob: Job? = null
    private var monitorRegistration: VendGuardRegistration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val loaded = VendGuardEnrollment.load(this)
        if (loaded == null && !VendGuardEnrollment.hasSavedRegistration(this)) {
            running = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            createChannels()
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, ScreenShareActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(this, READY_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("Pemantau permintaan VendGuard aktif")
                .setContentText("Ketuk untuk memeriksa permintaan dari dashboard.")
                .setContentIntent(open)
                .setOngoing(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, READY_ID, notification, type)
        } catch (_: RuntimeException) {
            running = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        if (monitorJob?.isActive != true || (loaded != null && monitorRegistration != loaded)) {
            monitorJob?.cancel()
            manager.cancel(REQUEST_ID)
            lastSuccessfulPoll = null
            monitorRegistration = loaded
            monitorJob = scope.launch {
                var activeReg = loaded
                var retrySeconds = 1L
                while (isActive && activeReg == null) {
                    if (!VendGuardEnrollment.hasSavedRegistration(this@ScreenRequestMonitorService)) {
                        running = false
                        stopSelf(startId)
                        return@launch
                    }
                    activeReg = VendGuardEnrollment.load(this@ScreenRequestMonitorService)
                    if (activeReg == null) {
                        delay(retrySeconds * 1_000L)
                        retrySeconds = (retrySeconds * 2).coerceAtMost(30L)
                    }
                }
                val reg = activeReg ?: return@launch
                monitorRegistration = reg
                val relay = ScreenRelayClient(reg)
                var lastRequestId: String? = null
                var lastTier1AttemptAt = 0L
                while (isActive) {
                    try {
                        val request = if (ScreenShareConsent.sharingActive) null else relay.pending().also {
                            if (isActive) lastSuccessfulPoll = SystemClock.elapsedRealtime()
                        }
                        if (request == null) {
                            if (lastRequestId != null) manager.cancel(REQUEST_ID)
                            lastRequestId = null
                            lastTier1AttemptAt = 0L
                        } else if (request.id != lastRequestId) {
                            if (request.androidConsent) {
                                if (channelOpen(manager, REQUEST_CHANNEL)) {
                                    notifyRequest(request)
                                    lastRequestId = request.id
                                }
                            } else if (PrivilegedCaptureBridge.isRootReady(this@ScreenRequestMonitorService)) {
                                startTier1Session(request)
                                lastRequestId = request.id
                                lastTier1AttemptAt = SystemClock.elapsedRealtime()
                            } else {
                                showRequest(request)
                                lastRequestId = request.id
                                lastTier1AttemptAt = 0L
                            }
                        } else if (lastTier1AttemptAt > 0L &&
                            SystemClock.elapsedRealtime() - lastTier1AttemptAt >= 6_000L &&
                            !ScreenShareConsent.sharingActive
                        ) {
                            // Tier 1 failed to take over the pending session; fall back to Tier 2.
                            lastTier1AttemptAt = 0L
                            showRequest(request)
                        }
                        delay(2_000)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        delay(10_000)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        manager.createNotificationChannel(NotificationChannel(
            READY_CHANNEL, "Koneksi VendGuard", NotificationManager.IMPORTANCE_LOW,
        ))
        manager.createNotificationChannel(NotificationChannel(
            REQUEST_CHANNEL, "Permintaan berbagi layar", NotificationManager.IMPORTANCE_HIGH,
        ))
    }

    private fun canAutoLaunchFromBackground(): Boolean =
        Build.VERSION.SDK_INT < 29 ||
            DeviceOwnerRebooter(this).isSupported() ||
            (Build.VERSION.SDK_INT < 34 && Settings.canDrawOverlays(this))

    private fun startTier1Session(request: ScreenRequest) {
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, PrivilegedScreenService::class.java)
                    .putExtra(ScreenShareService.SESSION, request.id)
                    .putExtra(ScreenShareService.QUALITY, request.quality)
                    .putExtra(ScreenShareService.CODEC, request.codec)
                    .putExtra(ScreenShareService.TARGET_FPS, request.fps)
                    .putExtra(ScreenShareService.KEEPALIVE, request.keepalive),
            )
        } catch (_: RuntimeException) {
            // Fall back to Tier 2 on next poll if foreground service start fails.
        }
    }

    private fun showRequest(request: ScreenRequest) {
        val launchIntent = Intent(this, ScreenShareActivity::class.java)
            .putExtra(ScreenShareActivity.REQUEST_ID, request.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (canAutoLaunchFromBackground()) {
            try {
                startActivity(launchIntent)
                return
            } catch (_: RuntimeException) {
                // Fall back to notification if firmware blocks the launch.
            }
        } else {
            // If the host activity is currently visible in foreground, Android permits startActivity;
            // still post the notification in case OS silently suppresses background launch.
            runCatching { startActivity(launchIntent) }
        }
        notifyRequest(request)
    }

    private fun notifyRequest(request: ScreenRequest) {
        if (!channelOpen(manager, REQUEST_CHANNEL)) return
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, ScreenShareActivity::class.java)
                .putExtra(ScreenShareActivity.REQUEST_ID, request.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, REQUEST_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Permintaan berbagi layar VendGuard")
            .setContentText("${request.operator} meminta sesi. Ketuk untuk membuka persetujuan Android.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(this).notify(REQUEST_ID, notification)
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        manager.cancel(REQUEST_ID)
        super.onDestroy()
    }

    companion object {
        @Volatile
        internal var running = false
            private set

        @Volatile
        private var lastSuccessfulPoll: Long? = null

        internal fun pollAgeSeconds(now: Long): Long? =
            if (running) lastSuccessfulPoll?.let { (now - it).coerceAtLeast(0) / 1_000 } else null

        internal fun channelOpen(manager: NotificationManager, id: String): Boolean =
            manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
                manager.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE)

        private const val READY_CHANNEL = "vendguard_monitor"
        internal const val REQUEST_CHANNEL = "vendguard_screen_request"
        private const val READY_ID = 725
        internal const val REQUEST_ID = 726
    }
}
