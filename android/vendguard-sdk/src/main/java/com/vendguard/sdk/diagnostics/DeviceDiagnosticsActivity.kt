package com.vendguard.sdk.diagnostics

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

class DeviceDiagnosticsActivity : Activity() {
    companion object {
        fun open(context: Context) {
            val intent = Intent(context, DeviceDiagnosticsActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        private const val CAMERA_REQUEST = 210
        private const val BATTERY_TEST_MS = 10 * 60 * 1_000L
    }

    private val navy = Color.rgb(16, 21, 121)
    private val ink = Color.rgb(20, 23, 45)
    private val muted = Color.rgb(80, 89, 117)
    private val surface = Color.rgb(239, 241, 251)
    private val green = Color.rgb(0, 110, 72)
    private val red = Color.rgb(160, 44, 44)
    private val handler = Handler(Looper.getMainLooper())
    private val hardware by lazy { DiagnosticHardware(this) }
    private val reportStore by lazy { DiagnosticReportStore(this) }
    private val results = linkedMapOf<DiagnosticTest, DiagnosticResult>()
    private val resultDetails = linkedMapOf<DiagnosticTest, String>()
    private var currentDetail = ""
    private var screen = "summary"
    private var current: DiagnosticTest? = null
    private var sensorListener: SensorEventListener? = null
    private var resumeAction: (() -> Unit)? = null
    private var volumeFeedback: ((Int) -> Unit)? = null
    private var audio: AudioTrack? = null
    private var torchId: String? = null
    private var cameraResultButton: Button? = null
    private var cameraMessage: TextView? = null
    private var brightnessBeforeTest = -1f
    private var colorTestActive = false
    private var gridActive = false
    private var batteryRunning = false
    private var batteryMessage: TextView? = null
    private var vibrationStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        reportStore.load()?.results?.forEach { entry ->
            val test = DiagnosticTest.entries.firstOrNull { it.name == entry.test } ?: return@forEach
            val result = DiagnosticResult.entries.firstOrNull { it.name == entry.status } ?: return@forEach
            results[test] = result
            resultDetails[test] = entry.detail
        }
        for (test in DiagnosticTest.entries) {
            val saved = savedInstanceState?.getString(test.name)
            DiagnosticResult.entries.firstOrNull { it.name == saved }?.let { results[test] = it }
            savedInstanceState?.getString(test.name + "_detail")?.let { resultDetails[test] = it }
        }
        showSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        results.forEach { (test, result) -> outState.putString(test.name, result.name) }
        resultDetails.forEach { (test, detail) -> outState.putString(test.name + "_detail", detail) }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumeAction?.invoke()
    }

    override fun onPause() {
        if (batteryRunning) {
            batteryRunning = false
            batteryMessage?.text = "Tes terhenti karena aplikasi keluar dari layar depan. Mulai ulang untuk hasil yang valid."
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        stopResources()
        super.onPause()
    }

    override fun onDestroy() {
        stopResources()
        restoreDisplay()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            screen == "summary" -> super.onBackPressed()
            gridActive -> AlertDialog.Builder(this)
                .setTitle("Akhiri tes touchscreen?")
                .setMessage("Jika ada area yang benar-benar tidak merespons, pilih Gagal. Jika ingin berhenti tanpa penilaian, pilih Lewati.")
                .setPositiveButton("Lanjutkan", null)
                .setNegativeButton("Lewati") { _, _ -> record(DiagnosticResult.SKIPPED) }
                .setNeutralButton("Gagal") { _, _ -> record(DiagnosticResult.FAILED) }
                .show()
            else -> showSummary()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (current == DiagnosticTest.VOLUME_KEYS &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            volumeFeedback?.invoke(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (current == DiagnosticTest.VOLUME_KEYS &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()

    private fun background(color: Int, radius: Int = 8): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun text(value: String, size: Float = 15f, tone: Int = ink, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = value
            textSize = size
            setTextColor(tone)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun action(label: String, primary: Boolean = false, click: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTextColor(if (primary) Color.WHITE else navy)
            backgroundTintList = ColorStateList.valueOf(if (primary) navy else surface)
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { click() }
        }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }

    private fun normalScreen(title: String, scroll: Boolean = true): LinearLayout {
        restoreDisplay()
        val root = column().apply { setBackgroundColor(Color.WHITE) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.show(WindowInsetsCompat.Type.systemBars())
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(5), dp(16), dp(5))
            setBackgroundColor(surface)
        }
        header.addView(action("← Kembali") { if (screen == "summary") finish() else showSummary() })
        header.addView(text(title, 20f, navy, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        val content = column().apply { setPadding(dp(18), dp(14), dp(18), dp(18)) }
        if (scroll) {
            root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        return content
    }

    private fun showSummary() {
        resetTest()
        screen = "summary"
        var availabilityChanged = false
        for (test in DiagnosticTest.entries) {
            if ((results[test] == null || results[test] == DiagnosticResult.NOT_RUN) && hardware.isAvailable(test) == false) {
                results[test] = DiagnosticResult.UNAVAILABLE
                resultDetails[test] = "Tidak tersedia menurut pemeriksaan perangkat."
                availabilityChanged = true
            }
        }
        if (availabilityChanged) reportStore.save(results, resultDetails)
        val content = normalScreen("Tes perangkat")
        content.addView(text("Pemeriksaan hardware sebelum registrasi", 21f, ink, true))
        content.addView(text("Opsional. Jalankan tes yang diperlukan, lalu kembali ke pendaftaran. Hasil tersimpan di perangkat dan disinkronkan ke dashboard setelah perangkat terdaftar dan terhubung.", tone = muted))
        val passed = results.values.count { it == DiagnosticResult.PASSED }
        val failed = results.values.count { it == DiagnosticResult.FAILED }
        val skipped = results.values.count { it == DiagnosticResult.SKIPPED }
        val detected = results.values.count { it == DiagnosticResult.DETECTED }
        val unavailable = results.values.count { it == DiagnosticResult.UNAVAILABLE }
        content.addView(text("Lulus $passed · Gagal $failed · Dilewati $skipped\nTerdeteksi $detected · Tidak tersedia $unavailable", 15f, navy, true).apply {
            background = background(surface)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        })
        content.addView(action("Informasi perangkat & sensor") { showInventory() })
        content.addView(text("Tes langsung", 19f, ink, true))
        for (test in DiagnosticTest.entries) {
            val result = results[test] ?: DiagnosticResult.NOT_RUN
            val row = column().apply {
                background = background(surface)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            val label = text(test.title, 16f, navy, true)
            val state = text(result.label, 13f, when (result) {
                DiagnosticResult.PASSED -> green
                DiagnosticResult.FAILED -> red
                else -> muted
            }, true)
            val header = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                addView(state, LinearLayout.LayoutParams(-2, -2))
            }
            row.addView(header)
            row.addView(text(test.description, 13f, muted))
            resultDetails[test]?.takeIf { it.isNotBlank() }?.let { row.addView(text(it, 13f, navy)) }
            row.addView(action(if (result == DiagnosticResult.NOT_RUN) "Mulai tes" else "Tes ulang") { startTest(test) })
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        content.addView(action("Selesai · kembali ke pendaftaran", primary = true) { finish() })
    }

    private fun showInventory() {
        resetTest()
        screen = "inventory"
        val content = normalScreen("Informasi hardware")
        content.addView(text("Ringkasan perangkat", 19f, ink, true))
        hardware.overview().forEach { (label, value) -> content.addView(text("$label: $value", 15f)) }
        content.addView(text("Fitur perangkat", 19f, ink, true))
        hardware.featureReports().forEach { report -> addReport(content, report) }
        content.addView(text("Sensor standar", 19f, ink, true))
        hardware.sensorReports().forEach { report -> addReport(content, report) }
        val sensors = hardware.allSensors()
        content.addView(text("Semua sensor dilaporkan Android (" + sensors.size + ")", 19f, ink, true))
        sensors.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { sensor ->
            content.addView(text(sensor.name + "\n" + sensor.vendor + " · " + sensor.stringType, 13f, muted))
        }
        content.addView(text("Tersedia menunjukkan perangkat melaporkan fitur atau sensor. Jalankan tes langsung untuk memeriksa respons.", tone = muted))
        content.addView(action("Segarkan informasi") { showInventory() })
    }

    private fun addReport(content: LinearLayout, report: FeatureReport) {
        content.addView(text(report.label + " · " + report.status(), 15f, if (report.available == true) green else muted, true))
        if (report.detail.isNotBlank()) content.addView(text(report.detail, 13f, muted))
    }

    private fun resetTest() {
        stopResources()
        restoreDisplay()
        current = null
        currentDetail = ""
        resumeAction = null
        volumeFeedback = null
        cameraResultButton = null
        cameraMessage = null
        batteryRunning = false
        batteryMessage = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun stopResources() {
        handler.removeCallbacksAndMessages(null)
        sensorListener?.let { hardware.sensorManager?.unregisterListener(it) }
        sensorListener = null
        stopTone()
        torchId?.let { id -> runCatching { hardware.cameraManager?.setTorchMode(id, false) } }
        torchId = null
        if (vibrationStarted) runCatching { hardware.vibrator()?.cancel() }
        vibrationStarted = false
    }

    private fun restoreDisplay() {
        if (gridActive) {
            gridActive = false
            WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        }
        if (!colorTestActive) return
        colorTestActive = false
        val attributes = window.attributes
        attributes.screenBrightness = brightnessBeforeTest
        window.attributes = attributes
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun record(result: DiagnosticResult) {
        current?.let {
            results[it] = result
            resultDetails[it] = currentDetail
            reportStore.save(results, resultDetails)
        }
        showSummary()
    }

    private fun testHeader(test: DiagnosticTest, scroll: Boolean = true): LinearLayout =
        normalScreen(test.title, scroll).also { it.addView(text(test.description, tone = muted)) }

    private fun resultActions(content: LinearLayout, passEnabled: Boolean = true, passResult: DiagnosticResult = DiagnosticResult.PASSED): Button {
        val pass = action(if (passResult == DiagnosticResult.DETECTED) "Catat terdeteksi" else "Lulus", primary = true) { record(passResult) }
        pass.isEnabled = passEnabled
        val row = LinearLayout(this)
        for (button in listOf(action("Lewati") { record(DiagnosticResult.SKIPPED) },
            action("Gagal") { record(DiagnosticResult.FAILED) }, pass)) {
            row.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) })
        }
        content.addView(row)
        return pass
    }

    private fun unavailable(content: LinearLayout, reason: String) {
        content.addView(text(reason, 16f, muted))
        content.addView(action("Catat tidak tersedia", primary = true) { record(DiagnosticResult.UNAVAILABLE) })
        content.addView(action("Lewati") { record(DiagnosticResult.SKIPPED) })
    }

    private fun startTest(test: DiagnosticTest) {
        resetTest()
        current = test
        screen = "test"
        when (test) {
            DiagnosticTest.DISPLAY -> displayIntro()
            DiagnosticTest.TOUCH -> touchTest()
            DiagnosticTest.MULTI_TOUCH -> multiTouchTest()
            DiagnosticTest.SPEAKER -> audioTest(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
            DiagnosticTest.EARPIECE -> audioTest(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)
            DiagnosticTest.VIBRATION -> vibrationTest()
            DiagnosticTest.FLASHLIGHT -> flashlightTest()
            DiagnosticTest.VOLUME_KEYS -> volumeTest()
            DiagnosticTest.PROXIMITY -> sensorTest(Sensor.TYPE_PROXIMITY)
            DiagnosticTest.LIGHT -> sensorTest(Sensor.TYPE_LIGHT)
            DiagnosticTest.MOTION -> sensorTest(Sensor.TYPE_ACCELEROMETER)
            DiagnosticTest.GYROSCOPE -> sensorTest(Sensor.TYPE_GYROSCOPE)
            DiagnosticTest.CHARGING -> chargingTest()
            DiagnosticTest.HEADPHONES -> headphonesTest()
            DiagnosticTest.CAMERA_BACK -> cameraTest(false)
            DiagnosticTest.CAMERA_FRONT -> cameraTest(true)
            DiagnosticTest.WIFI -> wifiTest()
            DiagnosticTest.BLUETOOTH -> bluetoothTest()
            DiagnosticTest.GPS -> gpsTest()
            DiagnosticTest.BATTERY_DRAIN -> batteryDrainTest()
        }
    }

    private fun displayIntro() {
        val content = testHeader(DiagnosticTest.DISPLAY)
        content.addView(text("Layar akan menampilkan warna putih, hitam, merah, hijau, biru, dan abu-abu satu per satu. Ketuk layar untuk ganti warna. Gunakan tombol Kembali Android untuk keluar."))
        content.addView(action("Mulai tes LCD layar penuh", primary = true) { startColors() })
        content.addView(action("Lewati") { record(DiagnosticResult.SKIPPED) })
    }

    private fun startColors() {
        val palette = intArrayOf(Color.WHITE, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE, Color.GRAY)
        var index = 0
        brightnessBeforeTest = window.attributes.screenBrightness
        colorTestActive = true
        val attributes = window.attributes
        attributes.screenBrightness = 1f
        window.attributes = attributes
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val swatch = View(this).apply {
            setBackgroundColor(palette[0])
            contentDescription = "Tes warna layar. Ketuk untuk melanjutkan."
            isFocusable = true
            setOnClickListener {
                index++
                if (index < palette.size) setBackgroundColor(palette[index])
                else {
                    restoreDisplay()
                    val content = testHeader(DiagnosticTest.DISPLAY)
                    content.addView(text("Apakah semua warna terlihat merata, tanpa piksel mati atau garis?"))
                    resultActions(content)
                }
            }
        }
        setContentView(swatch)
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun touchTest() {
        val content = testHeader(DiagnosticTest.TOUCH)
        content.addView(text("Geser jari di seluruh layar agar semua kotak berwarna hijau. Tes selesai otomatis ketika semua kotak terisi. Untuk gagal atau melewati tes, gunakan tombol Kembali Android."))
        content.addView(action("Mulai grid layar penuh", primary = true) {
            gridActive = true
            var gridComplete = false
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            val grid = DiagnosticTouchGrid(this) { count, total ->
                currentDetail = "$count dari $total kotak tersentuh"
                gridComplete = count == total && total > 0
                if (count == total && total > 0) {
                    handler.postDelayed({ if (gridActive && current == DiagnosticTest.TOUCH) record(DiagnosticResult.PASSED) }, 350)
                }
            }
            resumeAction = {
                if (gridComplete && gridActive) record(DiagnosticResult.PASSED)
            }
            val container = android.widget.FrameLayout(this)
            container.addView(grid, android.widget.FrameLayout.LayoutParams(-1, -1))
            ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
                val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
                view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
                insets
            }
            setContentView(container)
            controller.hide(WindowInsetsCompat.Type.systemBars())
            ViewCompat.requestApplyInsets(container)
        })
        content.addView(action("Lewati") { record(DiagnosticResult.SKIPPED) })
    }

    private fun multiTouchTest() {
        val content = testHeader(DiagnosticTest.MULTI_TOUCH, scroll = false)
        val counter = text("Sentuhan aktif: 0 · Maksimum: 0", 15f, navy, true)
        content.addView(counter)
        var pass: Button? = null
        val area = DiagnosticMultiTouch(this) { count, peak ->
            counter.text = "Sentuhan aktif: $count · Maksimum: $peak"
            currentDetail = "Maksimum $peak sentuhan bersamaan"
            pass?.isEnabled = peak >= 2
        }
        content.addView(area, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
        pass = resultActions(content, false)
    }

    private fun audioTest(deviceType: Int) {
        val test = checkNotNull(current)
        val content = testHeader(test)
        val device = hardware.outputDevice(deviceType)
        if (device == null) {
            unavailable(content, "Output audio ini tidak dilaporkan Android.")
            return
        }
        val message = text("Pastikan volume cukup dan dengarkan nada.")
        content.addView(message)
        var pass: Button? = null
        content.addView(action("Putar nada singkat", primary = true) {
            val played = playTone(device, test == DiagnosticTest.EARPIECE)
            pass?.isEnabled = played
            message.text = if (played) "Nada dimulai. Konfirmasi apakah terdengar dari output yang diuji." else "Nada tidak dapat diputar pada output ini."
        })
        pass = resultActions(content, false)
    }

    private fun playTone(device: AudioDeviceInfo, earpiece: Boolean): Boolean {
        stopTone()
        return runCatching {
            val rate = 24000
            val samples = ShortArray(rate) { i ->
                val time = i.toDouble() / rate
                val amplitude = minOf(1.0, time / .025, (1 - time) / .025)
                (sin(2 * PI * 660 * time) * amplitude * Short.MAX_VALUE / 4).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(if (earpiece) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2)
                .build()
            audio = track
            check(track.setPreferredDevice(device)) { "Output tidak bisa dipilih" }
            check(track.write(samples, 0, samples.size) == samples.size)
            track.play()
            handler.postDelayed({ if (audio === track) stopTone() }, 1300)
            true
        }.getOrElse { stopTone(); false }
    }

    private fun stopTone() {
        val track = audio ?: return
        audio = null
        runCatching { track.stop() }
        runCatching { track.release() }
    }

    private fun vibrationTest() {
        val content = testHeader(DiagnosticTest.VIBRATION)
        val motor = hardware.vibrator()
        if (motor == null || !motor.hasVibrator()) {
            unavailable(content, "Motor getar tidak tersedia.")
            return
        }
        val message = text("Tekan tombol untuk merasakan getaran.")
        content.addView(message)
        var pass: Button? = null
        content.addView(action("Getarkan perangkat", primary = true) {
            val success = runCatching {
                if (Build.VERSION.SDK_INT >= 26) motor.vibrate(VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE))
                else {
                    @Suppress("DEPRECATION")
                    motor.vibrate(350)
                }
                vibrationStarted = true
            }.isSuccess
            pass?.isEnabled = success
            message.text = if (success) "Apakah getaran terasa?" else "Getaran tidak dapat dimulai."
        })
        pass = resultActions(content, false)
    }

    private fun flashlightTest() {
        val content = testHeader(DiagnosticTest.FLASHLIGHT)
        val id = hardware.flashlightId()
        if (id == null) {
            unavailable(content, "Flash tidak tersedia atau tidak diekspos Android.")
            return
        }
        val message = text("Arahkan perangkat dengan aman sebelum menyalakan senter.")
        content.addView(message)
        var pass: Button? = null
        content.addView(action("Nyalakan senter 5 detik", primary = true) {
            if (torchId != null) return@action
            val success = runCatching {
                hardware.cameraManager!!.setTorchMode(id, true)
                torchId = id
                handler.postDelayed({
                    if (torchId == id) {
                        runCatching { hardware.cameraManager?.setTorchMode(id, false) }
                        torchId = null
                    }
                }, 5000)
            }.isSuccess
            pass?.isEnabled = success
            message.text = if (success) "Apakah lampu menyala?" else "Senter tidak dapat diakses. Mungkin sedang digunakan aplikasi lain."
        })
        pass = resultActions(content, false)
    }

    private fun volumeTest() {
        val content = testHeader(DiagnosticTest.VOLUME_KEYS)
        val message = text("Volume +: belum terdeteksi\nVolume -: belum terdeteksi", 18f, navy, true)
        content.addView(message)
        val pass = resultActions(content, false)
        var up = false
        var down = false
        volumeFeedback = { key ->
            if (key == KeyEvent.KEYCODE_VOLUME_UP) up = true else if (key == KeyEvent.KEYCODE_VOLUME_DOWN) down = true
            message.text = "Volume +: " + (if (up) "terdeteksi" else "belum") + "\nVolume -: " + (if (down) "terdeteksi" else "belum")
            currentDetail = message.text.toString()
            pass.isEnabled = up && down
        }
    }

    private fun sensorTest(type: Int) {
        val test = checkNotNull(current)
        val content = testHeader(test)
        val sensor = hardware.sensor(type)
        val manager = hardware.sensorManager
        if (sensor == null || manager == null) {
            unavailable(content, "Sensor tidak tersedia pada perangkat ini.")
            return
        }
        content.addView(text(sensor.name + " · " + sensor.vendor, 15f, navy, true))
        val signal = text("Menunggu pembacaan…", 18f)
        content.addView(signal)
        val pass = resultActions(content, false)
        val mins = FloatArray(3) { Float.POSITIVE_INFINITY }
        val maxs = FloatArray(3) { Float.NEGATIVE_INFINITY }
        var near = false
        var far = false
        var observed = false
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.isEmpty()) return
                for (i in 0 until minOf(3, event.values.size)) {
                    mins[i] = minOf(mins[i], event.values[i])
                    maxs[i] = maxOf(maxs[i], event.values[i])
                }
                val spans = FloatArray(3) { maxs[it] - mins[it] }
                val passNow = when (type) {
                    Sensor.TYPE_PROXIMITY -> {
                        if (event.values[0] < sensor.maximumRange) near = true else far = true
                        near && far
                    }
                    Sensor.TYPE_LIGHT -> DiagnosticSignals.lightChanged(mins[0], maxs[0])
                    Sensor.TYPE_ACCELEROMETER -> DiagnosticSignals.motionChanged(spans)
                    else -> DiagnosticSignals.rotationChanged(spans)
                }
                observed = observed || passNow
                val unit = when (type) {
                    Sensor.TYPE_LIGHT -> " lx"
                    Sensor.TYPE_PROXIMITY -> " cm"
                    Sensor.TYPE_ACCELEROMETER -> " m/s²"
                    else -> " rad/s"
                }
                signal.text = event.values.take(3).joinToString(" / ") { "%.2f".format(Locale.US, it) } + unit +
                    if (observed) "\nPerubahan terdeteksi." else "\nLakukan gerakan sesuai petunjuk."
                currentDetail = signal.text.toString()
                pass.isEnabled = observed
            }
        }
        val begin: () -> Unit = {
            if (sensorListener == null) {
                if (runCatching { manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }.getOrDefault(false)) {
                    sensorListener = listener
                } else {
                    signal.text = "Android tidak mengizinkan pembacaan sensor."
                }
            }
        }
        resumeAction = begin
        begin()
    }

    private fun periodic(update: () -> Unit) {
        val run = object : Runnable {
            override fun run() {
                update()
                if (current != null) handler.postDelayed(this, 1000)
            }
        }
        val start: () -> Unit = { handler.removeCallbacks(run); run.run() }
        resumeAction = start
        start()
    }

    private fun chargingTest() {
        val content = testHeader(DiagnosticTest.CHARGING)
        if (hardware.battery().present == false) {
            unavailable(content, "Perangkat tidak memiliki baterai.")
            return
        }
        val label = text("Memeriksa daya…", 18f, navy, true)
        content.addView(label)
        val pass = resultActions(content, false)
        periodic {
            val battery = hardware.battery()
            label.text = "Daya: " + battery.plugLabel()
            currentDetail = label.text.toString()
            pass.isEnabled = battery.present == true && (battery.plugged ?: 0) != 0
        }
    }

    private fun headphonesTest() {
        val content = testHeader(DiagnosticTest.HEADPHONES)
        val label = text("Memeriksa perangkat audio…", 18f, navy, true)
        content.addView(label)
        val pass = resultActions(content, false)
        periodic {
            val connected = hardware.headphonesConnected()
            label.text = if (connected) "Perangkat audio eksternal terdeteksi" else "Belum terdeteksi"
            currentDetail = label.text.toString()
            pass.isEnabled = connected
        }
    }

    private fun wifiTest() {
        val content = testHeader(DiagnosticTest.WIFI)
        if (!hardware.feature(PackageManager.FEATURE_WIFI)) {
            unavailable(content, "Perangkat tidak melaporkan dukungan Wi-Fi.")
            return
        }
        val label = text(hardware.wifiState(), 18f, navy, true)
        content.addView(label)
        content.addView(action("Buka pengaturan Wi-Fi") { openSettings(Settings.ACTION_WIFI_SETTINGS, label) })
        val pass = resultActions(content, false)
        periodic {
            label.text = hardware.wifiState()
            currentDetail = label.text.toString()
            pass.isEnabled = hardware.wifiConnected()
        }
    }

    private fun bluetoothTest() {
        val content = testHeader(DiagnosticTest.BLUETOOTH)
        if (!hardware.feature(PackageManager.FEATURE_BLUETOOTH)) {
            unavailable(content, "Perangkat tidak melaporkan dukungan Bluetooth.")
            return
        }
        val label = text(hardware.bluetoothState(), 18f, navy, true)
        content.addView(label)
        content.addView(action("Buka pengaturan Bluetooth") { openSettings(Settings.ACTION_BLUETOOTH_SETTINGS, label) })
        val pass = resultActions(content, false, DiagnosticResult.DETECTED)
        periodic {
            label.text = hardware.bluetoothState()
            currentDetail = label.text.toString()
            pass.isEnabled = label.text.toString() == "Aktif (radio)"
        }
    }

    private fun gpsTest() {
        val content = testHeader(DiagnosticTest.GPS)
        val report = hardware.gpsReport()
        addReport(content, report)
        if (report.available == false) {
            unavailable(content, "Perangkat tidak melaporkan dukungan GPS.")
            return
        }
        val label = text(report.detail, 15f, navy)
        content.addView(label)
        content.addView(action("Buka pengaturan lokasi") { openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS, label) })
        val detected = resultActions(content, report.available == true, DiagnosticResult.DETECTED)
        periodic {
            val updated = hardware.gpsReport()
            label.text = updated.status() + " · " + updated.detail
            currentDetail = label.text.toString()
            detected.isEnabled = updated.available == true
        }
    }

    private fun openSettings(action: String, status: TextView) {
        runCatching { startActivity(Intent(action)) }.onFailure { status.text = "Pengaturan tidak dapat dibuka pada perangkat ini." }
    }

    private fun cameraTest(front: Boolean) {
        val content = testHeader(checkNotNull(current))
        val feature = if (front) PackageManager.FEATURE_CAMERA_FRONT else PackageManager.FEATURE_CAMERA
        if (!hardware.feature(feature)) {
            unavailable(content, "Kamera ini tidak dilaporkan Android.")
            return
        }
        content.addView(text("Buka kamera sistem. Pilih kamera " + (if (front) "depan" else "belakang") + ", ambil gambar uji, lalu kembali. VendGuard tidak menyimpan foto."))
        val status = text("Belum membuka kamera.")
        content.addView(status)
        cameraMessage = status
        content.addView(action("Buka kamera", primary = true) {
            runCatching {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE), CAMERA_REQUEST)
            }.onFailure { status.text = "Aplikasi kamera tidak tersedia atau tidak dapat dibuka." }
        })
        cameraResultButton = resultActions(content, false)
    }

    @Deprecated("System camera result uses legacy Activity API to keep the shared SDK dependency-free.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != CAMERA_REQUEST) return
        if (resultCode == RESULT_OK) {
            cameraMessage?.text = "Kamera selesai mengambil gambar. Konfirmasi hasil kamera yang dipilih."
            cameraResultButton?.isEnabled = true
        } else {
            cameraMessage?.text = "Pengambilan gambar dibatalkan."
        }
    }

    private fun batteryDrainTest() {
        val content = testHeader(DiagnosticTest.BATTERY_DRAIN)
        if (hardware.battery().present == false) {
            unavailable(content, "Perangkat tidak memiliki baterai.")
            return
        }
        content.addView(text("Lepas pengisi daya. Tetap di layar ini selama 10 menit. Hasil berupa penurunan tingkat baterai, bukan diagnosis kapasitas baterai."))
        val message = text("Belum mulai.", 18f, navy, true)
        content.addView(message)
        batteryMessage = message
        content.addView(action("Mulai 10 menit", primary = true) {
            if (batteryRunning) return@action
            val initial = hardware.battery()
            if (initial.present == false) {
                message.text = "Perangkat tidak memiliki baterai. Tes tidak berlaku."
                record(DiagnosticResult.UNAVAILABLE)
                return@action
            }
            val start = initial.level
            if (start == null || initial.plugged != 0) {
                message.text = "Level baterai tidak tersedia atau pengisi daya masih terhubung."
                return@action
            }
            batteryRunning = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val initialTime = SystemClock.elapsedRealtime()
            val tick = object : Runnable {
                override fun run() {
                    if (!batteryRunning) return
                    val now = hardware.battery()
                    val elapsed = SystemClock.elapsedRealtime() - initialTime
                    val end = now.level
                    if (now.plugged != 0 || end == null) {
                        batteryRunning = false
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        message.text = "Pengukuran terhenti. Daya berubah atau level baterai tidak tersedia."
                    } else if (elapsed >= BATTERY_TEST_MS) {
                        batteryRunning = false
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        val drop = DiagnosticSignals.batteryDrop(start, end)
                        message.text = if (drop == null) "Pengukuran tidak valid." else "Hasil: $start% → $end%. Turun $drop poin persentase."
                        currentDetail = message.text.toString()
                        if (drop != null) {
                            content.addView(action("Catat hasil", primary = true) { record(DiagnosticResult.DETECTED) })
                        }
                    } else {
                        val remaining = (BATTERY_TEST_MS - elapsed + 999) / 1000
                        message.text = "%02d:%02d tersisa · baterai %d%%".format(Locale.US, remaining / 60, remaining % 60, end)
                        handler.postDelayed(this, 1000)
                    }
                }
            }
            tick.run()
        })
        content.addView(action("Lewati / hentikan") { record(DiagnosticResult.SKIPPED) })
    }
}
