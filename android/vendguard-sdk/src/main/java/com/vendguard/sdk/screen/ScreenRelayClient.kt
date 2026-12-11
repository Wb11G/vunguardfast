package com.vendguard.sdk.screen

import com.vendguard.sdk.VendGuardConfig
import com.vendguard.sdk.internal.HttpClient
import com.vendguard.sdk.model.VendGuardRegistration
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
internal data class ScreenRequest(val id: String, val operator: String, val quality: Int = 720,
    val codec: String = "jpeg", val fps: Int = 30, val keepalive: Boolean = false)

internal data class VideoPacket(val bytes: ByteArray, val key: Boolean)

@Serializable
internal data class ScreenInput(
    val kind: String,
    val x: Float,
    val y: Float,
    val endX: Float,
    val endY: Float,
    val durationMs: Int,
    val key: String = "",
)

internal class ScreenRelayClient(registration: VendGuardRegistration) {
    private val base = VendGuardConfig(registration.baseUrl, registration.allowInsecureLan).normalizedBaseUrl
    private val headers = mapOf(
        "X-Device-Id" to registration.deviceId,
        "Authorization" to "Bearer ${registration.deviceToken}",
    )
    private val http = HttpClient(base, timeoutSeconds = 4, retry = false)
    private val videoHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .build()

    suspend fun pending(): ScreenRequest? = http.get("/api/v1/device/screen/request?quality=1&video=1&keepalive=1", headers)
        .takeIf(String::isNotBlank)?.let { Json.decodeFromString<ScreenRequest>(it) }

    suspend fun start(id: String, codec: String = "jpeg") {
        http.post(endpoint(id, "start"), "{\"codec\":\"$codec\"}", headers)
    }
    suspend fun stop(id: String) { http.post(endpoint(id, "stop"), "{}", headers) }
    suspend fun nextInput(id: String): ScreenInput? = http.get(endpoint(id, "input"), headers)
        .takeIf(String::isNotBlank)?.let { Json.decodeFromString<ScreenInput>(it) }
    suspend fun checkSession(id: String) { http.get(endpoint(id, "input") + "?watch=1", headers) }
    suspend fun send(id: String, jpeg: ByteArray) {
        http.postBytes(endpoint(id, "frame"), jpeg, "image/jpeg", headers)
    }

    suspend fun sendVideo(id: String, keepalive: Boolean, next: () -> VideoPacket?) = suspendCancellableCoroutine<Unit> { continuation ->
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                while (continuation.isActive) {
                    val packet = next() ?: break
                    if (packet.bytes.size > 1 shl 20) continue
                    sink.writeInt(packet.bytes.size)
                    sink.writeByte(if (packet.key) 1 else 0)
                    sink.write(packet.bytes)
                    sink.flush()
                }
            }
        }
        val query = if (keepalive) "?keepalive=1" else ""
        val request = Request.Builder().url(base + endpoint(id, "h264") + query)
            .post(body).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        val call = videoHttp.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!continuation.isActive) return
                    if (it.isSuccessful) continuation.resume(Unit)
                    else continuation.resumeWithException(IOException("VendGuard H.264 HTTP ${it.code}"))
                }
            }
        })
    }

    private fun endpoint(id: String, action: String): String {
        require(java.util.UUID.fromString(id).toString() == id)
        return "/api/v1/device/screen/$id/$action"
    }
}
