package com.vendguard.agent.vending

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.vendguard.agent.AgentApplication
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardVendingBridgeContract

class VendingTelemetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val caller = readCallerPackage(intent)
        if (caller != VendGuardVendingBridgeContract.FASTMART_BOX_PACKAGE) {
            Log.w("VendGuard", "Menolak broadcast vending dari paket tidak dikenal: $caller")
            return
        }
        val app = context.applicationContext as? AgentApplication ?: return
        when (intent.action) {
            VendGuardVendingBridgeContract.ACTION_TELEMETRY -> {
                val payload = intent.getStringExtra(VendGuardVendingBridgeContract.EXTRA_PAYLOAD_JSON)
                    ?.takeIf { it.isNotBlank() } ?: return
                app.onVendingTelemetryReceived(payload)
            }
            VendGuardVendingBridgeContract.ACTION_COMMAND_RESULT -> {
                val cmdId = intent.getStringExtra(VendGuardVendingBridgeContract.EXTRA_COMMAND_ID)
                    ?.takeIf { it.isNotBlank() } ?: return
                val success = intent.getBooleanExtra(VendGuardVendingBridgeContract.EXTRA_SUCCESS, false)
                val message = intent.getStringExtra(VendGuardVendingBridgeContract.EXTRA_MESSAGE).orEmpty()
                VendingCommandDispatcher.complete(
                    cmdId,
                    if (success) VendGuardActionResult.success(message.ifBlank { "Perintah vending selesai" })
                    else VendGuardActionResult.failure(message.ifBlank { "Perintah vending gagal" }),
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readCallerPackage(intent: Intent): String? {
        val token: PendingIntent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(VendGuardVendingBridgeContract.EXTRA_CALLER_IDENTITY, PendingIntent::class.java)
        } else {
            intent.getParcelableExtra(VendGuardVendingBridgeContract.EXTRA_CALLER_IDENTITY)
        }
        return token?.creatorPackage
    }
}
