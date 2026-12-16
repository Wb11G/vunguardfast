package com.vendguard.demo.compose

import android.os.Bundle
import com.vendguard.sdk.device.KioskHome
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.activity.SystemBarStyle
import com.vendguard.sdk.VendGuardConfig
import com.vendguard.sdk.VendGuardEnrollment
import com.vendguard.sdk.screen.ScreenShareConsent
import com.vendguard.sdk.screen.BackgroundReliability
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    private val app get() = application as DemoApplication
    private var homeSelected by mutableStateOf(false)
    private var batteryExempt by mutableStateOf(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        KioskHome.applyPendingWake(this)
    }

    override fun onResume() {
        super.onResume()
        app.mainVisible = true
        if (!ScreenShareConsent.monitorActive) ScreenShareConsent.startBackgroundMonitoring(this)
        homeSelected = KioskHome.isDefault(this)
        batteryExempt = BackgroundReliability.isBatteryExempt(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) ScreenShareConsent.prepareLocalPermissions(this)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        ScreenShareConsent.continueLocalPermissions(this, requestCode)
    }

    override fun onPause() {
        app.mainVisible = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_VendGuardCompose)
        super.onCreate(savedInstanceState)
        KioskHome.applyPendingWake(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    runCatching { ScreenShareConsent.checkAndPrompt(this@MainActivity) }
                    delay(2_000)
                }
            }
        }
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MaterialTheme {
                VendGuardDesignPilot(
                    app = app,
                    homeSelected = homeSelected,
                    batteryExempt = batteryExempt,
                    refreshBatteryExempt = { batteryExempt = BackgroundReliability.isBatteryExempt(this) },
                    openScreenShare = { ScreenShareConsent.open(this) },
                )
            }
        }
    }
}

internal fun serverConfig(url: String): VendGuardConfig =
    VendGuardConfig(url, allowInsecureLan = url.trim().startsWith("http://"))

