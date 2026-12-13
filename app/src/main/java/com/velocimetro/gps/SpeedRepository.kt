package com.velocimetro.gps

import android.content.Context
import android.content.SharedPreferences
import android.location.Location
import android.os.SystemClock
import java.util.Locale

/**
 * Estado compartido entre el servicio (que recibe el GPS) y la interfaz
 * (pantalla principal y burbuja). Todo se usa desde el hilo principal.
 */
object SpeedRepository {

    interface Listener {
        fun onSpeedUpdate()
    }

    private const val PREFS = "velocimetro"
    private const val KEY_MPH = "use_mph"
    private const val KEY_LIMIT = "limit_kmh"
    private const val KEY_HUD = "hud_mode"
    private const val KEY_BX = "bubble_x"
    private const val KEY_BY = "bubble_y"
    private const val MIN_MOVING_MS = 0.6f       // ~2 km/h: por debajo se considera detenido
    private const val MAX_VALID_MS = 140f        // ~500 km/h: valores mayores son ruido
    private const val GOOD_ACCURACY_M = 35f
    private const val MAX_GAP_MS = 10_000L
    private const val FIX_TIMEOUT_MS = 6_000L

    private val listeners = ArrayList<Listener>()
    private var prefs: SharedPreferences? = null
    private var mph = false
    private var appContext: Context? = null
    private var wasOver = false

    /** Límite de velocidad en km/h; 0 = alerta apagada. */
    var speedLimitKmh = 0
        private set
    var hudMode = false
        private set

    private var lastLoc: Location? = null
    private var lastGood = false

    var speedMs = 0f
        private set
    var maxSpeedMs = 0f
        private set
    var distanceM = 0.0
        private set
    var movingMs = 0L
        private set
    var accuracyM = Float.NaN
        private set
    var altitudeM = Double.NaN
        private set

    var hasFix = false
        private set
    var gpsEnabled = true
        private set
    var lastFixElapsed = 0L
        private set

    var tracking = false
    var bubbleEnabled = false
    var appInForeground = false

    val useMph: Boolean
        get() = mph

    fun init(context: Context) {
        if (prefs == null) {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            appContext = context.applicationContext
            mph = p.getBoolean(KEY_MPH, false)
            speedLimitKmh = p.getInt(KEY_LIMIT, 0)
            hudMode = p.getBoolean(KEY_HUD, false)
        }
    }

    fun setHud(value: Boolean) {
        hudMode = value
        prefs?.edit()?.putBoolean(KEY_HUD, value)?.apply()
        notifyChanged()
    }

    /** Sube o baja el límite de a 10 km/h. Por debajo de 20 se apaga. */
    fun stepLimit(delta: Int) {
        var v = speedLimitKmh
        v = if (v == 0) {
            if (delta > 0) 50 else 0
        } else {
            v + delta * 10
        }
        if (v < 20) v = 0
        if (v > 200) v = 200
        speedLimitKmh = v
        prefs?.edit()?.putInt(KEY_LIMIT, v)?.apply()
        wasOver = false
        notifyChanged()
    }

    val overLimit: Boolean
        get() = speedLimitKmh > 0 && speedMs * 3.6f > speedLimitKmh

    fun savedBubbleX(): Int = prefs?.getInt(KEY_BX, -1) ?: -1

    fun savedBubbleY(): Int = prefs?.getInt(KEY_BY, -1) ?: -1

    fun saveBubble(x: Int, y: Int) {
        prefs?.edit()?.putInt(KEY_BX, x)?.putInt(KEY_BY, y)?.apply()
    }

    private fun vibrateOnce() {
        val c = appContext ?: return
        try {
            val vib = c.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
            vib.vibrate(
                android.os.VibrationEffect.createOneShot(350L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } catch (e: Exception) {
            // Sin vibrador o sin permiso: la alerta visual basta.
        }
    }

    fun setMph(value: Boolean) {
        if (mph == value) return
        mph = value
        prefs?.edit()?.putBoolean(KEY_MPH, value)?.apply()
        notifyChanged()
    }

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun notifyChanged() {
        for (l in ArrayList(listeners)) l.onSpeedUpdate()
    }

    fun onLocation(loc: Location) {
        val now = SystemClock.elapsedRealtime()
        hasFix = true
        lastFixElapsed = now
        accuracyM = if (loc.hasAccuracy()) loc.accuracy else Float.NaN
        altitudeM = if (loc.hasAltitude()) loc.altitude else Double.NaN

        val good = loc.hasAccuracy() && loc.accuracy <= GOOD_ACCURACY_M
        val prev = lastLoc
        val dtMs = if (prev != null) {
            (loc.elapsedRealtimeNanos - prev.elapsedRealtimeNanos) / 1_000_000L
        } else {
            0L
        }

        var v = when {
            loc.hasSpeed() -> loc.speed
            prev != null && dtMs > 0L -> prev.distanceTo(loc) / (dtMs / 1000f)
            else -> 0f
        }
        if (v > MAX_VALID_MS) v = 0f
        if (v < MIN_MOVING_MS) v = 0f
        speedMs = v

        if (prev != null && good && lastGood && v > 0f && dtMs in 1L..MAX_GAP_MS) {
            distanceM += v * (dtMs / 1000.0)
            movingMs += dtMs
        }
        if (good && v > maxSpeedMs) maxSpeedMs = v

        lastLoc = loc
        lastGood = good

        val over = overLimit
        if (over && !wasOver) vibrateOnce()
        wasOver = over

        notifyChanged()
    }

    /** Si el GPS deja de enviar posiciones, mostramos 0 y "buscando señal". */
    fun onFixTimeout() {
        if (hasFix && SystemClock.elapsedRealtime() - lastFixElapsed > FIX_TIMEOUT_MS) {
            hasFix = false
            speedMs = 0f
            lastGood = false
            wasOver = false
            notifyChanged()
        }
    }

    fun setGpsEnabled(enabled: Boolean) {
        gpsEnabled = enabled
        if (!enabled) {
            hasFix = false
            speedMs = 0f
            lastGood = false
        }
        notifyChanged()
    }

    fun reset() {
        maxSpeedMs = 0f
        distanceM = 0.0
        movingMs = 0L
        lastLoc = null
        lastGood = false
        notifyChanged()
    }

    fun onTrackingStopped() {
        wasOver = false
        tracking = false
        bubbleEnabled = false
        hasFix = false
        speedMs = 0f
        lastLoc = null
        lastGood = false
        notifyChanged()
    }

    // ---- Conversión de unidades y formato ----

    val unitLabel: String
        get() = if (mph) "mph" else "km/h"

    val distanceUnit: String
        get() = if (mph) "mi" else "km"

    val lengthUnit: String
        get() = if (mph) "ft" else "m"

    fun toUnit(ms: Float): Float = ms * (if (mph) 2.236936f else 3.6f)

    fun toLength(meters: Double): Double = if (mph) meters * 3.28084 else meters

    fun distanceInUnit(): Double = if (mph) distanceM / 1609.344 else distanceM / 1000.0

    val avgMs: Float
        get() = if (movingMs > 0L) (distanceM / (movingMs / 1000.0)).toFloat() else 0f

    /** Color según la velocidad (siempre medida en km/h). */
    fun zoneColor(): Int {
        if (overLimit) return Palette.RED
        val kmh = speedMs * 3.6f
        return when {
            kmh < 2f -> Palette.CYAN
            kmh < 60f -> Palette.GREEN
            kmh < 100f -> Palette.AMBER
            else -> Palette.RED
        }
    }

    fun formatTime(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
    }
}
