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
import com.vendguard.sdk.screen.ScreenShareConsent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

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
        check(!store.hasSavedRegistration()) { "Registrasi tersimpan belum bisa dibaca. Coba lagi setelah perangkat siap." }
        require(enrollmentCode.isNotBlank()) { "Kode enrollment wajib diisi" }
        require(allowedActions.isNotEmpty()) { "Minimal satu aksi host wajib didaftarkan" }
        val body = EnrollmentRequest(
            enrollmentCode = enrollmentCode.trim(),
            profile = EnrollmentProfile(cleanName, identity.get(), profile.deviceType),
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
            profile = VendGuardProfile(cleanName, profile.deviceType),
            allowedActions = body.allowedActions,
            allowInsecureLan = config.allowInsecureLan,
        )
        store.save(registration)
        return registration
    }

    fun load(): VendGuardRegistration? = store.load()

    /** Use only from local provisioning with a trusted Base URL for the same deployment. */
    suspend fun updateBaseUrl(): VendGuardRegistration {
        val current = checkNotNull(store.load()) { "Daftarkan perangkat terlebih dahulu." }
        if (current.baseUrl == config.normalizedBaseUrl) return current
        check(!ScreenShareConsent.sharingActive) { "Hentikan sesi layar sebelum mengganti Base URL." }

        verifyDeviceBaseUrl(config.normalizedBaseUrl, current.deviceId, current.deviceToken)

        check(!ScreenShareConsent.sharingActive) { "Hentikan sesi layar sebelum mengganti Base URL." }
        val latest = store.load()
        check(latest != null && latest.deviceId == current.deviceId &&
            latest.deviceToken == current.deviceToken && latest.baseUrl == current.baseUrl) {
            "Registrasi berubah selama pemeriksaan. Buka ulang pengaturan Base URL."
        }
        return latest.copy(baseUrl = config.normalizedBaseUrl, allowInsecureLan = config.allowInsecureLan)
            .also(store::save)
    }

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

        fun hasSavedRegistration(context: Context): Boolean =
            SecureRegistrationStore(context.applicationContext).hasSavedRegistration()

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

internal suspend fun verifyDeviceBaseUrl(baseUrl: String, deviceId: String, token: String) {
    val client = HttpClient(baseUrl, timeoutSeconds = 5, retry = false)
    val health = checkConnection("Server VendGuard tidak siap. Periksa Base URL dan koneksi.") {
        Json.parseToJsonElement(client.get("/health/ready", emptyMap())) as? JsonObject
    }
    check(health?.get("status") == JsonPrimitive("ready")) {
        "Base URL tidak mengarah ke gateway VendGuard yang siap."
    }
    checkConnection("Server baru tidak dapat memverifikasi registrasi perangkat ini.") {
        val response = client.get("/api/v1/device/screen/request", mapOf(
            "X-Device-Id" to deviceId,
            "Authorization" to "Bearer $token",
        ))
        if (response.isNotEmpty()) {
            val request = Json.parseToJsonElement(response) as? JsonObject
            check(request?.get("id") is JsonPrimitive && request["operator"] is JsonPrimitive)
        }
    }
}

private suspend fun <T> checkConnection(message: String, block: suspend () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    throw IOException(message, error)
}

