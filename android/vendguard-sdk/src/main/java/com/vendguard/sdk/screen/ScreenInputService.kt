package com.vendguard.sdk.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Enabled once during provisioning. Dispatches remote touch/navigation during active sessions
 * and performs strictly time-bounded auto-consent on SystemUI MediaProjection dialogs for Tier 2.
 */
class ScreenInputService : AccessibilityService() {
    private var lastAutoClickAt = 0L
    private var selectedEntireScreen = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val sessionId = armedSessionId ?: return
        val now = SystemClock.elapsedRealtime()
        if (now > armedUntil) {
            disarmAutoConsent()
            return
        }
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != SYSTEM_UI_PACKAGE) return
        if (now - lastAutoClickAt < 250L) return

        val root = rootInActiveWindow ?: return
        try {
            if (!looksLikeMediaProjectionDialog(root)) return

            // Android 14+ may present a mode spinner ("A single app" / "Satu aplikasi") before Start.
            if (!selectedEntireScreen && selectEntireScreenOption(root)) {
                lastAutoClickAt = now
                return
            }

            val startButton = findStartConsentButton(root)
            if (startButton != null && startButton.isEnabled) {
                lastAutoClickAt = now
                if (clickNodeOrParent(startButton)) {
                    selectedEntireScreen = false
                    if (armedSessionId == sessionId) {
                        disarmAutoConsent()
                    }
                }
            }
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    private fun looksLikeMediaProjectionDialog(root: AccessibilityNodeInfo): Boolean {
        val texts = mutableListOf<String>()
        val ids = mutableListOf<String>()
        collectNodeMetadata(root, texts, ids, 0)
        val joined = texts.joinToString(" ").lowercase()
        val hasProjectionId = ids.any {
            it.contains("screen_share", ignoreCase = true) ||
                it.contains("media_projection", ignoreCase = true) ||
                it.contains("record", ignoreCase = true)
        }
        if (hasProjectionId) return true
        val hasKeywords = PROJECTION_HINTS.any { joined.contains(it) }
        val hasActionButton = POSITIVE_LABELS.any { label -> texts.any { it.equals(label, ignoreCase = true) } }
        return hasKeywords && hasActionButton
    }

    private fun selectEntireScreenOption(root: AccessibilityNodeInfo): Boolean {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        while (nodes.isNotEmpty()) {
            val node = nodes.removeFirst()
            val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val viewId = node.viewIdResourceName?.lowercase().orEmpty()
            // If dropdown menu is open, pick Entire screen / Seluruh layar.
            if (ENTIRE_SCREEN_LABELS.any { text == it || desc == it }) {
                if (clickNodeOrParent(node)) {
                    selectedEntireScreen = true
                    return true
                }
            }
            // If spinner currently shows single app, click it to open choices.
            if (SINGLE_APP_LABELS.any { text.contains(it) || desc.contains(it) } ||
                (viewId.contains("screen_share_mode_spinner") && !text.contains("entire") && !text.contains("seluruh"))) {
                if (clickNodeOrParent(node)) return true
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(nodes::addLast)
            }
        }
        return false
    }

    private fun findStartConsentButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val nodes = ArrayDeque<AccessibilityNodeInfo>()
        nodes.add(root)
        var fallbackButton1: AccessibilityNodeInfo? = null
        while (nodes.isNotEmpty()) {
            val node = nodes.removeFirst()
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName.orEmpty()
            if (POSITIVE_LABELS.any { text.equals(it, ignoreCase = true) || desc.equals(it, ignoreCase = true) }) {
                return node
            }
            if (viewId == "android:id/button1" || viewId.endsWith(":id/button_start") || viewId.endsWith(":id/positive_button")) {
                fallbackButton1 = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(nodes::addLast)
            }
        }
        return fallbackButton1
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun collectNodeMetadata(node: AccessibilityNodeInfo, texts: MutableList<String>, ids: MutableList<String>, depth: Int) {
        if (depth > 8 || texts.size > 60) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(texts::add)
        node.viewIdResourceName?.takeIf { it.isNotEmpty() }?.let(ids::add)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodeMetadata(child, texts, ids, depth + 1)
        }
    }

    @Suppress("DEPRECATION")
    private fun perform(input: ScreenInput) {
        if (!ScreenShareConsent.sharingActive || !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        when (input.kind) {
            "key" -> {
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
            }
            "keycode" -> {
                when (input.keyCode) {
                    "KEYCODE_HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "KEYCODE_BACK", "KEYCODE_ESCAPE" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "KEYCODE_APP_SWITCH" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                    "KEYCODE_ENTER" -> performEnterOnFocus()
                    "KEYCODE_DEL" -> deleteLastCharOnFocus()
                    "KEYCODE_SPACE" -> insertTextOnFocus(" ")
                    "KEYCODE_TAB" -> moveFocusNext()
                }
            }
            "text" -> {
                if (input.text.isNotEmpty()) insertTextOnFocus(input.text)
            }
            "tap", "swipe" -> {
                val windows = getSystemService(WindowManager::class.java)
                val size = if (Build.VERSION.SDK_INT >= 30) {
                    windows.maximumWindowMetrics.bounds.let { it.width() to it.height() }
                } else {
                    android.graphics.Point().also { windows.defaultDisplay.getRealSize(it) }.let { it.x to it.y }
                }
                val path = Path().apply {
                    moveTo(input.x * size.first, input.y * size.second)
                    if (input.kind == "swipe") {
                        for (point in input.points.take(32)) lineTo(point.x * size.first, point.y * size.second)
                        lineTo(input.endX * size.first, input.endY * size.second)
                    }
                }
                val duration = if (input.kind == "tap") 60L else input.durationMs.toLong().coerceIn(100, 1500)
                dispatchGesture(GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build(), null, null)
            }
        }
    }

    private fun insertTextOnFocus(addition: String) {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        if (!focused.isEditable || focused.isPassword) return
        val existing = focused.text?.toString().orEmpty()
        // Skip hint text if node currently shows placeholder rather than actual text.
        val actual = if (Build.VERSION.SDK_INT >= 26 && focused.isShowingHintText) "" else existing
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, actual + addition) }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun deleteLastCharOnFocus() {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        if (!focused.isEditable || focused.isPassword) return
        val existing = focused.text?.toString().orEmpty()
        if (existing.isEmpty() || (Build.VERSION.SDK_INT >= 26 && focused.isShowingHintText)) return
        val next = existing.dropLast(1)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, next) }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun performEnterOnFocus() {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        if (Build.VERSION.SDK_INT >= 30) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return
        }
        if (focused.isEditable && focused.isMultiLine && !focused.isPassword) {
            insertTextOnFocus("\n")
        }
    }

    private fun moveFocusNext() {
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        focused.focusSearch(android.view.View.FOCUS_FORWARD)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    companion object {
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private val PROJECTION_HINTS = listOf(
            "merekam", "mentransmisikan", "tayangkan", "bagikan layar", "berbagi layar",
            "recording", "casting", "share screen", "capture everything", "menangkap semua",
            "entire screen", "seluruh layar", "single app", "satu aplikasi",
        )
        private val POSITIVE_LABELS = listOf(
            "Mulai sekarang", "Start now", "Mulai", "Start", "Izinkan", "Allow",
            "Bagikan layar", "Share screen", "Lanjutkan", "Continue", "OK",
        )
        private val ENTIRE_SCREEN_LABELS = listOf("entire screen", "seluruh layar")
        private val SINGLE_APP_LABELS = listOf("single app", "satu aplikasi")

        @Volatile private var current: ScreenInputService? = null
        @Volatile private var armedSessionId: String? = null
        @Volatile private var armedUntil = 0L

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java)
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == context.packageName &&
                    it.resolveInfo.serviceInfo.name == ScreenInputService::class.java.name }
        }

        internal fun armAutoConsent(sessionId: String, ttlMs: Long = 12_000L) {
            armedSessionId = sessionId
            armedUntil = SystemClock.elapsedRealtime() + ttlMs
            current?.selectedEntireScreen = false
        }

        internal fun disarmAutoConsent() {
            armedSessionId = null
            armedUntil = 0L
            current?.selectedEntireScreen = false
        }

        internal fun isReady(): Boolean = current != null

        internal fun dispatch(input: ScreenInput) { current?.perform(input) }
    }
}
