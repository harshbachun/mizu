package com.mizu.nativeapp.sensors

import android.annotation.SuppressLint
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper

/** Speed from GPS. The accelerometer can't measure speed, only changes in it. */
class GpsSpeed(private val locations: LocationManager) : LocationListener {
    enum class Status(val label: String) {
        OFF("off"), WAITING("waiting"), OK("ok"), NO_SPEED("no speed"), DENIED("denied"), UNAVAILABLE("unavailable")
    }

    /** m/s, or null until a fix with a speed arrives. */
    @Volatile var speed: Double? = null
        private set
    /** Horizontal accuracy of the last fix, m. */
    @Volatile var accuracy: Double? = null
        private set
    var status = Status.OFF
        private set
    var onStatus: ((Status) -> Unit)? = null

    private fun set(s: Status) {
        if (s == status) return
        status = s
        onStatus?.invoke(s)
    }

    /** Call once location permission is granted (or refused). */
    @SuppressLint("MissingPermission")
    fun start(granted: Boolean) {
        if (!granted) return set(Status.DENIED)
        if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) return set(Status.UNAVAILABLE)
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this, Looper.getMainLooper())
            set(Status.WAITING)
        } catch (e: SecurityException) {
            set(Status.DENIED)
        }
    }

    fun stop() {
        locations.removeUpdates(this)
        if (status == Status.OK || status == Status.WAITING || status == Status.NO_SPEED) set(Status.OFF)
    }

    override fun onLocationChanged(l: Location) {
        accuracy = if (l.hasAccuracy()) l.accuracy.toDouble() else null
        if (l.hasSpeed()) {
            speed = l.speed.toDouble()
            set(Status.OK)
        } else {
            speed = null
            set(Status.NO_SPEED)
        }
    }

    override fun onProviderDisabled(provider: String) {
        speed = null
        set(Status.UNAVAILABLE)
    }

    override fun onProviderEnabled(provider: String) = set(Status.WAITING)

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
}
