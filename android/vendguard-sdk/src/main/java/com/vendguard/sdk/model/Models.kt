package com.vendguard.sdk.model

import kotlinx.serialization.Serializable

@Serializable
enum class VendGuardActionType {
    OPEN_MAINTENANCE,
    REFRESH_STATUS,
    DEVICE_OWNER_REBOOT,
    KIOSK_HOME,
    KIOSK_BACK,
    KIOSK_DIAGNOSTICS,
}

@Serializable
data class VendGuardProfile(val name: String, val deviceType: String = "UNSPECIFIED")

@Serializable
internal data class EnrollmentProfile(val name: String, val installationId: String, val deviceType: String = "UNSPECIFIED")

@Serializable
internal data class EnrollmentRequest(
    val enrollmentCode: String,
    val profile: EnrollmentProfile,
    val sdkVersion: String,
    val androidVersion: String,
    val model: String,
    val allowedActions: List<VendGuardActionType>,
)

@Serializable
internal data class EnrollmentResponse(val deviceId: String, val deviceToken: String, val locationId: String)

@Serializable
data class VendGuardTelemetry(
    val memoryFreeBytes: Long,
    val memoryTotalBytes: Long,
    val storageFreeBytes: Long,
    val storageTotalBytes: Long,
    val batteryLevelPercent: Int? = null,
    val batteryTemperatureC: Double? = null,
    val charging: Boolean? = null,
    val batteryPresent: Boolean? = null,
    val cpuTemperatureC: Double? = null,
    val cpuTemperatureSource: String? = null,
)

/** Values forwarded from the host vending app's existing controller callback. */
@Serializable
data class VendGuardMachineTelemetry(
    val doorStatus: String? = null,
    val temperatureDisplay: String? = null,
)

@Serializable
data class VendGuardStorageDiagnostic(
    val source: String,
    val lifeTimeAUsedPercent: Int? = null,
    val lifeTimeBUsedPercent: Int? = null,
    val preEolInfo: Int? = null,
    val detail: String = "",
)

@Serializable
internal data class HeartbeatRequest(
    val sdkVersion: String,
    val androidVersion: String,
    val model: String,
    val allowedActions: List<VendGuardActionType>,
    val telemetry: VendGuardTelemetry,
    val machineTelemetry: VendGuardMachineTelemetry? = null,
    val remoteReadiness: RemoteReadiness? = null,
)

@Serializable
internal data class RemoteReadiness(
    val apiLevel: Int,
    val deviceOwner: Boolean,
    val touchEnabled: Boolean,
    val batteryExempt: Boolean,
    val notificationsEnabled: Boolean,
    val monitorRunning: Boolean,
    val deviceLocked: Boolean,
    val captureTier: String? = null,
    val hasRoot: Boolean? = null,
    val homeSelected: Boolean? = null,
    val screenInteractive: Boolean? = null,
    val touchReady: Boolean? = null,
    val requestNotifications: Boolean? = null,
    val sessionNotifications: Boolean? = null,
    val pollAgeSeconds: Long? = null,
    val uptimeSeconds: Long? = null,
    val sharing: Boolean? = null,
    val hostView: String? = null,
)

@Serializable
data class VendGuardRemoteAction(val id: String, val type: VendGuardActionType, val expiresAt: String)

@Serializable
internal data class HeartbeatResponse(
    val serverTime: String,
    val nextHeartbeatSeconds: Long,
    val action: VendGuardRemoteAction? = null,
    val nextActionPollSeconds: Long? = null,
    val supportsRemoteReadiness: Boolean = false,
    val supportsRecoveryV2: Boolean = false,
)

@Serializable
internal data class ActionResultRequest(val success: Boolean, val message: String)

@Serializable
data class VendGuardRegistration(
    val baseUrl: String,
    val deviceId: String,
    val deviceToken: String,
    val locationId: String,
    val profile: VendGuardProfile,
    val allowedActions: List<VendGuardActionType>,
    val allowInsecureLan: Boolean,
)

data class VendGuardActionResult(val success: Boolean, val message: String) {
    companion object {
        fun success(message: String) = VendGuardActionResult(true, message)
        fun failure(message: String) = VendGuardActionResult(false, message)
    }
}

enum class VendGuardConnectionState { STOPPED, CONNECTING, ONLINE, BACKING_OFF, DELETED }

