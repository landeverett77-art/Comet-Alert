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

/** Rotary radio-band selector. Selection changes the displayed band profile. */
class BandDialView(
    context: Context,
    initialBand: String = "RF",
    private val onBandSelected: (String) -> Unit
) : View(context) {
    private val bands = listOf("AM", "FM", "RF", "UHF", "VHF", "HF")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var selectedIndex = bands.indexOf(initialBand).takeIf { it >= 0 } ?: 4
    private var tracking = false
    private var movedDuringGesture = false
    private var lastAngle = 0.0
    private var accumulatedDegrees = 0.0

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
        val radius = min(width * 0.34f, height * 0.34f).coerceAtLeast(42f)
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
            paint.textSize = if (index == selectedIndex) 18f else 15f
            paint.color = if (index == selectedIndex) 0xFF67E8F9.toInt() else 0xFF94A3B8.toInt()
            canvas.drawText(band, x, y + 5f, paint)
            paint.color = if (index == selectedIndex) 0xFF67E8F9.toInt() else 0xFF315B78.toInt()
            canvas.drawCircle(cx + cos(angle).toFloat() * radius * 0.70f,
                cy + sin(angle).toFloat() * radius * 0.70f,
                if (index == selectedIndex) 7f else 5f, paint)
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
        canvas.drawText("ROTATE • PRESS", cx, height - 7f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f + 8f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                movedDuringGesture = false
                accumulatedDegrees = 0.0
                lastAngle = Math.toDegrees(atan2((event.y - cy).toDouble(), (event.x - cx).toDouble()))
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return true
                val dx = event.x - cx
                val dy = event.y - cy
                // Accept contact anywhere on the knob face; ignore the near-centre dead zone
                // where angular direction is undefined.
                if (kotlin.math.hypot(dx.toDouble(), dy.toDouble()) < 10.0) return true
                val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                var delta = angle - lastAngle
                while (delta > 180.0) delta -= 360.0
                while (delta < -180.0) delta += 360.0
                lastAngle = angle
                accumulatedDegrees += delta
                val detentDegrees = 60.0
                while (accumulatedDegrees >= detentDegrees) {
                    stepBand(1)
                    accumulatedDegrees -= detentDegrees
                    movedDuringGesture = true
                }
                while (accumulatedDegrees <= -detentDegrees) {
                    stepBand(-1)
                    accumulatedDegrees += detentDegrees
                    movedDuringGesture = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                tracking = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!movedDuringGesture) performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    private fun stepBand(direction: Int) {
        selectedIndex = (selectedIndex + direction + bands.size) % bands.size
        contentDescription = "Rotary band selector. Current band " + bands[selectedIndex]
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        onBandSelected(bands[selectedIndex])
        invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        return true
    }
}
