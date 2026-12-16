package com.vendguard.sdk.privileged

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.util.Log
import com.vendguard.sdk.screen.ScreenInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object PrivilegedCaptureBridge {
    private const val PREFS = "vendguard_privileged"
    private const val KEY_ROOT_CONFIRMED = "root_confirmed"
    private const val KEY_ROOT_PROBED = "root_probed"
    private val suPaths = listOf(
        "/system/xbin/su",
        "/system/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su",
        "/data/local/bin/su",
    )

    @Volatile
    private var cachedRootReady: Boolean? = null

    fun hasSuBinary(): Boolean {
        if (suPaths.any { File(it).exists() }) return true
        val path = System.getenv("PATH") ?: return false
        return path.split(':').any { dir -> dir.isNotBlank() && File(dir, "su").exists() }
    }

    fun isRootConfirmed(context: Context): Boolean =
        cachedRootReady == true || context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ROOT_CONFIRMED, false)

    fun markRootConfirmed(context: Context, granted: Boolean) {
        cachedRootReady = granted
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ROOT_CONFIRMED, granted)
            .putBoolean(KEY_ROOT_PROBED, true)
            .apply()
    }

    /**
     * Checks whether su can execute silently as uid=0.
     * Probes su -c id once when su exists on disk (or when [allowPrompt] is true), then persists
     * the outcome so non-Magisk rooted boards activate Tier 1 automatically without repeated prompts.
     */
    fun isRootReady(context: Context, allowPrompt: Boolean = false): Boolean {
        cachedRootReady?.let { return it }
        if (!hasSuBinary()) {
            cachedRootReady = false
            return false
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previouslyConfirmed = prefs.getBoolean(KEY_ROOT_CONFIRMED, false)
        val alreadyProbed = prefs.getBoolean(KEY_ROOT_PROBED, false)
        if (!previouslyConfirmed && alreadyProbed && !allowPrompt) {
            cachedRootReady = false
            return false
        }
        val granted = runCatching {
            val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                false
            } else {
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.exitValue() == 0 && output.contains("uid=0")
            }
        }.getOrDefault(false)
        markRootConfirmed(context, granted)
        return granted
    }

    /** Used during warehouse setup or explicit root activation to trigger/confirm su grant once. */
    suspend fun verifyRoot(context: Context): Boolean = withContext(Dispatchers.IO) {
        cachedRootReady = null
        isRootReady(context, allowPrompt = true)
    }

    fun readAdbTcpPort(): Int? = runCatching {
        val sp = Class.forName("android.os.SystemProperties")
        val get = sp.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, "service.adb.tcp.port", "") as? String)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }.getOrNull()
}

internal class PrivilegedDaemonSession(
    private val context: Context,
    private val maxEdge: Int,
    private val targetFps: Int,
    private val codec: String,
) {
    private val json = Json { encodeDefaults = true }
    private val stopped = AtomicBoolean(false)
    private var serverSocket: LocalServerSocket? = null
    private var process: Process? = null
    private var videoSocket: LocalSocket? = null
    private var inputSocket: LocalSocket? = null
    private var videoIn: DataInputStream? = null
    private var inputOut: OutputStream? = null

    fun start(): Boolean {
        val apkPath = context.packageCodePath ?: return false
        val socketName = "vg_priv_${System.nanoTime()}_${SecureRandom().nextInt(100_000)}"
        val token = ByteArray(24).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }

        val server = LocalServerSocket(socketName)
        serverSocket = server

        val cmd = "CLASSPATH=${shellQuote(apkPath)} /system/bin/app_process /system/bin " +
            "com.vendguard.sdk.privileged.VendGuardPrivilegedServer " +
            "${shellQuote(socketName)} $maxEdge $targetFps ${shellQuote(codec)}"

        val proc = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(false)
            .start()
        process = proc

        // Send auth token via stdin so it is never exposed in process arguments.
        proc.outputStream.write((token + "\n").toByteArray(StandardCharsets.UTF_8))
        proc.outputStream.flush()

        Thread {
            runCatching {
                proc.errorStream.bufferedReader().use { reader ->
                    while (!stopped.get()) {
                        val line = reader.readLine() ?: break
                        Log.d("VendGuardPriv", line)
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        val deadline = System.currentTimeMillis() + 6_000L
        while ((videoSocket == null || inputSocket == null) && System.currentTimeMillis() < deadline && !stopped.get()) {
            val client = acceptWithTimeout(server, 1_500) ?: continue
            val reader = BufferedReader(InputStreamReader(client.inputStream, StandardCharsets.UTF_8))
            val hello = runCatching { reader.readLine() }.getOrNull()
            when (hello) {
                "VIDEO:$token" -> {
                    videoSocket = client
                    videoIn = DataInputStream(client.inputStream)
                }
                "INPUT:$token" -> {
                    inputSocket = client
                    inputOut = client.outputStream
                }
                else -> runCatching { client.close() }
            }
        }

        if (videoSocket == null || inputSocket == null) {
            stop()
            return false
        }
        PrivilegedCaptureBridge.markRootConfirmed(context, true)
        return true
    }

    /** Reads [flag, payload] where flag is 0/1 for H.264 (or keepalive when empty) and 2 for JPEG. */
    fun readNextPacket(): Pair<Int, ByteArray>? {
        val input = videoIn ?: return null
        return try {
            val size = input.readInt()
            val flag = input.readUnsignedByte()
            if (size < 0 || size > (2 shl 20)) return null
            val bytes = ByteArray(size)
            if (size > 0) {
                input.readFully(bytes)
            }
            flag to bytes
        } catch (_: EOFException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun sendInput(input: ScreenInput) {
        val out = inputOut ?: return
        runCatching {
            val line = json.encodeToString(input) + "\n"
            out.write(line.toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
    }

    @Synchronized
    fun sendCommand(kind: String) {
        val out = inputOut ?: return
        runCatching {
            out.write("{\"kind\":\"$kind\"}\n".toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        sendCommand("stop")
        runCatching { videoSocket?.close() }
        runCatching { inputSocket?.close() }
        runCatching { serverSocket?.close() }
        runCatching { process?.destroy() }
        videoSocket = null
        inputSocket = null
        serverSocket = null
        process = null
    }

    private fun acceptWithTimeout(server: LocalServerSocket, timeoutMs: Long): LocalSocket? {
        // LocalServerSocket.accept() does not honor setSoTimeout on all Android versions; use helper thread.
        var accepted: LocalSocket? = null
        val t = Thread {
            accepted = runCatching { server.accept() }.getOrNull()
        }
        t.start()
        t.join(timeoutMs)
        if (t.isAlive) {
            t.interrupt()
            return null
        }
        return accepted
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
}
