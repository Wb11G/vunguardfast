package com.vendguard.sdk.maintenance

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.CountDownTimer
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class VendGuardMaintenanceActivity : Activity() {
    private var timer: CountDownTimer? = null
    private var deadline: Long = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val timeout = intent.getIntExtra(EXTRA_TIMEOUT, 60).coerceIn(15, 300)
        deadline = savedInstanceState?.getLong("deadline")
            ?: (SystemClock.elapsedRealtime() + timeout * 1_000L)
        val countdown = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.DKGRAY)
            gravity = Gravity.CENTER
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.rgb(245, 247, 251))
            addView(TextView(context).apply {
                text = "Mode pemeliharaan"
                textSize = 30f
                setTextColor(Color.rgb(20, 107, 94))
                gravity = Gravity.CENTER
            }, matchWrap())
            addView(TextView(context).apply {
                text = intent.getStringExtra(EXTRA_MESSAGE) ?: "Operator sedang memeriksa aplikasi kiosk."
                textSize = 20f
                setTextColor(Color.BLACK)
                gravity = Gravity.CENTER
                setPadding(0, 32, 0, 32)
            }, matchWrap())
            addView(countdown, matchWrap())
            addView(Button(context).apply {
                text = "Tutup pemeliharaan"
                setOnClickListener { finish() }
            }, matchWrap())
        }
        setContentView(layout)
        timer = object : CountDownTimer(deadline - SystemClock.elapsedRealtime(), 1_000) {
            override fun onTick(remaining: Long) {
                countdown.text = "Layar ditutup otomatis dalam ${(remaining / 1_000) + 1} detik"
            }
            override fun onFinish() = finish()
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("deadline", deadline)
    }

    override fun onResume() {
        super.onResume()
        VendGuardMaintenanceScreen.visibleActivity = this
    }

    override fun onPause() {
        if (VendGuardMaintenanceScreen.visibleActivity === this) {
            VendGuardMaintenanceScreen.visibleActivity = null
        }
        super.onPause()
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { setMargins(0, 12, 0, 12) }

    companion object {
        internal const val EXTRA_MESSAGE = "vendguard.message"
        internal const val EXTRA_TIMEOUT = "vendguard.timeout"
    }
}

