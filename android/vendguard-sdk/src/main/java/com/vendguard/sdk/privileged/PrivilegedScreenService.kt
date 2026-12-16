package com.vendguard.sdk.privileged

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.screen.ScreenRelayClient
import com.vendguard.sdk.screen.ScreenShareActivity
import com.vendguard.sdk.screen.ScreenShareService
import com.vendguard.sdk.screen.VideoPacket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * Tier 1 zero-popup screen streaming service backed by VendGuardPrivilegedServer.
 * Runs as specialUse foreground service so Android 14+ does not require a MediaProjection consent token.
 */
class PrivilegedScreenService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private var activeDaemon: PrivilegedDaemonSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running || ScreenShareService.running) return START_NOT_STICKY

        val id = intent?.getStringExtra(ScreenShareService.SESSION)
        val quality = intent?.getIntExtra(ScreenShareService.QUALITY, 720)?.takeIf { it == 420 || it == 720 || it == 1080 } ?: 720
        val codec = intent?.getStringExtra(ScreenShareService.CODEC)?.takeIf { it == "h264" } ?: "jpeg"
        val fps = intent?.getIntExtra(ScreenShareService.TARGET_FPS, 30)?.takeIf { it == 30 || it == 60 } ?: 30
        val keepalive = intent?.getBooleanExtra(ScreenShareService.KEEPALIVE, false) ?: false
        val registration = VendGuardEnrollment.load(this)
        if (id == null || registration == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            if (Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Berbagi layar VendGuard", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val stop = PendingIntent.getService(
                this, 0, Intent(this, PrivilegedScreenService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, ScreenShareActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("VendGuard remote sistem aktif")
                .setContentText("Ketuk Hentikan untuk menutup sesi.")
                .setContentIntent(open)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hentikan", stop)
                .build()
            val serviceType = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        running = true
        scope.launch {
            try {
                stream(ScreenRelayClient(registration), id, quality, codec, fps, keepalive)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Relay disconnected or daemon exited.
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun stream(
        relay: ScreenRelayClient,
        id: String,
        quality: Int,
        codec: String,
        fps: Int,
        keepalive: Boolean,
    ) {
        val maxEdge = when (quality) {
            420 -> 750
            1080 -> 1920
            else -> 1280
        }
        val daemon = PrivilegedDaemonSession(this, maxEdge, fps, codec)
        activeDaemon = daemon
        if (!daemon.start()) {
            // Root daemon failed to connect; stop cleanly without holding session if fallback is needed.
            return
        }
        var started = false
        try {
            relay.start(id, codec)
            started = true
            coroutineScope {
                val inputJob = launch {
                    var retryStreamAt = 0L
                    while (isActive) {
                        if (android.os.SystemClock.elapsedRealtime() >= retryStreamAt) {
                            try {
                                relay.inputEvents(id, pace = "none").collect { input ->
                                    daemon.sendInput(input)
                                }
                            } catch (_: IOException) {
                                // Backend or proxy fell back to polling.
                            }
                            retryStreamAt = android.os.SystemClock.elapsedRealtime() + 30_000L
                            relay.checkSession(id)
                        } else {
                            val input = relay.nextInput(id)
                            if (input != null) {
                                daemon.sendInput(input)
                            } else {
                                delay(50)
                            }
                        }
                    }
                }
                try {
                    if (codec == "h264") {
                        val streamJob = coroutineContext[Job]
                        relay.sendVideo(id, keepalive) {
                            if (streamJob?.isActive != true) return@sendVideo null
                            val packet = daemon.readNextPacket() ?: return@sendVideo null
                            VideoPacket(packet.second, packet.first == 1)
                        }
                    } else {
                        while (isActive) {
                            val packet = daemon.readNextPacket() ?: break
                            if (packet.first == 2 && packet.second.isNotEmpty()) {
                                relay.send(id, packet.second)
                            }
                        }
                    }
                } finally {
                    inputJob.cancel()
                }
            }
        } finally {
            daemon.stop()
            activeDaemon = null
            if (started) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(1_800) { runCatching { relay.stop(id) } }
                }
            }
        }
    }

    override fun onDestroy() {
        activeDaemon?.stop()
        activeDaemon = null
        scope.cancel()
        running = false
        super.onDestroy()
    }

    internal companion object {
        private const val STOP = "com.vendguard.privscreen.stop"
        private const val CHANNEL = "vendguard_screen"
        private const val NOTIFICATION_ID = 727

        @Volatile
        var running = false
            private set
    }
}
