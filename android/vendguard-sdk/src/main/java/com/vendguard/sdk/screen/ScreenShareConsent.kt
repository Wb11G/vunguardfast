package com.vendguard.sdk.screen

import android.app.Activity
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vendguard.sdk.VendGuardEnrollment

object ScreenShareConsent {
    private const val LAST_PROMPT = "last_screen_request"
    private const val NOTIFICATION_ASKED = "notification_asked"

    /** Start from a visible host Activity after enrollment; the service survives Home. */
    fun startBackgroundMonitoring(context: Context) {
        if (VendGuardEnrollment.load(context) == null) return
        BackgroundReliability.scheduleRecovery(context)
        ContextCompat.startForegroundService(
            context, Intent(context, ScreenRequestMonitorService::class.java),
        )
    }

    /** Ask once during local provisioning so background requests can be displayed. */
    fun requestNotificationPermissionOnce(activity: Activity) {
        if (Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val preferences = activity.getSharedPreferences("vendguard_screen", Context.MODE_PRIVATE)
        if (preferences.getBoolean(NOTIFICATION_ASKED, false)) return
        preferences.edit().putBoolean(NOTIFICATION_ASKED, true).apply()
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 702)
    }

    /** Call while the kiosk activity is resumed. A request is shown only once. */
    suspend fun checkAndPrompt(activity: Activity) {
        if (ScreenShareService.running) return
        val registration = VendGuardEnrollment.load(activity) ?: return
        val request = ScreenRelayClient(registration).pending() ?: return
        val preferences = activity.getSharedPreferences("vendguard_screen", Context.MODE_PRIVATE)
        if (preferences.getString(LAST_PROMPT, null) == request.id) return
        preferences.edit().putString(LAST_PROMPT, request.id).apply()
        activity.startActivity(Intent(activity, ScreenShareActivity::class.java)
            .putExtra(ScreenShareActivity.REQUEST_ID, request.id))
    }

    /** Manual recovery path for a request on a kiosk without a resumed activity. */
    fun open(activity: Activity) {
        activity.startActivity(Intent(activity, ScreenShareActivity::class.java))
    }

    fun createSystemConsentIntent(context: Context): Intent {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        return manager.createScreenCaptureIntent()
    }
}

interface EnterpriseScreenShareAdapter {
    val integrationName: String
    fun isSeparatelyAuthorized(): Boolean
    suspend fun startVisibleSession(): Result<Unit>
    suspend fun stopSession()
}

object NoEnterpriseScreenShareAdapter : EnterpriseScreenShareAdapter {
    override val integrationName: String = "Tidak dikonfigurasi"
    override fun isSeparatelyAuthorized(): Boolean = false
    override suspend fun startVisibleSession(): Result<Unit> =
        Result.failure(UnsupportedOperationException("Integrasi OEM enterprise belum dipasang"))
    override suspend fun stopSession() = Unit
}

