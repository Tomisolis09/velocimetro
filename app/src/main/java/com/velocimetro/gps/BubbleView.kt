package com.velocimetro.gps

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/** Burbuja flotante: círculo oscuro con anillo de color y la velocidad actual. */
class BubbleView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density

    private var speedText = "--"
    private var unitText = "km/h"
    private var accent = Palette.CYAN
    private var fraction = 0f
    private val rect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Palette.BUBBLE_BG
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4f * d
        color = 0x33FFFFFF
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4f * d
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_DIM
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun update(speed: String, unit: String, accentColor: Int, fraction: Float) {
        speedText = speed
        unitText = unit
        accent = accentColor
        this.fraction = fraction.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val cx = w / 2f
        val cy = height / 2f
        val r = w / 2f - 2f * d

        canvas.drawCircle(cx, cy, r, bgPaint)

        val inset = ringPaint.strokeWidth
        rect.set(cx - r + inset, cy - r + inset, cx + r - inset, cy + r - inset)
        canvas.drawArc(rect, 135f, 270f, false, trackPaint)
        ringPaint.color = accent
        if (fraction > 0.002f) canvas.drawArc(rect, 135f, 270f * fraction, false, ringPaint)

        speedPaint.textSize = r * (if (speedText.length >= 3) 0.62f else 0.8f)
        val speedY = cy - (speedPaint.ascent() + speedPaint.descent()) / 2f - r * 0.08f
        canvas.drawText(speedText, cx, speedY, speedPaint)

        unitPaint.textSize = r * 0.27f
        canvas.drawText(unitText, cx, cy + r * 0.56f, unitPaint)
    }
}
