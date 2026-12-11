package com.vendguard.sdk.device

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.vendguard.sdk.model.VendGuardActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DeviceOwnerRebooter(context: Context) {
    private val applicationContext = context.applicationContext
    private val policyManager = applicationContext.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(applicationContext, VendGuardDeviceAdminReceiver::class.java)

    fun isSupported(): Boolean = policyManager.isDeviceOwnerApp(applicationContext.packageName)

    fun schedule(scope: CoroutineScope, delayMillis: Long = 5_000): VendGuardActionResult {
        if (!isSupported()) {
            return VendGuardActionResult.failure(
                "Reboot ditolak: aplikasi bukan Device Owner yang diprovisikan secara resmi",
            )
        }
        scope.launch(Dispatchers.Main) {
            delay(delayMillis)
            try {
                policyManager.reboot(admin)
            } catch (error: SecurityException) {
                Log.w("VendGuard", "Sistem menolak reboot Device Owner", error)
            } catch (error: IllegalStateException) {
                Log.w("VendGuard", "Perangkat sedang tidak siap untuk reboot", error)
            }
        }
        return VendGuardActionResult.success("Reboot Device Owner dijadwalkan")
    }
}

