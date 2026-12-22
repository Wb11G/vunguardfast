package com.vendguard.sdk.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores the visible monitor after reboot or an app update; no screen capture is started. */
class ScreenMonitorBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            intent.action != Intent.ACTION_USER_UNLOCKED) return
        runCatching { ScreenShareConsent.startBackgroundMonitoring(context) }
    }
}
