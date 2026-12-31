package com.vendguard.sdk.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class VendGuardVendingSlot(
    val slotNo: Int,
    val productName: String = "",
    val stock: Int? = null,
    val active: Boolean? = null,
    val boardStatus: Int? = null,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val health: String = "UNKNOWN",
    val lastSuccessAt: String = "",
    val lastFailureAt: String = "",
    val lastEventAt: String = "",
    val lastEventType: String = "",
    val lastErrCode: Int? = null,
    val lastErrLabel: String = "",
)

@Serializable
data class VendGuardVendingDispense(
    val slotNo: Int = 0,
    val status: String = "",
    val errCode: Int? = null,
    val message: String = "",
    val source: String = "",
    val at: String = "",
    val productName: String = "",
)

@Serializable
data class VendGuardVendingTelemetry(
    val doorStatus: String = "",
    val temperatureDisplay: String = "",
    val temperatureC: Double? = null,
    val temperatureSensorOk: Boolean? = null,
    val boardConnected: Boolean? = null,
    val serialPort: String = "",
    val baudRate: String = "",
    val dropSensorEnabled: Boolean? = null,
    val driveBoardVersion: String = "",
    val coolerMode: String = "",
    val targetTemperatureC: Int? = null,
    val glassHeaterOn: Boolean? = null,
    val ledOn: Boolean? = null,
    val slots: List<VendGuardVendingSlot> = emptyList(),
    val lastDispense: VendGuardVendingDispense? = null,
    val lastSerialError: String = "",
)

@Serializable
internal data class VendingCommandWire(
    val id: String,
    val commandType: String,
    val payload: JsonObject = JsonObject(emptyMap()),
    val expiresAt: String = "",
)

data class VendGuardVendingCommand(
    val id: String,
    val commandType: String,
    val payloadJson: String = "{}",
    val expiresAt: String = "",
)

object VendGuardVendingBridgeContract {
    const val FASTMART_BOX_PACKAGE = "id.co.fastmart.box"
    const val FASTMART_BOX_COMMAND_RECEIVER = "id.co.fastmart.box.feature.admin.ui.VendGuardCommandReceiver"
    const val VENDGUARD_AGENT_PACKAGE = "com.vendguard.agent"
    const val VENDGUARD_AGENT_TELEMETRY_RECEIVER = "com.vendguard.agent.vending.VendingTelemetryReceiver"

    const val ACTION_TELEMETRY = "com.vendguard.action.VENDING_TELEMETRY"
    const val ACTION_COMMAND = "id.co.fastmart.box.action.VENDGUARD_COMMAND"
    const val ACTION_COMMAND_RESULT = "com.vendguard.action.VENDING_COMMAND_RESULT"

    const val EXTRA_PAYLOAD_JSON = "payload_json"
    const val EXTRA_CALLER_IDENTITY = "caller_identity"
    const val EXTRA_COMMAND_ID = "command_id"
    const val EXTRA_COMMAND_TYPE = "command_type"
    const val EXTRA_SUCCESS = "success"
    const val EXTRA_MESSAGE = "message"

    const val FRIDGE_HOT_THRESHOLD_C = 23.0

    fun classifySlotHealth(
        successCount: Int,
        failureCount: Int,
        boardStatus: Int? = null,
    ): String {
        val boardFault = boardStatus != null && boardStatus != 0 && boardStatus != 255
        return when {
            successCount == 0 && (failureCount > 0 || boardFault) -> "RED"
            successCount > 0 && (failureCount > 0 || boardFault) -> "YELLOW"
            successCount > 0 && failureCount == 0 && !boardFault -> "GREEN"
            else -> "UNKNOWN"
        }
    }

    fun tcnErrorLabel(code: Int): String = when (code) {
        0 -> "Normal"
        1 -> "Sensor fotoelektrik aktif tanpa pancaran"
        2 -> "Sensor fotoelektrik tidak merespons"
        3 -> "Output sensor terus aktif saat dispense"
        4 -> "Barang tidak terdeteksi jatuh (drop sensor)"
        22, 23, 24, 25 -> "Short circuit P-MOS (kode $code)"
        50, 51, 52, 53 -> "Short circuit N-MOS (kode $code)"
        72, 73, 80, 81 -> "Motor korsleting / short (kode $code)"
        100, 101, 102, 103 -> "Motor putus / open circuit (kode $code)"
        128 -> "RAM error / motor timeout"
        129 -> "Board driver tidak merespons (timeout)"
        130 -> "Data serial tidak lengkap"
        131 -> "Checksum komunikasi salah"
        132 -> "Alamat board salah"
        134, 255 -> "Jalur / slot tidak tersedia"
        135 -> "Kode error di luar rentang"
        144 -> "Motor berputar tetapi barang tidak jatuh"
        else -> "Error TCN kode $code"
    }
}
