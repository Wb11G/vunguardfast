package com.vendguard.sdk.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.media.AudioManager
import android.graphics.Path
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo

/** Enabled manually in Android settings during provisioning. */
class ScreenInputService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun perform(input: ScreenInput) {
        if (!ScreenShareService.running) return
        if (input.kind == "key") {
            when (input.key) {
                "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "APP_SWITCH" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "LOCK" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                "VOLUME_UP", "VOLUME_DOWN" -> {
                    val audio = getSystemService(AudioManager::class.java)
                    val direction = if (input.key == "VOLUME_UP") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
                }
            }
            return
        }
        val windows = getSystemService(WindowManager::class.java)
        val size = if (Build.VERSION.SDK_INT >= 30) {
            windows.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            android.graphics.Point().also { windows.defaultDisplay.getRealSize(it) }.let { it.x to it.y }
        }
        val path = Path().apply {
            moveTo(input.x * size.first, input.y * size.second)
            if (input.kind == "swipe") lineTo(input.endX * size.first, input.endY * size.second)
        }
        val duration = if (input.kind == "tap") 60L else input.durationMs.toLong().coerceIn(100, 1500)
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build(), null, null)
    }

    companion object {
        @Volatile private var current: ScreenInputService? = null

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java)
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == context.packageName &&
                    it.resolveInfo.serviceInfo.name == ScreenInputService::class.java.name }
        }

        internal fun isReady(): Boolean = current != null

        internal fun dispatch(input: ScreenInput) { current?.perform(input) }
    }
}
