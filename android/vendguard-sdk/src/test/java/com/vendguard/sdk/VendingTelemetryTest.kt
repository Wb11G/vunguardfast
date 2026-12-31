package com.vendguard.sdk

import com.vendguard.sdk.model.VendGuardVendingBridgeContract
import com.vendguard.sdk.model.VendGuardVendingSlot
import com.vendguard.sdk.model.VendGuardVendingTelemetry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VendingTelemetryTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun classifiesDropHealthIntoRedYellowGreenAndUnknown() {
        assertEquals("GREEN", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 4, failureCount = 0, boardStatus = 0))
        assertEquals("YELLOW", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 3, failureCount = 1, boardStatus = 0))
        assertEquals("YELLOW", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 2, failureCount = 0, boardStatus = 4))
        assertEquals("RED", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 0, failureCount = 2, boardStatus = 4))
        assertEquals("RED", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 0, failureCount = 0, boardStatus = 100))
        assertEquals("UNKNOWN", VendGuardVendingBridgeContract.classifySlotHealth(successCount = 0, failureCount = 0, boardStatus = 0))
    }

    @Test
    fun serializesAndDeserializesVendingTelemetrySnapshot() {
        val sample = VendGuardVendingTelemetry(
            doorStatus = "CLOSED",
            temperatureDisplay = "6.0°C",
            temperatureC = 6.0,
            temperatureSensorOk = true,
            boardConnected = true,
            serialPort = "/dev/ttyS1",
            baudRate = "9600",
            dropSensorEnabled = true,
            coolerMode = "COOL",
            targetTemperatureC = 5,
            glassHeaterOn = false,
            ledOn = true,
            slots = listOf(
                VendGuardVendingSlot(
                    slotNo = 11,
                    productName = "Air Mineral 600ml",
                    stock = 6,
                    boardStatus = 0,
                    successCount = 10,
                    failureCount = 0,
                    health = "GREEN",
                ),
            ),
        )
        val encoded = json.encodeToString(sample)
        val decoded = json.decodeFromString<VendGuardVendingTelemetry>(encoded)
        assertEquals(6.0, decoded.temperatureC ?: 0.0, 0.001)
        assertEquals(1, decoded.slots.size)
        assertEquals("Air Mineral 600ml", decoded.slots[0].productName)
        assertTrue(VendGuardVendingBridgeContract.tcnErrorLabel(4).contains("drop sensor", ignoreCase = true))
        assertTrue(VendGuardVendingBridgeContract.tcnErrorLabel(100).contains("Motor", ignoreCase = true))
    }
}
