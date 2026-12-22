package com.vendguard.sdk.diagnostics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

internal class DiagnosticTouchGrid(
    context: Context,
    private val onProgress: (Int, Int) -> Unit,
) : View(context) {
    private var coverage = TouchCoverage(6, 10)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var completed = false

    init {
        contentDescription = "Grid tes touchscreen. Geser jari ke semua kotak."
        isFocusable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val cellPixels = 44f * resources.displayMetrics.density
        coverage = TouchCoverage((w / cellPixels).roundToInt().coerceAtLeast(4),
            (h / cellPixels).roundToInt().coerceAtLeast(6))
        completed = false
        onProgress(0, coverage.total)
    }

    override fun onDraw(canvas: Canvas) {
        val cellWidth = width.toFloat() / coverage.columns
        val cellHeight = height.toFloat() / coverage.rows
        for (row in 0 until coverage.rows) {
            for (col in 0 until coverage.columns) {
                paint.color = if (coverage.isMarked(col, row)) Color.rgb(160, 221, 191) else Color.WHITE
                paint.style = Paint.Style.FILL
                canvas.drawRect(col * cellWidth, row * cellHeight, (col + 1) * cellWidth, (row + 1) * cellHeight, paint)
                paint.color = Color.rgb(177, 190, 218)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1f
                canvas.drawRect(col * cellWidth, row * cellHeight, (col + 1) * cellWidth, (row + 1) * cellHeight, paint)
            }
        }
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(16, 21, 121)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 16f * resources.displayMetrics.density
        val label = coverage.count.toString() + " / " + coverage.total + " kotak"
        val y = height / 2f
        val halfWidth = paint.measureText(label) / 2f + 16 * resources.displayMetrics.density
        canvas.drawRoundRect(width / 2f - halfWidth, y - paint.textSize, width / 2f + halfWidth,
            y + paint.textSize, 8f, 8f, paint)
        paint.color = Color.WHITE
        canvas.drawText(label, width / 2f, y + paint.textSize / 3, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (completed || event.actionMasked == MotionEvent.ACTION_CANCEL) return true
        parent?.requestDisallowInterceptTouchEvent(true)
        for (index in 0 until event.pointerCount) {
            for (history in 0 until event.historySize) {
                coverage.mark(event.getHistoricalX(index, history), event.getHistoricalY(index, history), width.toFloat(), height.toFloat())
            }
            coverage.mark(event.getX(index), event.getY(index), width.toFloat(), height.toFloat())
        }
        invalidate()
        completed = coverage.complete
        onProgress(coverage.count, coverage.total)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean = super.performClick().let { true }
}

internal class DiagnosticMultiTouch(
    context: Context,
    private val onCount: (current: Int, peak: Int) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val points = linkedMapOf<Int, PointF>()
    private val palette = intArrayOf(Color.rgb(16, 21, 121), Color.rgb(0, 130, 117), Color.rgb(224, 112, 34), Color.rgb(173, 44, 96))
    private var peak = 0

    init {
        contentDescription = "Area multi-touch. Sentuh dengan dua jari atau lebih."
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(239, 241, 251))
        for ((id, point) in points) {
            val color = palette[Math.floorMod(id, palette.size)]
            paint.color = color
            paint.style = Paint.Style.FILL
            val radius = 22f * resources.displayMetrics.density
            canvas.drawCircle(point.x, point.y, radius, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = 13f * resources.displayMetrics.scaledDensity
            canvas.drawText((id + 1).toString(), point.x, point.y + paint.textSize / 3, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        points.clear()
        if (event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL) {
            for (index in 0 until event.pointerCount) {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == index) continue
                points[event.getPointerId(index)] = PointF(event.getX(index), event.getY(index))
            }
        }
        peak = max(peak, points.size)
        onCount(points.size, peak)
        invalidate()
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean = super.performClick().let { true }
}
