package com.vendguard.sdk

import android.content.Context
import android.os.Build
import com.vendguard.sdk.internal.HttpClient
import com.vendguard.sdk.internal.InstallationIdentity
import com.vendguard.sdk.internal.SecureRegistrationStore
import com.vendguard.sdk.model.EnrollmentProfile
import com.vendguard.sdk.model.EnrollmentRequest
import com.vendguard.sdk.model.EnrollmentResponse
import com.vendguard.sdk.model.VendGuardActionType
import com.vendguard.sdk.model.VendGuardProfile
import com.vendguard.sdk.model.VendGuardRegistration
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class VendGuardEnrollment(
    context: Context,
    private val config: VendGuardConfig,
) {
    private val applicationContext = context.applicationContext
    private val store = SecureRegistrationStore(applicationContext)
    private val identity = InstallationIdentity(applicationContext)
    private val json = Json { ignoreUnknownKeys = false }

    suspend fun register(
        profile: VendGuardProfile,
        enrollmentCode: String,
        allowedActions: Set<VendGuardActionType>,
    ): VendGuardRegistration {
        val cleanName = validateName(profile.name)
        store.load()?.let {
            require(it.baseUrl == config.normalizedBaseUrl) { "Instalasi sudah terdaftar pada server lain" }
            return it
        }
        require(enrollmentCode.isNotBlank()) { "Kode enrollment wajib diisi" }
        require(allowedActions.isNotEmpty()) { "Minimal satu aksi host wajib didaftarkan" }
        val body = EnrollmentRequest(
            enrollmentCode = enrollmentCode.trim(),
            profile = EnrollmentProfile(cleanName, identity.get()),
            sdkVersion = SDK_VERSION,
            androidVersion = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString(),
            model = Build.MANUFACTURER + " " + Build.MODEL,
            allowedActions = allowedActions.sortedBy { it.name },
        )
        val response = json.decodeFromString<EnrollmentResponse>(
            HttpClient(config.normalizedBaseUrl).post("/api/v1/device/enroll", json.encodeToString(body)),
        )
        val registration = VendGuardRegistration(
            baseUrl = config.normalizedBaseUrl,
            deviceId = response.deviceId,
            deviceToken = response.deviceToken,
            locationId = response.locationId,
            profile = VendGuardProfile(cleanName),
            allowedActions = body.allowedActions,
            allowInsecureLan = config.allowInsecureLan,
        )
        store.save(registration)
        return registration
    }

    fun load(): VendGuardRegistration? = store.load()

    fun clear() = store.clear()

    private fun validateName(value: String): String {
        val clean = value.trim()
        require(clean.isNotEmpty()) { "Nama mesin wajib diisi" }
        require(clean.length <= 64) { "Nama mesin maksimal 64 karakter" }
        require(clean.none(Char::isISOControl)) { "Nama mesin mengandung karakter kontrol" }
        return clean
    }

    companion object {
        const val SDK_VERSION = "2.0.0"

        fun load(context: Context): VendGuardRegistration? =
            SecureRegistrationStore(context.applicationContext).load()

        /** Apply only from trusted local provisioning, then restart the agent with the returned registration. */
        fun setKioskNavigation(context: Context, enabled: Boolean): VendGuardRegistration? {
            val store = SecureRegistrationStore(context.applicationContext)
            val current = store.load() ?: return null
            val actions = current.allowedActions.filterNot { it in kioskNavigationActions }
            val updated = current.copy(allowedActions = if (enabled) actions + kioskNavigationActions else actions)
            if (updated != current) store.save(updated)
            return updated
        }

        fun isKioskNavigationEnabled(registration: VendGuardRegistration): Boolean =
            registration.allowedActions.containsAll(kioskNavigationActions)

        private val kioskNavigationActions = listOf(
            VendGuardActionType.KIOSK_HOME,
            VendGuardActionType.KIOSK_BACK,
            VendGuardActionType.KIOSK_DIAGNOSTICS,
        )

        fun clear(context: Context) =
            SecureRegistrationStore(context.applicationContext).clear()
    }
}

