package com.example.cometalert

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Rotary HF/VHF/UHF/FM/RF selector. Selection changes the UI tuning range only. */
class BandDialView(
    context: Context,
    initialBand: String = "RF",
    private val onBandSelected: (String) -> Unit
) : View(context) {
    private val bands = listOf("AM", "FM", "RF", "UHF", "VHF", "HF", "PoE", "DOC")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var selectedIndex = bands.indexOf(initialBand).takeIf { it >= 0 } ?: 4

    init {
        contentDescription = "Rotary band selector. Current band " + bands[selectedIndex]
        isClickable = true
    }

    fun setSelectedBand(band: String) {
        val index = bands.indexOf(band)
        if (index >= 0 && index != selectedIndex) {
            selectedIndex = index
            contentDescription = "Rotary band selector. Current band " + bands[selectedIndex]
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f + 8f
        val radius = min(width * 0.30f, height * 0.30f).coerceAtLeast(34f)
        canvas.drawColor(0xFF081A30.toInt())
        paint.style = Paint.Style.FILL
        paint.color = 0xFF102A4C.toInt()
        canvas.drawCircle(cx, cy, radius * 0.82f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = 0xFF1E5B83.toInt()
        canvas.drawCircle(cx, cy, radius * 0.82f, paint)

        bands.forEachIndexed { index, band ->
            val angle = Math.toRadians((-135.0 + index * (270.0 / bands.lastIndex)) - 90.0)
            val x = cx + cos(angle).toFloat() * radius * 1.13f
            val y = cy + sin(angle).toFloat() * radius * 1.13f
            paint.style = Paint.Style.FILL
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = if (index == selectedIndex) 16f else 13f
            paint.color = if (index == selectedIndex) 0xFF67E8F9.toInt() else 0xFF94A3B8.toInt()
            canvas.drawText(band, x, y + 5f, paint)
            paint.color = if (index == selectedIndex) 0xFF67E8F9.toInt() else 0xFF315B78.toInt()
            canvas.drawCircle(cx + cos(angle).toFloat() * radius * 0.70f,
                cy + sin(angle).toFloat() * radius * 0.70f,
                if (index == selectedIndex) 6f else 4f, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = 0xFF0B2742.toInt()
        canvas.drawCircle(cx, cy, radius * 0.48f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xFF38BDF8.toInt()
        canvas.drawCircle(cx, cy, radius * 0.48f, paint)
        val pointerAngle = Math.toRadians((-135.0 + selectedIndex * (270.0 / bands.lastIndex)) - 90.0)
        paint.strokeWidth = 5f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF67E8F9.toInt()
        canvas.drawLine(cx, cy, cx + cos(pointerAngle).toFloat() * radius * 0.58f,
            cy + sin(pointerAngle).toFloat() * radius * 0.58f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFE0F2FE.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 18f
        canvas.drawText(bands[selectedIndex], cx, cy + 6f, paint)
        paint.textSize = 9f
        paint.color = 0xFF7DD3FC.toInt()
        canvas.drawText("TURN • CLICK SELECT", cx, height - 7f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val cx = width / 2f
                val cy = height / 2f + 8f
                val degrees = Math.toDegrees(atan2((event.y - cy).toDouble(), (event.x - cx).toDouble()))
                var relative = degrees + 90.0
                while (relative > 180.0) relative -= 360.0
                while (relative < -180.0) relative += 360.0
                val detent = (((relative + 135.0) / (270.0 / bands.lastIndex)).toInt()).coerceIn(0, bands.lastIndex)
                if (detent != selectedIndex) {
                    selectedIndex = detent
                    contentDescription = "Rotary band selector. Current band " + bands[selectedIndex]
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> { onBandSelected(bands[selectedIndex]); performClick(); return true }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        return true
    }
}
