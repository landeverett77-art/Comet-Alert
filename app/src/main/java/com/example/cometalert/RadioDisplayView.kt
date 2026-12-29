package com.example.cometalert

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/** Shared radio-style readout for every receiver input; signal bars stay unknown until telemetry arrives. */
class RadioDisplayView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var frequency = "145.500"
    private var mode = "FM"
    private var band = "VHF"
    private var input = "RX"
    private var signalLevel: Int? = null
    private var channelLabel: String? = null

    fun setReadout(frequencyMhz: String, modulation: String, selectedBand: String,
                   receiverLabel: String = "RX", signal: Int? = null, channel: String? = null) {
        frequency = frequencyMhz
        mode = modulation
        band = selectedBand
        input = receiverLabel
        signalLevel = signal?.coerceIn(0, 5)
        channelLabel = channel
        contentDescription = "$frequency MHz, $mode, $band, $input" + (channel?.let { ", $it" } ?: "")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = 0xFF02050A.toInt()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xFF354354.toInt()
        canvas.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 12f, 12f, paint)

        paint.style = Paint.Style.FILL
        paint.typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
        paint.textAlign = Paint.Align.LEFT
        paint.color = 0xFFFFB52E.toInt()
        paint.textSize = min(h * 0.48f, w * 0.105f)
        canvas.drawText(frequency, 18f, h * 0.60f, paint)

        paint.textAlign = Paint.Align.LEFT
        paint.textSize = h * 0.20f
        canvas.drawText("MHz", 20f, h * 0.84f, paint)
        channelLabel?.let {
            paint.textSize = h * 0.16f
            canvas.drawText(it, w * 0.34f, h * 0.84f, paint)
        }
        paint.textSize = h * 0.25f
        canvas.drawText(mode, w * 0.69f, h * 0.34f, paint)
        canvas.drawText(band, w * 0.69f, h * 0.62f, paint)
        paint.textSize = h * 0.18f
        canvas.drawText(input, w * 0.69f, h * 0.84f, paint)

        val bars = signalLevel
        // Keep the SIGNAL label directly above its five-level meter.
        val meterCenterX = w * 0.88f
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = h * 0.13f
        paint.color = 0xFFFFD58A.toInt()
        canvas.drawText(if (bars == null) "SIGNAL --" else "SIGNAL $bars/5",
            meterCenterX, h * 0.35f, paint)

        val barWidth = 7f
        val barGap = 4f
        val totalWidth = barWidth * 5f + barGap * 4f
        val startX = meterCenterX - totalWidth / 2f
        val baseY = h * 0.82f
        for (i in 0 until 5) {
            val barHeight = h * (0.09f + i * 0.045f)
            paint.color = if (bars != null && i < bars) 0xFFFFB52E.toInt() else 0xFF4A4030.toInt()
            val left = startX + i * (barWidth + barGap)
            canvas.drawRoundRect(RectF(left, baseY - barHeight,
                left + barWidth, baseY), 2f, 2f, paint)
        }
    }
}
