package com.vendguard.agent.vending

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.vendguard.sdk.model.VendGuardActionResult
import com.vendguard.sdk.model.VendGuardVendingBridgeContract
import com.vendguard.sdk.model.VendGuardVendingCommand
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

object VendingCommandDispatcher {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<VendGuardActionResult>>()

    fun isFastmartBoxInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(VendGuardVendingBridgeContract.FASTMART_BOX_PACKAGE, 0)
        true
    }.getOrDefault(false)

    suspend fun dispatch(
        context: Context,
        command: VendGuardVendingCommand,
        timeoutMs: Long = 25_000L,
    ): VendGuardActionResult {
        if (!isFastmartBoxInstalled(context)) {
            return VendGuardActionResult.failure("Aplikasi Fastmart Box (id.co.fastmart.box) tidak terpasang di perangkat")
        }
        val deferred = CompletableDeferred<VendGuardActionResult>()
        pending[command.id] = deferred
        try {
            val identity = PendingIntent.getBroadcast(
                context.applicationContext,
                0,
                Intent(),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val intent = Intent(VendGuardVendingBridgeContract.ACTION_COMMAND).apply {
                component = ComponentName(
                    VendGuardVendingBridgeContract.FASTMART_BOX_PACKAGE,
                    VendGuardVendingBridgeContract.FASTMART_BOX_COMMAND_RECEIVER,
                )
                putExtra(VendGuardVendingBridgeContract.EXTRA_COMMAND_ID, command.id)
                putExtra(VendGuardVendingBridgeContract.EXTRA_COMMAND_TYPE, command.commandType)
                putExtra(VendGuardVendingBridgeContract.EXTRA_PAYLOAD_JSON, command.payloadJson)
                putExtra(VendGuardVendingBridgeContract.EXTRA_CALLER_IDENTITY, identity)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            context.applicationContext.sendBroadcast(intent)
            return withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: VendGuardActionResult.failure("Fastmart Box tidak merespons perintah dalam ${timeoutMs / 1000} detik")
        } catch (error: Exception) {
            return VendGuardActionResult.failure("Gagal mengirim perintah ke Fastmart Box: ${error.message ?: "IPC error"}")
        } finally {
            pending.remove(command.id)
        }
    }

    fun complete(commandId: String, result: VendGuardActionResult) {
        pending.remove(commandId)?.complete(result)
    }
}
