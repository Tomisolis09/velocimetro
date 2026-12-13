package com.velocimetro.gps

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity(), SpeedRepository.Listener {

    companion object {
        private const val REQ_PERMS = 10
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var gauge: GaugeView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var chipKmh: TextView
    private lateinit var chipMph: TextView
    private lateinit var vMax: TextView
    private lateinit var vAvg: TextView
    private lateinit var vDist: TextView
    private lateinit var vTime: TextView
    private lateinit var vAlt: TextView
    private lateinit var vAcc: TextView
    private lateinit var btnStart: TextView
    private lateinit var btnBubble: TextView
    private lateinit var btnHud: TextView
    private lateinit var vLimit: TextView

    private var startStyle = -1
    private var bubbleStyle = -1
    private var hudStyle = -1

    private var pendingAfterPermission: (() -> Unit)? = null
    private var pendingBubble = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SpeedRepository.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
        if (savedInstanceState == null && !SpeedRepository.tracking) {
            startTracking()
        }
    }

    override fun onResume() {
        super.onResume()
        SpeedRepository.addListener(this)
        SpeedRepository.appInForeground = true
        SpeedRepository.notifyChanged()
        if (pendingBubble && Settings.canDrawOverlays(this)) {
            pendingBubble = false
            toggleBubble()
        }
        render()
    }

    override fun onPause() {
        SpeedRepository.removeListener(this)
        SpeedRepository.appInForeground = false
        SpeedRepository.notifyChanged()
        super.onPause()
    }

    override fun onSpeedUpdate() {
        render()
    }

    // ------------------------------------------------------------------ Acciones

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissions(then: () -> Unit) {
        if (hasLocationPermission()) {
            then()
            return
        }
        pendingAfterPermission = then
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(perms.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        val action = pendingAfterPermission
        pendingAfterPermission = null
        if (hasLocationPermission()) {
            action?.invoke()
        } else {
            Toast.makeText(
                this,
                "Necesito el permiso de ubicación precisa para medir la velocidad",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startTracking() {
        ensurePermissions {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) showGpsDialog()
            startForegroundService(
                Intent(this, SpeedService::class.java).setAction(SpeedService.ACTION_START)
            )
        }
    }

    private fun stopTracking() {
        stopService(Intent(this, SpeedService::class.java))
    }

    private fun showGpsDialog() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("GPS desactivado")
            .setMessage("Activa la ubicación del teléfono para poder medir tu velocidad.")
            .setPositiveButton("Abrir ajustes") { _, _ ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    private fun toggleBubble() {
        if (SpeedRepository.bubbleEnabled) {
            startService(
                Intent(this, SpeedService::class.java).setAction(SpeedService.ACTION_BUBBLE_OFF)
            )
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Permiso necesario")
                .setMessage(
                    "Para mostrar la burbuja sobre otras apps, activa \"Mostrar sobre otras apps\" " +
                        "para Velocímetro GPS y vuelve."
                )
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    pendingBubble = true
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        ensurePermissions {
            startForegroundService(
                Intent(this, SpeedService::class.java).setAction(SpeedService.ACTION_BUBBLE_ON)
            )
            Toast.makeText(
                this,
                "Burbuja activada: aparecerá al salir de la app",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ------------------------------------------------------------------ Interfaz

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun bg(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }

    private fun ripple(content: GradientDrawable): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null)

    private fun tv(text: CharSequence, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun stat(value: String, unit: String): CharSequence {
        if (unit.isEmpty()) return value
        val s = SpannableString("$value $unit")
        s.setSpan(RelativeSizeSpan(0.55f), value.length, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.setSpan(ForegroundColorSpan(Palette.TEXT_DIM), value.length, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    private fun chip(label: String, onClick: () -> Unit): TextView =
        tv(label, 12f, Palette.TEXT_DIM, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { onClick() }
        }

    private fun styleChip(chip: TextView, selected: Boolean) {
        if (selected) {
            chip.background = bg(Palette.CYAN, 17)
            chip.setTextColor(Palette.BG)
        } else {
            chip.background = null
            chip.setTextColor(Palette.TEXT_DIM)
        }
    }

    private fun statCard(label: String): Pair<View, TextView> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(Palette.SURFACE, 16, Palette.STROKE, 1)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(tv(label, 11f, Palette.TEXT_DIM, true).apply { letterSpacing = 0.12f })
        val value = tv("--", 24f, Palette.TEXT, true)
        card.addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        return Pair(card, value)
    }

    private fun addRow(parent: LinearLayout, left: View, right: View) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(6) })
        row.addView(right, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(6) })
        parent.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
    }

    private fun button(label: String, onClick: () -> Unit): TextView =
        tv(label, 15f, Palette.TEXT, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun stepButton(label: String, onClick: () -> Unit): TextView =
        tv(label, 22f, Palette.TEXT, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            background = ripple(bg(Palette.SURFACE_HI, 12))
            setOnClickListener { onClick() }
        }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Palette.BG)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(24))
        }
        scroll.addView(col)

        // Encabezado
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(tv("GPS", 11f, Palette.CYAN, true).apply { letterSpacing = 0.25f })
        titleCol.addView(tv("Velocímetro", 24f, Palette.TEXT, true))
        header.addView(titleCol, LinearLayout.LayoutParams(0, WRAP, 1f))

        val toggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = bg(Palette.SURFACE, 20, Palette.STROKE, 1)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        chipKmh = chip("KM/H") { SpeedRepository.setMph(false) }
        chipMph = chip("MPH") { SpeedRepository.setMph(true) }
        toggle.addView(chipKmh)
        toggle.addView(chipMph)
        header.addView(toggle)
        col.addView(header)

        // Estado del GPS
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, 0)
        }
        statusDot = View(this)
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(8) })
        statusText = tv("", 13f, Palette.TEXT_DIM)
        statusRow.addView(statusText, LinearLayout.LayoutParams(0, WRAP, 1f))
        btnHud = tv("HUD", 11f, Palette.TEXT_DIM, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
            setPadding(dp(12), dp(5), dp(12), dp(5))
            setOnClickListener { SpeedRepository.setHud(!SpeedRepository.hudMode) }
        }
        statusRow.addView(btnHud)
        col.addView(statusRow)

        // Velocímetro
        gauge = GaugeView(this)
        col.addView(gauge, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })

        // Estadísticas
        val (cMax, tMax) = statCard("VEL. MÁXIMA")
        val (cAvg, tAvg) = statCard("PROMEDIO")
        val (cDist, tDist) = statCard("DISTANCIA")
        val (cTime, tTime) = statCard("EN MOVIMIENTO")
        val (cAlt, tAlt) = statCard("ALTITUD")
        val (cAcc, tAcc) = statCard("PRECISIÓN")
        vMax = tMax
        vAvg = tAvg
        vDist = tDist
        vTime = tTime
        vAlt = tAlt
        vAcc = tAcc
        addRow(col, cMax, cAvg)
        addRow(col, cDist, cTime)
        addRow(col, cAlt, cAcc)

        // Alerta de límite de velocidad
        val limitCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg(Palette.SURFACE, 16, Palette.STROKE, 1)
            setPadding(dp(16), dp(12), dp(12), dp(12))
        }
        val limitText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        limitText.addView(tv("ALERTA DE VELOCIDAD", 11f, Palette.TEXT_DIM, true).apply { letterSpacing = 0.12f })
        vLimit = tv("Apagada", 20f, Palette.TEXT, true)
        limitText.addView(vLimit, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        limitCard.addView(limitText, LinearLayout.LayoutParams(0, WRAP, 1f))
        limitCard.addView(
            stepButton("−") { SpeedRepository.stepLimit(-1) },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(8) }
        )
        limitCard.addView(stepButton("+") { SpeedRepository.stepLimit(1) }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(limitCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        // Botones
        btnStart = button("INICIAR") {
            if (SpeedRepository.tracking) stopTracking() else startTracking()
        }
        col.addView(btnStart, LinearLayout.LayoutParams(MATCH, dp(56)).apply { topMargin = dp(22) })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnBubble = button("Burbuja flotante") { toggleBubble() }
        val btnReset = button("Reiniciar viaje") { SpeedRepository.reset() }
        btnReset.background = ripple(bg(Palette.SURFACE, 16, Palette.STROKE, 1))
        btnReset.setTextColor(Palette.TEXT)
        row2.addView(btnBubble, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(6) })
        row2.addView(btnReset, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(6) })
        col.addView(row2, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        val hint = tv(
            "Con la burbuja activa, la velocidad flota sobre otras apps al salir de aquí. " +
                "Toca la burbuja para volver y mantenla pulsada para ocultarla.",
            12f,
            Palette.TEXT_DIM
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(16), dp(8), 0)
        }
        col.addView(hint)

        return scroll
    }

    private fun render() {
        val r = SpeedRepository
        val mph = r.useMph

        styleChip(chipKmh, !mph)
        styleChip(chipMph, mph)

        gauge.configure(mph)
        gauge.accent = r.zoneColor()
        gauge.alert = r.overLimit
        gauge.setValue(if (r.hasFix) r.toUnit(r.speedMs) else 0f)
        gauge.scaleX = if (r.hudMode) -1f else 1f
        gauge.contentDescription =
            "Velocidad ${r.toUnit(r.speedMs).roundToInt()} ${r.unitLabel}"

        val hudOn = if (r.hudMode) 1 else 0
        if (hudOn != hudStyle) {
            hudStyle = hudOn
            if (r.hudMode) {
                btnHud.background = bg(Palette.CYAN, 14)
                btnHud.setTextColor(Palette.BG)
            } else {
                btnHud.background = bg(Palette.SURFACE, 14, Palette.STROKE, 1)
                btnHud.setTextColor(Palette.TEXT_DIM)
            }
        }

        if (r.speedLimitKmh == 0) {
            vLimit.text = "Apagada"
            vLimit.setTextColor(Palette.TEXT_DIM)
        } else {
            val shownLimit = if (r.useMph) (r.speedLimitKmh * 0.621371f).roundToInt() else r.speedLimitKmh
            vLimit.text = stat(shownLimit.toString(), r.unitLabel)
            vLimit.setTextColor(if (r.overLimit) Palette.RED else Palette.TEXT)
        }

        val (txt, color) = when {
            !r.tracking -> Pair("Detenido", Palette.TEXT_DIM)
            !r.gpsEnabled -> Pair("GPS desactivado", Palette.RED)
            !r.hasFix -> Pair("Buscando señal GPS…", Palette.AMBER)
            else -> Pair("Señal GPS correcta", Palette.GREEN)
        }
        statusText.text = txt
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

        vMax.text = stat(r.toUnit(r.maxSpeedMs).roundToInt().toString(), r.unitLabel)
        vAvg.text = stat(r.toUnit(r.avgMs).roundToInt().toString(), r.unitLabel)
        vDist.text = stat(String.format(Locale.getDefault(), "%.2f", r.distanceInUnit()), r.distanceUnit)
        vTime.text = r.formatTime(r.movingMs)
        vAlt.text = if (r.hasFix && !r.altitudeM.isNaN()) {
            stat(r.toLength(r.altitudeM).roundToInt().toString(), r.lengthUnit)
        } else {
            "--"
        }
        vAcc.text = if (r.hasFix && !r.accuracyM.isNaN()) {
            stat("±" + r.toLength(r.accuracyM.toDouble()).roundToInt().toString(), r.lengthUnit)
        } else {
            "--"
        }

        // Los botones solo se redibujan cuando cambia su estado (evita cortar el efecto al tocar).
        val startNow = if (r.tracking) 1 else 0
        if (startNow != startStyle) {
            startStyle = startNow
            if (r.tracking) {
                btnStart.text = "DETENER"
                btnStart.setTextColor(Palette.RED)
                btnStart.background = ripple(bg(0x1AFF4D5E, 16, Palette.RED, 1))
            } else {
                btnStart.text = "INICIAR"
                btnStart.setTextColor(Palette.BG)
                btnStart.background = ripple(bg(Palette.CYAN, 16))
            }
        }

        val bubbleNow = if (r.bubbleEnabled) 1 else 0
        if (bubbleNow != bubbleStyle) {
            bubbleStyle = bubbleNow
            if (r.bubbleEnabled) {
                btnBubble.text = "Burbuja activa"
                btnBubble.setTextColor(Palette.CYAN)
                btnBubble.background = ripple(bg(0x1A22D3EE, 16, Palette.CYAN, 1))
            } else {
                btnBubble.text = "Burbuja flotante"
                btnBubble.setTextColor(Palette.TEXT)
                btnBubble.background = ripple(bg(Palette.SURFACE, 16, Palette.STROKE, 1))
            }
        }
    }
}
