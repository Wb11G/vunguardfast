package com.vendguard.sdk

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class BaseUrlVerificationTest {
    @Test
    fun checksReadinessBeforeSendingCredentialsAndRequiresRegisteredDevice() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val ready = AtomicBoolean(false)
        val deviceStatus = AtomicInteger(401)
        val deviceRequests = AtomicInteger()
        val healthAuthorization = AtomicReference<String?>()
        val deviceHeaders = AtomicReference<Pair<String?, String?>>()
        server.createContext("/health/ready") { request ->
            healthAuthorization.set(request.requestHeaders.getFirst("Authorization"))
            val body = if (ready.get()) """{"status":"ready"}""" else """{"status":"not_ready"}"""
            val bytes = body.toByteArray()
            request.sendResponseHeaders(200, bytes.size.toLong())
            request.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/device/screen/request") { request ->
            deviceRequests.incrementAndGet()
            deviceHeaders.set(request.requestHeaders.getFirst("X-Device-Id") to
                request.requestHeaders.getFirst("Authorization"))
            request.sendResponseHeaders(deviceStatus.get(), -1)
            request.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            assertTrue(runCatching { verifyDeviceBaseUrl(url, "test-device", "test-token") }.isFailure)
            assertEquals(0, deviceRequests.get())
            assertNull(healthAuthorization.get())

            ready.set(true)
            val rejected = runCatching { verifyDeviceBaseUrl(url, "test-device", "test-token") }
            assertTrue(rejected.exceptionOrNull() is IOException)
            assertEquals(1, deviceRequests.get())

            deviceStatus.set(204)
            verifyDeviceBaseUrl(url, "test-device", "test-token")
            assertEquals("test-device" to "Bearer test-token", deviceHeaders.get())
        } finally {
            server.stop(0)
        }
    }
}
