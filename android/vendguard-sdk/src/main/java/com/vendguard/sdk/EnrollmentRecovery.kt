package com.vendguard.sdk

import android.content.Context
import com.vendguard.sdk.internal.SecureRegistrationStore
import com.vendguard.sdk.screen.ScreenShareConsent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Retry reading existing encrypted data only. Never enroll, launch UI or start a screen session. */
object EnrollmentRecovery {
    fun restore(context: Context, scope: CoroutineScope, pending: () -> Unit,
                ready: (com.vendguard.sdk.model.VendGuardRegistration) -> Unit) {
        val app = context.applicationContext
        val store = SecureRegistrationStore(app)
        val registration = store.load()
        if (registration != null) {
            ready(registration)
            return
        }
        if (!store.hasSavedRegistration()) return
        pending()
        scope.launch(Dispatchers.IO) {
            var seconds = 1L
            while (isActive && store.hasSavedRegistration()) {
                delay(seconds * 1_000)
                if (store.load() != null) {
                    val restored = withContext(Dispatchers.Main.immediate) {
                        val latest = store.load() ?: return@withContext false
                        ready(latest)
                        ScreenShareConsent.startBackgroundMonitoring(app)
                        true
                    }
                    if (restored) break
                }
                seconds = (seconds * 2).coerceAtMost(60)
            }
        }
    }
}
