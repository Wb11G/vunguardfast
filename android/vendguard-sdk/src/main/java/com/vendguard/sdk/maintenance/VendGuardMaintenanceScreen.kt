package com.vendguard.sdk.maintenance

import android.content.Context
import android.content.Intent
import androidx.annotation.MainThread

object VendGuardMaintenanceScreen {
    // The activity registers only while resumed and unregisters synchronously when paused.
    internal var visibleActivity: VendGuardMaintenanceActivity? = null

    val isVisible: Boolean
        @MainThread get() = visibleActivity?.isFinishing == false

    @MainThread
    fun close(): Boolean {
        val activity = visibleActivity?.takeUnless { it.isFinishing } ?: return false
        activity.finish()
        return true
    }

    fun open(context: Context, message: String, timeoutSeconds: Int = 60) {
        val safeTimeout = timeoutSeconds.coerceIn(15, 300)
        context.startActivity(
            Intent(context, VendGuardMaintenanceActivity::class.java)
                .putExtra(VendGuardMaintenanceActivity.EXTRA_MESSAGE, message.take(300))
                .putExtra(VendGuardMaintenanceActivity.EXTRA_TIMEOUT, safeTimeout)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }
}

