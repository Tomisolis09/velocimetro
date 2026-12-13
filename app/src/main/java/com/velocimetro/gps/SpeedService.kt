package com.velocimetro.gps

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Servicio en primer plano: escucha el GPS y dibuja la burbuja flotante
 * sobre otras aplicaciones.
 */
class SpeedService : Service(), LocationListener, SpeedRepository.Listener {

    companion object {
        const val ACTION_START = "com.velocimetro.gps.START"
        const val ACTION_STOP = "com.velocimetro.gps.STOP"
        const val ACTION_BUBBLE_ON = "com.velocimetro.gps.BUBBLE_ON"
        const val ACTION_BUBBLE_OFF = "com.velocimetro.gps.BUBBLE_OFF"
        private const val CHANNEL_ID = "speed_tracking"
        private const val NOTIF_ID = 101
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var locationManager: LocationManager
    private lateinit var windowManager: WindowManager
    private lateinit var notificationManager: NotificationManager

    private var active = false
    private var listening = false
    private var lastNotifiedKey = Int.MIN_VALUE

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private val ticker = object : Runnable {
        override fun run() {
            SpeedRepository.onFixTimeout()
            handler.postDelayed(this, 2000L)
        }
    }

    private var longPressFired = false
    private val longPress = Runnable {
        longPressFired = true
        hideByUser()
    }

    override fun onCreate() {
        super.onCreate()
        SpeedRepository.init(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        createChannel()
        SpeedRepository.addListener(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutDown()
                return START_NOT_STICKY
            }
            ACTION_BUBBLE_OFF -> {
                SpeedRepository.bubbleEnabled = false
                refreshBubble()
                SpeedRepository.notifyChanged()
                return START_NOT_STICKY
            }
            ACTION_BUBBLE_ON -> {
                if (!goForeground()) return START_NOT_STICKY
                SpeedRepository.bubbleEnabled = true
            }
            else -> {
                if (!goForeground()) return START_NOT_STICKY
            }
        }
        startListening()
        refreshBubble()
        SpeedRepository.notifyChanged()
        return START_NOT_STICKY
    }

    /** Al girar la pantalla (otra app en horizontal) la burbuja no debe quedar fuera de vista. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val p = bubbleParams ?: return
        val b = bubble ?: return
        val dm = resources.displayMetrics
        p.x = p.x.coerceIn(0, dm.widthPixels - p.width)
        p.y = p.y.coerceIn(0, dm.heightPixels - p.height - dp(48))
        try {
            windowManager.updateViewLayout(b, p)
        } catch (e: Exception) {
            // Vista retirada.
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopListening()
        active = false
        hideBubble()
        SpeedRepository.removeListener(this)
        SpeedRepository.onTrackingStopped()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- Primer plano

    private fun goForeground(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            stopSelf()
            return false
        }
        return try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIF_ID, n)
            }
            active = true
            true
        } catch (e: Exception) {
            stopSelf()
            false
        }
    }

    private fun shutDown() {
        handler.removeCallbacksAndMessages(null)
        stopListening()
        active = false
        hideBubble()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        ch.setShowBadge(false)
        notificationManager.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, SpeedService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val r = SpeedRepository
        val text = if (r.hasFix) {
            "${r.toUnit(r.speedMs).roundToInt()} ${r.unitLabel}"
        } else {
            getString(R.string.searching)
        }
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_speed),
            getString(R.string.stop),
            stop
        ).build()

        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_speed)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setColor(Palette.CYAN)
            .addAction(action)
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return b.build()
    }

    // ---------------------------------------------------------------- GPS

    private fun startListening() {
        if (listening) return
        try {
            SpeedRepository.setGpsEnabled(locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()
            )
            listening = true
            SpeedRepository.tracking = true
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, 2000L)
        } catch (e: SecurityException) {
            Toast.makeText(this, "Falta el permiso de ubicación", Toast.LENGTH_LONG).show()
            shutDown()
        } catch (e: IllegalArgumentException) {
            Toast.makeText(this, "Este dispositivo no tiene GPS", Toast.LENGTH_LONG).show()
            shutDown()
        }
    }

    private fun stopListening() {
        if (listening) {
            try {
                locationManager.removeUpdates(this)
            } catch (e: SecurityException) {
                // Sin permiso ya no hay nada que quitar.
            }
            listening = false
        }
        handler.removeCallbacks(ticker)
    }

    override fun onLocationChanged(location: Location) {
        SpeedRepository.onLocation(location)
    }

    override fun onProviderEnabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) SpeedRepository.setGpsEnabled(true)
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) SpeedRepository.setGpsEnabled(false)
    }

    @Deprecated("Requerido por versiones antiguas de Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
    }

    // ---------------------------------------------------------------- Estado -> UI

    override fun onSpeedUpdate() {
        refreshBubble()
        updateBubbleContent()
        if (active) {
            val r = SpeedRepository
            val key = if (r.hasFix) r.toUnit(r.speedMs).roundToInt() else -1
            if (key != lastNotifiedKey) {
                lastNotifiedKey = key
                notificationManager.notify(NOTIF_ID, buildNotification())
            }
        }
    }

    // ---------------------------------------------------------------- Burbuja

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun refreshBubble() {
        val r = SpeedRepository
        val want = active && r.bubbleEnabled && !r.appInForeground && Settings.canDrawOverlays(this)
        if (want && bubble == null) {
            showBubble()
        } else if (!want && bubble != null) {
            hideBubble()
        }
    }

    private fun showBubble() {
        val size = dp(78)
        val view = BubbleView(this)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        val dm = resources.displayMetrics
        val sx = SpeedRepository.savedBubbleX()
        val sy = SpeedRepository.savedBubbleY()
        params.x = if (sx >= 0) sx.coerceIn(0, dm.widthPixels - size) else dm.widthPixels - size - dp(8)
        params.y = if (sy >= 0) sy.coerceIn(0, dm.heightPixels - size - dp(48)) else dp(180)
        view.setOnTouchListener(DragHandler())
        try {
            windowManager.addView(view, params)
            bubble = view
            bubbleParams = params
            updateBubbleContent()
        } catch (e: Exception) {
            bubble = null
            bubbleParams = null
        }
    }

    private fun hideBubble() {
        handler.removeCallbacks(longPress)
        bubble?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                // La vista ya no estaba en pantalla.
            }
        }
        bubble = null
        bubbleParams = null
    }

    private fun updateBubbleContent() {
        val b = bubble ?: return
        val r = SpeedRepository
        val value = r.toUnit(r.speedMs)
        val text = if (r.hasFix) value.roundToInt().toString() else "--"
        val max = if (r.useMph) 160f else 240f
        b.update(text, r.unitLabel, r.zoneColor(), value / max)
    }

    private fun hideByUser() {
        bubble?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        SpeedRepository.bubbleEnabled = false
        refreshBubble()
        Toast.makeText(this, R.string.bubble_hidden, Toast.LENGTH_SHORT).show()
        SpeedRepository.notifyChanged()
    }

    private fun openApp() {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            startActivity(i)
        } catch (e: Exception) {
            // El sistema puede bloquear el inicio desde segundo plano; no es crítico.
        }
    }

    private fun snapToEdge() {
        val p = bubbleParams ?: return
        val screenW = resources.displayMetrics.widthPixels
        val target = if (p.x + p.width / 2 < screenW / 2) dp(6) else screenW - p.width - dp(6)
        SpeedRepository.saveBubble(target, p.y)
        ValueAnimator.ofInt(p.x, target).apply {
            duration = 180L
            addUpdateListener {
                val pp = bubbleParams
                val bb = bubble
                if (pp != null && bb != null) {
                    pp.x = it.animatedValue as Int
                    try {
                        windowManager.updateViewLayout(bb, pp)
                    } catch (e: Exception) {
                        // Vista retirada mientras animaba.
                    }
                }
            }
            start()
        }
    }

    /** Arrastrar mueve la burbuja, un toque abre la app, mantener pulsado la oculta. */
    private inner class DragHandler : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false
        private val slop = ViewConfiguration.get(this@SpeedService).scaledTouchSlop

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = bubbleParams ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x
                    startY = p.y
                    touchX = e.rawX
                    touchY = e.rawY
                    moved = false
                    longPressFired = false
                    handler.removeCallbacks(longPress)
                    handler.postDelayed(longPress, 700L)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                        moved = true
                        handler.removeCallbacks(longPress)
                    }
                    if (moved) {
                        val dm = resources.displayMetrics
                        p.x = (startX + dx).roundToInt().coerceIn(0, dm.widthPixels - p.width)
                        p.y = (startY + dy).roundToInt().coerceIn(0, dm.heightPixels - p.height - dp(48))
                        try {
                            windowManager.updateViewLayout(v, p)
                        } catch (ex: Exception) {
                            // Vista retirada.
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (longPressFired) return true
                    if (!moved) openApp() else snapToEdge()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    return true
                }
            }
            return false
        }
    }
}
