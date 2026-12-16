package com.vendguard.sdk

import com.vendguard.sdk.model.HeartbeatResponse
import com.vendguard.sdk.model.RemoteReadiness
import com.vendguard.sdk.screen.ScreenInput
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class RecoveryProtocolTest {
    private val basic = RemoteReadiness(33, false, true, true, true, true, false)

    @Test fun legacyBackendNeverReceivesUnknownFields() {
        val response = Json.decodeFromString<HeartbeatResponse>(
            """{"serverTime":"2026-12-16T00:00:00Z","nextHeartbeatSeconds":30,"supportsRemoteReadiness":true}"""
        )
        assertFalse(response.supportsRecoveryV2)
        val fields = Json.parseToJsonElement(Json.encodeToString(basic)).jsonObject
        assertEquals(setOf("apiLevel", "deviceOwner", "touchEnabled", "batteryExempt",
            "notificationsEnabled", "monitorRunning", "deviceLocked"), fields.keys)
    }

    @Test fun disconnectedTouchServiceAndUnknownRootAreDistinct() {
        val report = basic.copy(homeSelected = true, touchReady = false, pollAgeSeconds = 0L,
            uptimeSeconds = 7L, hostView = KioskView.HOME.name, captureTier = "ANDROID_CONSENT")
        val payload = Json.encodeToString(report)
        assertFalse(payload.contains("hasRoot"))
        assertEquals(report, Json.decodeFromString<RemoteReadiness>(payload))
    }

    @Test fun newAndLegacyGesturesDecode() {
        val input = """{"kind":"swipe","x":0,"y":0,"endX":1,"endY":1,"durationMs":250}"""
        assertTrue(Json.decodeFromString<ScreenInput>(input).points.isEmpty())
        val path = input.dropLast(1) + ""","points":[{"x":0.2,"y":0.8}]}"""
        assertEquals(0.2f, Json.decodeFromString<ScreenInput>(path).points.single().x, 0.001f)
    }

    @Test fun tier1TouchAndKeyboardPayloadsDecode() {
        val codec = Json { ignoreUnknownKeys = true }
        val touch = codec.decodeFromString<ScreenInput>("""{"kind":"touch","action":"down","x":0.25,"y":0.75}""")
        assertEquals("down", touch.action)
        assertEquals(0.25f, touch.x, 0.001f)

        val text = codec.decodeFromString<ScreenInput>("""{"kind":"text","text":"abc 123"}""")
        assertEquals("abc 123", text.text)

        val keyCode = codec.decodeFromString<ScreenInput>("""{"kind":"keycode","keyCode":"KEYCODE_ENTER"}""")
        assertEquals("KEYCODE_ENTER", keyCode.keyCode)

        val tier1 = basic.copy(captureTier = "PRIVILEGED_ROOT", hasRoot = true)
        val tier2 = basic.copy(captureTier = "AUTO_CONSENT")
        assertEquals("PRIVILEGED_ROOT", codec.decodeFromString<RemoteReadiness>(codec.encodeToString(tier1)).captureTier)
        assertEquals("AUTO_CONSENT", codec.decodeFromString<RemoteReadiness>(codec.encodeToString(tier2)).captureTier)
    }
}
