package com.vendguard.sdk.device

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class VendGuardDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        UninstallProtection.enforceDeviceOwnerProtection(context)
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        UninstallProtection.enforceDeviceOwnerProtection(context)
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "VendGuard melindungi layanan jarak jauh dan kesehatan perangkat agar tidak terhapus secara tidak sengaja."
}
