package com.velocimetro.gps

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Velocímetro circular dibujado a mano: arco con degradé, marcas, números y punto luminoso. */
class GaugeView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density

    private var mph = false
    private var maxValue = 240f
    private var shown = 0f
    private var unit = "km/h"
    private var anim: ValueAnimator? = null

    var accent: Int = Palette.CYAN
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** Si es true, el número grande se pinta en rojo (límite superado). */
    var alert: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var cx = 0f
    private var cy = 0f
    private var arcR = 0f
    private val rect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Palette.TRACK
    }
    private val progPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_DIM
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 11f * d
    }
    private val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.1f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    /** Cambia entre km/h (0-240) y mph (0-160). */
    fun configure(useMph: Boolean) {
        if (useMph == mph) return
        anim?.cancel()
        shown *= if (useMph) 0.621371f else 1.609344f
        mph = useMph
        maxValue = if (mph) 160f else 240f
        unit = if (mph) "mph" else "km/h"
        invalidate()
    }

    fun setValue(target: Float, animate: Boolean = true) {
        val t = target.coerceIn(0f, maxValue)
        anim?.cancel()
        if (!animate || abs(t - shown) < 0.05f) {
            shown = t
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(shown, t).apply {
            duration = 650L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.9f).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val big = min(w, h) / 2f - 10f * d
        arcR = big - 8f * d
        trackPaint.strokeWidth = 14f * d
        progPaint.strokeWidth = 14f * d

        val shader = SweepGradient(
            cx, cy,
            intArrayOf(Palette.CYAN, Palette.GREEN, Palette.AMBER, Palette.RED, Palette.RED),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        )
        val m = Matrix()
        m.setRotate(135f, cx, cy)
        shader.setLocalMatrix(m)
        progPaint.shader = shader

        rect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
    }

    override fun onDraw(canvas: Canvas) {
        if (arcR <= 0f) return
        val frac = (shown / maxValue).coerceIn(0f, 1f)

        canvas.drawArc(rect, 135f, 270f, false, trackPaint)
        if (frac > 0.002f) canvas.drawArc(rect, 135f, 270f * frac, false, progPaint)

        drawTicks(canvas)
        drawCenter(canvas)
        drawDot(canvas, frac)
    }

    private fun drawTicks(canvas: Canvas) {
        val major = 20
        val labelEvery = if (mph) 1 else 2
        val tickOuter = arcR - 14f * d
        val max = maxValue.toInt()
        var v = 0
        while (v <= max) {
            val f = v / maxValue
            val ang = Math.toRadians((135f + 270f * f).toDouble())
            val c = cos(ang).toFloat()
            val s = sin(ang).toFloat()
            val isMajor = v % major == 0
            val len = if (isMajor) 10f * d else 5f * d

            tickPaint.color = if (v <= shown) Palette.TICK_ON else Palette.TICK_OFF
            tickPaint.strokeWidth = if (isMajor) 2.2f * d else 1.4f * d
            canvas.drawLine(
                cx + c * tickOuter, cy + s * tickOuter,
                cx + c * (tickOuter - len), cy + s * (tickOuter - len),
                tickPaint
            )

            if (isMajor && (v / major) % labelEvery == 0) {
                val lr = tickOuter - 26f * d
                val ty = cy + s * lr - (labelPaint.ascent() + labelPaint.descent()) / 2f
                canvas.drawText(v.toString(), cx + c * lr, ty, labelPaint)
            }
            v += 10
        }
    }

    private fun drawCenter(canvas: Canvas) {
        val text = shown.roundToInt().toString()
        bigPaint.textSize = arcR * (if (text.length >= 3) 0.62f else 0.78f)
        bigPaint.color = if (alert) Palette.RED else Palette.TEXT
        val numY = cy - (bigPaint.ascent() + bigPaint.descent()) / 2f - arcR * 0.06f
        canvas.drawText(text, cx, numY, bigPaint)

        unitPaint.color = accent
        unitPaint.textSize = arcR * 0.17f
        canvas.drawText(unit, cx, cy + arcR * 0.44f, unitPaint)
    }

    private fun drawDot(canvas: Canvas, frac: Float) {
        val a = Math.toRadians((135f + 270f * frac).toDouble())
        val px = cx + cos(a).toFloat() * arcR
        val py = cy + sin(a).toFloat() * arcR
        glowPaint.color = (accent and 0x00FFFFFF) or (0x4D shl 24)
        canvas.drawCircle(px, py, 15f * d, glowPaint)
        canvas.drawCircle(px, py, 7.5f * d, dotPaint)
    }
}
