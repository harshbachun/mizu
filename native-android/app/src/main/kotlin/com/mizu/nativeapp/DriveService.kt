package com.mizu.nativeapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.mizu.nativeapp.engine.Engine
import com.mizu.nativeapp.ui.Diag
import kotlin.math.roundToInt

/**
 * Keeps Mizu tracking while it isn't on screen: another app in front, or the
 * screen off. Android only lets an app keep using GPS and the sensors in the
 * background from a foreground service, which must show a notification for as
 * long as it runs. It holds a partial wake lock (CPU on, screen off allowed),
 * stops from the notification's Stop button, and stops itself after 10 minutes
 * parked with Mizu closed.
 */
class DriveService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            // Renewed every 5 s with a 1 minute timeout, so a crash can't leave the CPU held awake
            wake?.acquire(60_000)
            notifyNow()
            main.postDelayed(this, 5_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Engine.diag.log("Tracking stopped from the notification", Diag.Kind.INFO)
            finish()
            return START_NOT_STICKY
        }
        Engine.init(this)
        if (!Engine.hasLocation(this)) { finish(); return START_NOT_STICKY }
        try {
            startForeground(NOTE_ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: Exception) {
            // Android refuses a location service started from the background; the next open of Mizu starts it
            Engine.diag.log("Background tracking couldn't start: ${e.javaClass.simpleName}", Diag.Kind.WARN)
            finish()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mizu:tracking").apply { setReferenceCounted(false) }
            Engine.onIdle = {
                Engine.diag.log("Parked 10 minutes with Mizu closed: background tracking stopped", Diag.Kind.INFO)
                finish()
            }
            Engine.start()
            Engine.diag.log("Background tracking on", Diag.Kind.INFO)
            main.post(refresh)
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(refresh)
        if (running) {
            running = false
            Engine.onIdle = null
            if (!Engine.visible) Engine.stop()
        }
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }

    private fun notifyNow() {
        if (!running) return
        getSystemService(NotificationManager::class.java).notify(NOTE_ID, note())
    }

    private fun note(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Tracking", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Mizu keeps tracking with the app closed"
                setShowBadge(false)
            })
        }
        val (title, text) = synchronized(Engine.lock) {
            val water = "${(Engine.water.fraction() * 100).roundToInt()}% water left"
            val d = Engine.drive
            if (d.active) "Drive in progress" to "%.1f km · %s · %s".format(d.s.km, Engine.kmhText(Engine.car.speed), water)
            else "Watching the cup" to "$water · a drive starts above 10 km/h"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, DriveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mizu)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    companion object {
        private const val CHANNEL = "tracking"
        private const val NOTE_ID = 7
        private const val ACTION_STOP = "com.mizu.nativeapp.STOP"
        const val PREF_TRACK = "trackInBackground"
        @Volatile var running = false; private set

        fun enabled(ctx: Context) = Engine.prefs.getBoolean(PREF_TRACK, true)

        /** Start if background tracking is on and location is granted. Call from a visible activity. */
        fun startIfWanted(ctx: Context) {
            if (!enabled(ctx) || !Engine.hasLocation(ctx) || running) return
            ctx.startForegroundService(Intent(ctx, DriveService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, DriveService::class.java))
        }
    }
}
