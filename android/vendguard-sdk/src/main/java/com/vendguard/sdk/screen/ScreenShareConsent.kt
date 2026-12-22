package com.vendguard.sdk.screen

import android.app.Activity
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.privileged.PrivilegedCaptureBridge
import com.vendguard.sdk.privileged.PrivilegedScreenService

object ScreenShareConsent {
    private const val NOTIFICATION_ASKED = "notification_asked"

    val monitorActive: Boolean get() = ScreenRequestMonitorService.running

    val sharingActive: Boolean get() = ScreenShareService.running || PrivilegedScreenService.running

    /** Warehouse/local action to probe and persist root grant once for Tier 1 zero-popup mode. */
    suspend fun verifyRootMode(context: Context): Boolean = PrivilegedCaptureBridge.verifyRoot(context)

    fun isTier1RootReady(context: Context): Boolean = PrivilegedCaptureBridge.isRootReady(context)

    /** Start from a visible host Activity or boot receiver; handles delayed Keystore unlock after boot. */
    fun startBackgroundMonitoring(context: Context) {
        if (VendGuardEnrollment.load(context) == null && !VendGuardEnrollment.hasSavedRegistration(context)) return
        runCatching { BackgroundReliability.scheduleRecovery(context) }
            .onFailure { android.util.Log.w("VendGuard", "Penjadwalan monitor tidak tersedia") }
        try {
            ContextCompat.startForegroundService(context, Intent(context, ScreenRequestMonitorService::class.java))
        } catch (_: RuntimeException) {
            android.util.Log.w("VendGuard", "Monitor ditunda Android. Akan dicoba saat kiosk dibuka.")
        }
    }

    /** Ask once during local provisioning so background requests can be displayed. */
    fun requestNotificationPermissionOnce(activity: Activity) {
        if (Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val preferences = activity.getSharedPreferences("vendguard_screen", Context.MODE_PRIVATE)
        if (preferences.getBoolean(NOTIFICATION_ASKED, false)) return
        preferences.edit().putBoolean(NOTIFICATION_ASKED, true).apply()
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), SETUP_NOTIFICATIONS)
    }

    private const val SETUP_NOTIFICATIONS = 702
    private const val TOUCH_GUIDE_SHOWN = "touch_guide_shown"

    /** Called after the demo window gains focus, including after returning from Android settings. */
    fun prepareLocalPermissions(activity: Activity) {
        if (!activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed) return
        val preferences = activity.getSharedPreferences("vendguard_screen", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !preferences.getBoolean(NOTIFICATION_ASKED, false)) {
            requestNotificationPermissionOnce(activity)
            return
        }
        if (BackgroundReliability.requestOnce(activity)) return
        if (ScreenInputService.isEnabled(activity) || preferences.getBoolean(TOUCH_GUIDE_SHOWN, false)) return
        preferences.edit().putBoolean(TOUCH_GUIDE_SHOWN, true).apply()
        android.app.AlertDialog.Builder(activity)
            .setTitle("Siapkan kendali sentuh")
            .setMessage("Untuk klik dan geser dari web, aktifkan Kendali sentuh VendGuard di Pengaturan Aksesibilitas. Anda bisa mengaktifkannya nanti dari Dukungan.")
            .setNegativeButton("Nanti", null)
            .setPositiveButton("Buka Pengaturan") { _, _ ->
                runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            .show()
    }

    fun continueLocalPermissions(activity: Activity, requestCode: Int) {
        if (requestCode == SETUP_NOTIFICATIONS && !activity.isFinishing) {
            activity.window.decorView.post { if (!activity.isDestroyed) prepareLocalPermissions(activity) }
        }
    }

    fun openNotificationSettings(activity: Activity) {
        val intent = if (Build.VERSION.SDK_INT >= 26) {
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.packageName)
        } else {
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + activity.packageName))
        }
        runCatching { activity.startActivity(intent) }
    }

    /** Requests are delivered by the foreground monitor. Kept for SDK source compatibility. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun checkAndPrompt(activity: Activity) = Unit

    /** Manual recovery path for a request on a kiosk without a resumed activity. */
    fun open(activity: Activity) {
        activity.startActivity(Intent(activity, ScreenShareActivity::class.java))
    }

    fun createSystemConsentIntent(context: Context, androidConsent: Boolean = false): Intent {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        return if (!androidConsent && Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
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

