package com.vendguard.sdk.screen

import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vendguard.sdk.VendGuardEnrollment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

class ScreenShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        val id = intent?.getStringExtra(SESSION)
        val quality = intent?.getIntExtra(QUALITY, 720)?.takeIf { it == 420 || it == 720 || it == 1080 } ?: 720
        val codec = intent?.getStringExtra(CODEC)?.takeIf { it == "h264" } ?: "jpeg"
        val fps = intent?.getIntExtra(TARGET_FPS, 30)?.takeIf { it == 30 || it == 60 } ?: 30
        val keepalive = intent?.getBooleanExtra(KEEPALIVE, false) ?: false
        val consent = intent?.consentIntent()
        val registration = VendGuardEnrollment.load(this)
        if (id == null || consent == null || registration == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                notifications.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Berbagi layar VendGuard", NotificationManager.IMPORTANCE_LOW),
                )
            }
            check(canShowNotification())
            val stop = PendingIntent.getService(
                this, 0, Intent(this, ScreenShareService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(
                this, 0, Intent(this, ScreenShareActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("VendGuard sedang membagikan layar")
                .setContentText("Ketuk Hentikan untuk menutup sesi.")
                .setContentIntent(open)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Hentikan", stop)
                .build()
            val serviceType = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        scope.launch {
            try {
                stream(ScreenRelayClient(registration), id, consent, quality, codec, fps, keepalive)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Consent revoked, relay disconnected, or capture unavailable.
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun dispatchScreenInput(input: ScreenInput) {
        ScreenInputService.dispatch(input)
        when (input.kind) {
            "swipe" -> delay(maxOf(65, input.durationMs.coerceIn(100, 1500)).toLong())
            "tap" -> delay(65L)
            else -> Unit
        }
    }

    private suspend fun stream(relay: ScreenRelayClient, id: String, consent: Intent, quality: Int, requestedCodec: String, fps: Int, keepalive: Boolean) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(Activity.RESULT_OK, consent) ?: return
        val callback = object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }
        var startAttempted = false
        try {
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
            val (width, height) = captureSize(quality)
            val video = if (requestedCodec == "h264") runCatching { prepareVideo(width, height, quality, fps) }.getOrNull() else null
            val encoder = video?.first
            val reader = if (encoder == null) ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2) else null
            try {
                val surface: Surface = video?.second ?: reader!!.surface
                try {
                    val display = projection.createVirtualDisplay(
                        "VendGuard", width, height, resources.displayMetrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
                    ) ?: return
                    try {
                        startAttempted = true
                        relay.start(id, if (encoder == null) "jpeg" else "h264", mediaProjection = true, touchReady = ScreenInputService.isReady())
                        coroutineScope {
                            val inputPoll = launch {
                                var retryStreamAt = 0L
                                while (isActive) {
                                    if (ScreenInputService.isReady() && android.os.SystemClock.elapsedRealtime() >= retryStreamAt) {
                                        try {
                                            relay.inputEvents(id).collect { input -> dispatchScreenInput(input) }
                                        } catch (_: IOException) {
                                            // APK baru masih bisa memakai backend atau proxy yang hanya mendukung polling.
                                        }
                                        retryStreamAt = android.os.SystemClock.elapsedRealtime() + 30_000L
                                        relay.checkSession(id)
                                    } else if (ScreenInputService.isReady()) {
                                        val started = android.os.SystemClock.elapsedRealtime()
                                        val input = relay.nextInput(id)
                                        if (input != null) {
                                            dispatchScreenInput(input)
                                        } else if (android.os.SystemClock.elapsedRealtime() - started < 150) {
                                            delay(150)
                                        }
                                    } else {
                                        if (keepalive) relay.checkSession(id)
                                        delay(2_000)
                                    }
                                }
                            }
                            try {
                                if (encoder == null) sendFrames(relay, id, reader!!, width, height, quality)
                                else {
                                    val streamJob = coroutineContext[Job]
                                    relay.sendVideo(id, keepalive) { nextVideoPacket(encoder, streamJob, keepalive) }
                                }
                            } finally { inputPoll.cancel() }
                        }
                    } finally {
                        display.release()
                    }
                } finally { if (encoder != null) surface.release() }
            } finally {
                reader?.close()
                if (encoder != null) {
                    runCatching { encoder.stop() }
                    encoder.release()
                }
            }
        } finally {
            projection.unregisterCallback(callback)
            projection.stop()
            if (startAttempted) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(1_800) { runCatching { relay.stop(id) } }
                }
            }
        }
    }

    private fun createEncoder(width: Int, height: Int, quality: Int, fps: Int): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 400_000L)
            val bitrate = when (quality) { 420 -> 1_200_000; 1080 -> 4_000_000; else -> 2_500_000 }
            setInteger(MediaFormat.KEY_BIT_RATE, if (fps == 60) bitrate * 2 else bitrate)
            if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { codec ->
            try { codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
            catch (e: Exception) { codec.release(); throw e }
        }
    }

    private fun prepareVideo(width: Int, height: Int, quality: Int, fps: Int): Pair<MediaCodec, Surface> {
        val codec = createEncoder(width, height, quality, fps)
        try {
            val surface = codec.createInputSurface()
            try {
                codec.start()
                return codec to surface
            } catch (e: Exception) { surface.release(); throw e }
        } catch (e: Exception) { codec.release(); throw e }
    }

    private var parameterSets = ByteArray(0)

    private fun nextVideoPacket(codec: MediaCodec, job: Job?, keepalive: Boolean): VideoPacket? {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val info = MediaCodec.BufferInfo()
        val idleUntil = SystemClock.elapsedRealtime() + 5_000
        while (job?.isActive == true && canShowNotification() && power.isInteractive && !keyguard.isKeyguardLocked) {
            if (keepalive && SystemClock.elapsedRealtime() >= idleUntil) return VideoPacket(ByteArray(0), false)
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val format = codec.outputFormat
                parameterSets = listOf("csd-0", "csd-1").mapNotNull { name ->
                    format.getByteBuffer(name)?.let { buffer -> annexB(ByteArray(buffer.remaining()).also(buffer::get)) }
                }.fold(ByteArray(0)) { acc, bytes -> acc + bytes }
                continue
            }
            if (index < 0) continue
            try {
                if (info.size == 0) continue
                val buffer = codec.getOutputBuffer(index) ?: continue
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val bytes = ByteArray(info.size).also(buffer::get)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    parameterSets = annexB(bytes)
                    continue
                }
                val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                return VideoPacket(if (key && parameterSets.isNotEmpty()) parameterSets + bytes else bytes, key)
            } finally { codec.releaseOutputBuffer(index, false) }
        }
        return null
    }

    private fun annexB(bytes: ByteArray): ByteArray =
        if (bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            (bytes[2] == 1.toByte() || (bytes[2] == 0.toByte() && bytes[3] == 1.toByte()))) bytes
        else byteArrayOf(0, 0, 0, 1) + bytes

    private suspend fun sendFrames(relay: ScreenRelayClient, id: String, reader: ImageReader, width: Int, height: Int, quality: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val pixels = ByteBuffer.allocate(width * height * 4)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val interval = when (quality) { 420 -> 75L; 1080 -> 110L; else -> 90L }
        try {
            var lastFrame: ByteArray? = null
            var lastSentAt = 0L
            while (scope.isActive && canShowNotification() && power.isInteractive && !keyguard.isKeyguardLocked) {
                val cycleStart = SystemClock.elapsedRealtime()
                val nextFrame = withContext(Dispatchers.Default) {
                    reader.acquireLatestImage()?.use { encode(it, bitmap, pixels, quality) }
                }
                if (!power.isInteractive || keyguard.isKeyguardLocked) break
                val changed = nextFrame != null && (lastFrame == null || !nextFrame.contentEquals(lastFrame))
                if (changed) lastFrame = nextFrame
                val now = SystemClock.elapsedRealtime()
                if ((changed || now - lastSentAt >= 2_000) && lastFrame != null) {
                    relay.send(id, lastFrame)
                    lastSentAt = SystemClock.elapsedRealtime()
                }
                delay((interval - (SystemClock.elapsedRealtime() - cycleStart)).coerceAtLeast(10))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun encode(image: Image, bitmap: Bitmap, pixels: ByteBuffer, quality: Int): ByteArray? {
        val plane = image.planes[0]
        check(plane.pixelStride == 4)
        val source = plane.buffer
        val rowBytes = bitmap.width * 4
        val limit = source.limit()
        pixels.clear()
        for (row in 0 until bitmap.height) {
            val offset = row * plane.rowStride
            source.limit(limit)
            source.position(offset)
            source.limit(offset + rowBytes)
            pixels.put(source)
        }
        pixels.flip()
        bitmap.copyPixelsFromBuffer(pixels)
        val jpeg = ByteArrayOutputStream()
        val qualities = when (quality) { 420 -> listOf(70, 55, 40); 1080 -> listOf(60, 45, 30); else -> listOf(65, 50, 35) }
        for (jpegQuality in qualities) {
            jpeg.reset()
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, jpeg) && jpeg.size() <= 2 * 1024 * 1024) {
                return jpeg.toByteArray()
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun captureSize(quality: Int): Pair<Int, Int> {
        val windows = getSystemService(WindowManager::class.java)
        val size = if (Build.VERSION.SDK_INT >= 30) {
            windows.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            android.util.DisplayMetrics().also { windows.defaultDisplay.getRealMetrics(it) }
                .let { it.widthPixels to it.heightPixels }
        }
        val maxEdge = when (quality) { 420 -> 750.0; 1080 -> 1920.0; else -> 1280.0 }
        val scale = minOf(1.0, maxEdge / maxOf(size.first, size.second))
        fun even(value: Int) = (value.coerceAtLeast(2) / 2) * 2
        return even((size.first * scale).toInt()) to even((size.second * scale).toInt())
    }

    private fun canShowNotification(): Boolean =
        notifications.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 ||
            notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

    @Suppress("DEPRECATION")
    private fun Intent.consentIntent(): Intent? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(CONSENT, Intent::class.java)
    } else {
        getParcelableExtra(CONSENT)
    }

    override fun onDestroy() {
        scope.cancel()
        running = false
        super.onDestroy()
    }

    internal companion object {
        const val SESSION = "com.vendguard.screen.session"
        const val QUALITY = "com.vendguard.screen.quality"
        const val CODEC = "com.vendguard.screen.codec"
        const val TARGET_FPS = "com.vendguard.screen.fps"
        const val KEEPALIVE = "com.vendguard.screen.keepalive"
        const val CONSENT = "com.vendguard.screen.consent"
        private const val STOP = "com.vendguard.screen.stop"
        internal const val CHANNEL = "vendguard_screen"
        private const val NOTIFICATION_ID = 724
        @Volatile var running = false
            private set
    }
}
