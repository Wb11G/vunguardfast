package com.vendguard.sdk.device

import android.app.Activity
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import com.vendguard.sdk.VendGuardEnrollment
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Only a local operator can select the launcher in Android. No change to lock policy. */
object KioskHome {
    private fun intent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    fun isDefault(context: Context): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
            } else {
                context.packageManager.resolveActivity(intent(), PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo?.packageName == context.packageName
            }
        }.getOrDefault(false)

    fun choose(activity: Activity): Boolean {
        if (VendGuardEnrollment.load(activity) == null) return false
        return runCatching {
            val alias = ComponentName(activity.packageName, activity.packageName + ".KioskHomeAlias")
            activity.packageManager.setComponentEnabledSetting(alias,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            activity.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }.isSuccess
    }

    // In-process, one-shot request. Exported activities must never trust extras to wake the unit.
    private var wakeUntil = 0L

    fun applyPendingWake(activity: Activity) {
        if (Build.VERSION.SDK_INT < 27 || wakeUntil == 0L) return
        val expires = wakeUntil
        wakeUntil = 0L
        if (android.os.SystemClock.elapsedRealtime() > expires ||
            activity.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !DeviceOwnerRebooter(activity).isSupported() || !isDefault(activity)) return
        val enrolled = VendGuardEnrollment.load(activity) ?: return
        if (!VendGuardEnrollment.isKioskNavigationEnabled(enrolled)) return
        activity.setTurnScreenOn(true)
        activity.window.decorView.postDelayed({ activity.setTurnScreenOn(false) }, 3_000)
    }

    /** Return only this opted-in, managed kiosk to the foreground. Confirm the actual resume. */
    suspend fun resumeManaged(context: Context, visible: () -> Boolean): Boolean {
        if (!DeviceOwnerRebooter(context).isSupported() || !isDefault(context) ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        val power = context.getSystemService(PowerManager::class.java)
        if (!power.isInteractive && Build.VERSION.SDK_INT < 27) return false
        val registration = VendGuardEnrollment.load(context) ?: return false
        if (!VendGuardEnrollment.isKioskNavigationEnabled(registration)) return false
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (!power.isInteractive) wakeUntil = android.os.SystemClock.elapsedRealtime() + 3_000
        return try {
            context.startActivity(launch)
            withTimeoutOrNull(3_000) {
                while (!visible() || !power.isInteractive) delay(100)
                !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
            } ?: false
        } finally {
            wakeUntil = 0L
        }
    }
}
