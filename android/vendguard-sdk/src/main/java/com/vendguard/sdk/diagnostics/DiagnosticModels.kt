package com.vendguard.sdk.diagnostics

internal enum class DiagnosticResult(val label: String) {
    NOT_RUN("Belum dites"),
    PASSED("Lulus"),
    DETECTED("Terdeteksi"),
    FAILED("Gagal"),
    SKIPPED("Dilewati"),
    UNAVAILABLE("Tidak tersedia"),
}

internal enum class DiagnosticTest(val title: String, val description: String) {
    DISPLAY("LCD / warna layar", "Periksa piksel mati, garis, bercak dan warna tidak merata."),
    TOUCH("Touchscreen", "Sentuh seluruh kotak pada grid hingga semuanya terisi."),
    MULTI_TOUCH("Multi-touch", "Letakkan beberapa jari bersamaan dan lihat titik sentuhan."),
    SPEAKER("Speaker", "Dengarkan nada dari speaker perangkat."),
    EARPIECE("Earpiece", "Dengarkan nada dari speaker telepon jika tersedia."),
    VIBRATION("Getaran", "Rasakan getaran pendek jika motor tersedia."),
    FLASHLIGHT("Senter", "Periksa lampu flash jika tersedia."),
    VOLUME_KEYS("Tombol volume", "Tekan Volume + dan Volume -."),
    PROXIMITY("Sensor proximity", "Tutup dan buka area sensor jarak."),
    LIGHT("Sensor cahaya", "Ubah pencahayaan, misalnya tutup sensor lalu buka."),
    MOTION("Accelerometer", "Putar perangkat perlahan bila memungkinkan."),
    GYROSCOPE("Gyroscope", "Putar perangkat pada salah satu sumbu."),
    CHARGING("Pengisian daya", "Periksa apakah Android mendeteksi kabel atau pengisi daya."),
    HEADPHONES("Headphone", "Sambungkan headphone atau perangkat audio eksternal."),
    CAMERA_BACK("Kamera belakang", "Periksa kamera belakang melalui aplikasi kamera bawaan."),
    CAMERA_FRONT("Kamera depan", "Periksa kamera depan melalui aplikasi kamera bawaan."),
    WIFI("Wi-Fi", "Periksa ketersediaan dan keadaan radio Wi-Fi."),
    BLUETOOTH("Bluetooth", "Periksa ketersediaan dan keadaan radio Bluetooth."),
    GPS("GPS / lokasi", "Deteksi dukungan GPS dan status provider, tanpa mengambil koordinat."),
    BATTERY_DRAIN("Baterai 10 menit", "Uji penurunan persentase baterai saat layar menyala."),
}

internal class TouchCoverage(val columns: Int, val rows: Int) {
    init {
        require(columns > 0 && rows > 0)
    }
    private val cells = BooleanArray(columns * rows)
    var count = 0
        private set
    val total get() = cells.size
    val complete get() = count == total

    fun mark(x: Float, y: Float, width: Float, height: Float) {
        if (width <= 0 || height <= 0 || !x.isFinite() || !y.isFinite() ||
            x < 0 || x >= width || y < 0 || y >= height) return
        val col = (x / width * columns).toInt().coerceIn(0, columns - 1)
        val row = (y / height * rows).toInt().coerceIn(0, rows - 1)
        val index = row * columns + col
        if (!cells[index]) {
            cells[index] = true
            count++
        }
    }

    fun isMarked(column: Int, row: Int): Boolean = cells[row * columns + column]
}

internal object DiagnosticSignals {
    fun lightChanged(min: Float, max: Float): Boolean =
        min.isFinite() && max.isFinite() && max >= min && max - min >= 10f

    fun motionChanged(spans: FloatArray): Boolean =
        spans.take(3).count { it.isFinite() && it >= 8f } >= 2

    fun rotationChanged(spans: FloatArray): Boolean =
        spans.take(3).any { it.isFinite() && it >= 0.8f }

    fun batteryDrop(start: Int, end: Int): Int? =
        if (start in 0..100 && end in 0..start) start - end else null
}
