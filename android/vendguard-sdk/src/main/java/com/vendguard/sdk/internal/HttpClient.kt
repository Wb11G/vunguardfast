package com.vendguard.sdk.internal

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class VendGuardHttpException(val status: Int, message: String) : IOException(message)

internal class HttpClient(private val baseUrl: String, timeoutSeconds: Long = 20, retry: Boolean = true) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(minOf(10, timeoutSeconds), TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds * 2, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(retry)
        .build()

    suspend fun post(path: String, body: String, headers: Map<String, String> = emptyMap()): String {
        val request = Request.Builder()
            .url(baseUrl + path)
            .post(body.toRequestBody("application/json".toMediaType()))
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return execute(request)
    }

    suspend fun get(path: String, headers: Map<String, String>): String = execute(
        Request.Builder().url(baseUrl + path).get()
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build(),
    )

    suspend fun postBytes(path: String, body: ByteArray, media: String, headers: Map<String, String>): String =
        execute(Request.Builder().url(baseUrl + path)
            .post(body.toRequestBody(media.toMediaType()))
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build())

    private suspend fun execute(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val body = it.body.string()
                        if (!continuation.isActive) return
                        if (it.isSuccessful) continuation.resume(body)
                        else continuation.resumeWithException(
                            VendGuardHttpException(it.code, "VendGuard HTTP ${it.code}: ${body.take(240)}"),
                        )
                    }
                } catch (e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }
}

