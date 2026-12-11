package com.vendguard.sdk.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.model.VendGuardRegistration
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
        val registration = VendGuardEnrollment.load(this) ?: run {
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
                .setContentTitle("VendGuard siap menerima permintaan layar")
                .setContentText("Ketuk untuk memeriksa permintaan dari dashboard.")
                .setContentIntent(open)
                .setOngoing(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, READY_ID, notification, type)
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (monitorJob?.isActive != true || monitorRegistration != registration) {
            monitorJob?.cancel()
            manager.cancel(REQUEST_ID)
            monitorRegistration = registration
            monitorJob = scope.launch {
                val relay = ScreenRelayClient(registration)
                var lastRequestId: String? = null
                while (isActive) {
                    try {
                        val request = if (ScreenShareService.running) null else relay.pending()
                        if (request == null) {
                            if (lastRequestId != null) manager.cancel(REQUEST_ID)
                            lastRequestId = null
                        } else if (request.id != lastRequestId && manager.areNotificationsEnabled()) {
                            showRequest(request)
                            lastRequestId = request.id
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

    private fun showRequest(request: ScreenRequest) {
        if (Build.VERSION.SDK_INT < 29) {
            try {
                startActivity(Intent(this, ScreenShareActivity::class.java)
                    .putExtra(ScreenShareActivity.REQUEST_ID, request.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: RuntimeException) {
                // A notification remains available when a vendor firmware blocks the launch.
            }
        }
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
        scope.cancel()
        manager.cancel(REQUEST_ID)
        super.onDestroy()
    }

    private companion object {
        const val READY_CHANNEL = "vendguard_monitor"
        const val REQUEST_CHANNEL = "vendguard_screen_request"
        const val READY_ID = 725
        const val REQUEST_ID = 726
    }
}
