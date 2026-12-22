package com.vendguard.sdk.screen

import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.vendguard.sdk.VendGuardEnrollment

/** Provisioning helpers. Android always decides whether to grant the exemption. */
object BackgroundReliability {
    private const val PREFERENCES = "vendguard_background"
    private const val ASKED = "battery_exemption_asked"
    private const val RECOVERY_JOB = 7261
    private const val RECOVERY_INTERVAL_MS = 15 * 60 * 1_000L

    fun isBatteryExempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)

    /** Returns true only when a system settings screen was opened. Call from a visible Activity. */
    fun openBatterySettings(activity: Activity): Boolean {
        if (isBatteryExempt(activity)) return false
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${activity.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return try {
            activity.startActivity(direct)
            true
        } catch (_: RuntimeException) {
            try {
                activity.startActivity(list)
                true
            } catch (_: RuntimeException) { false }
        }
    }

    /** Show the Android battery optimization prompt at most once during local setup. */
    fun requestOnce(activity: Activity): Boolean {
        if (isBatteryExempt(activity)) return false
        val preferences = activity.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getBoolean(ASKED, false)) return false
        if (!openBatterySettings(activity)) return false
        preferences.edit().putBoolean(ASKED, true).apply()
        return true
    }

    /** A periodic safety net. The OS may defer it; it cannot undo a force-stop. */
    internal fun scheduleRecovery(context: Context) {
        if (VendGuardEnrollment.load(context) == null && !VendGuardEnrollment.hasSavedRegistration(context)) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(RECOVERY_JOB) != null) return
        val job = JobInfo.Builder(RECOVERY_JOB,
            ComponentName(context, ScreenMonitorRecoveryJob::class.java))
            .setPersisted(true)
            .setPeriodic(RECOVERY_INTERVAL_MS)
            .build()
        if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
            Log.w("VendGuard", "Penjadwalan pemulihan monitor ditolak Android")
        }
    }
}

/** Restarts the visible monitor after ordinary process eviction when Android permits it. */
class ScreenMonitorRecoveryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        runCatching { ScreenShareConsent.startBackgroundMonitoring(this) }
            .onFailure { Log.w("VendGuard", "Pemulihan monitor ditunda sistem", it) }
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
