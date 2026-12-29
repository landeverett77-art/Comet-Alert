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

/** Continuous rotary frequency control. Fine tuning is performed by small movements of this dial. */
class FrequencyDialView(
    context: Context,
    initialProgress: Int = 4000,
    initiallyLocked: Boolean = false,
    private val onFrequencyChanged: (Int) -> Unit
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var progress = initialProgress.coerceIn(0, 10000)
    private var tracking = false
    private var movedDuringGesture = false
    private var lastAngle = 0.0
    private var accumulatedDegrees = 0.0
    private var locked = initiallyLocked

    init {
        isClickable = true
        contentDescription = if (locked) "Tuning locked on the AM emergency preset. Click to unlock." else "Rotary tuning knob. Turn to tune; click to lock."
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width * 0.36f, height * 0.36f).coerceAtLeast(30f)
        canvas.drawColor(0xFF081A30.toInt())
        paint.style = Paint.Style.FILL
        paint.color = 0xFF152D49.toInt()
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = 0xFF365B78.toInt()
        canvas.drawCircle(cx, cy, radius, paint)
        for (i in 0..20) {
            val angle = Math.toRadians(-225.0 + i * 270.0 / 20.0)
            val inner = radius * if (i % 5 == 0) 0.78f else 0.84f
            val outer = radius * 0.94f
            paint.strokeWidth = if (i % 5 == 0) 3f else 1.5f
            paint.color = 0xFF8AB8D4.toInt()
            canvas.drawLine(cx + cos(angle).toFloat() * inner, cy + sin(angle).toFloat() * inner,
                cx + cos(angle).toFloat() * outer, cy + sin(angle).toFloat() * outer, paint)
        }
        val angle = Math.toRadians(-225.0 + (progress / 10000.0) * 270.0)
        paint.strokeWidth = 5f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF67E8F9.toInt()
        canvas.drawLine(cx, cy, cx + cos(angle).toFloat() * radius * 0.72f,
            cy + sin(angle).toFloat() * radius * 0.72f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0A1B2E.toInt()
        canvas.drawCircle(cx, cy, radius * 0.17f, paint)
        paint.color = 0xFFE0F2FE.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 11f
        canvas.drawText(if (locked) "LOCK" else "TUNE", cx, cy + radius + 18f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val cx = width / 2f
        val cy = height / 2f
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
                if (!tracking || locked) return true
                val dx = event.x - cx
                val dy = event.y - cy
                if (kotlin.math.hypot(dx.toDouble(), dy.toDouble()) < 10.0) return true
                val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                var delta = angle - lastAngle
                while (delta > 180.0) delta -= 360.0
                while (delta < -180.0) delta += 360.0
                lastAngle = angle
                accumulatedDegrees += delta
                // 100 tactile steps per revolution; each step advances the tuning scale by 100/10000.
                val detentDegrees = 3.6
                while (accumulatedDegrees >= detentDegrees) {
                    stepFrequency(1)
                    accumulatedDegrees -= detentDegrees
                    movedDuringGesture = true
                }
                while (accumulatedDegrees <= -detentDegrees) {
                    stepFrequency(-1)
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

    private fun stepFrequency(direction: Int) {
        val next = (progress + direction * 100).coerceIn(0, 10000)
        if (next == progress) return
        progress = next
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        onFrequencyChanged(progress)
        invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        locked = !locked
        contentDescription = if (locked) "Tuning locked. Click to unlock." else "Rotary tuning knob. Turn to tune; click to lock."
        performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        invalidate()
        return true
    }

    fun setProgress(value: Int) {
        progress = value.coerceIn(0, 10000)
        invalidate()
    }

    fun setLocked(value: Boolean) {
        locked = value
        contentDescription = if (locked) "Tuning locked. Click to unlock." else "Rotary tuning knob. Turn to tune; click to lock."
        invalidate()
    }
}
