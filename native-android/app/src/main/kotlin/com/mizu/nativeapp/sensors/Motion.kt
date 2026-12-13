package com.mizu.nativeapp.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.mizu.nativeapp.sim.Forces
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** A vector in the phone's own axes: x to the right of the screen, y to its top, z out of the screen. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(x * x + y * y + z * z)
    fun unit(): Vec3 {
        val l = length()
        return if (l == 0.0) this else this * (1 / l)
    }
}

/** The car's axes, written in the phone's axes. Unit vectors. */
data class MountFrame(val right: Vec3, val forward: Vec3, val up: Vec3)

const val G = 9.80665

/**
 * The car's axes from what the phone feels while the car stands still.
 *
 * At rest the accelerometer reads gravity's reaction, so its direction is
 * "up". Which way is "forward" the phone can't feel, so it assumes how the
 * phone is mounted:
 * - standing in a mount with the screen towards the driver: forward is out
 *   of the back of the phone (−z), tilted level;
 * - lying flat, or nearly: forward is the top of the phone (+y).
 * Right then follows from forward and up.
 */
fun frameFromGravity(rest: Vec3): MountFrame {
    val up = rest.unit()
    fun level(v: Vec3) = v - up * (v dot up)
    val back = level(Vec3(0.0, 0.0, -1.0))
    // Below ~0.35 the screen faces the roof: the phone lies flat or close to it
    val forward = (if (back.length() > 0.35) back else level(Vec3(0.0, 1.0, 0.0))).unit()
    return MountFrame(right = forward cross up, forward = forward, up = up)
}

/**
 * Forces on the cup, in g, from one accelerometer reading (m/s², including
 * gravity) in the phone's axes. At rest in the calibrated mount this is 0, 0, 0.
 */
fun toForces(s: Vec3, f: MountFrame, out: Forces = Forces()): Forces =
    out.set((s dot f.right) / G, (s dot f.forward) / G, (s dot f.up) / G - 1)

/**
 * Two low-pass stages with 80 ms time constants (about 2 Hz each). Car motion
 * that matters to a cup of water is well under 2 Hz; the water's own slosh
 * rings at 3.4 Hz with little damping, so a hand or engine shaking the phone
 * near that frequency would keep feeding it. Same filter as the web app.
 */
class MotionFilter(private val tau: Double = 0.08) {
    /** Smoothed reading, m/s², phone axes; null until the first reading. */
    var value: Vec3? = null
        private set
    /** Readings per second, measured. */
    var rate = 0.0
        private set
    private var s1x = 0.0; private var s1y = 0.0; private var s1z = 0.0
    private var vx = 0.0; private var vy = 0.0; private var vz = 0.0
    private var lastT = 0.0
    private var count = 0
    private var rateSince = 0.0

    /** One reading in m/s² at time t (s). */
    fun feed(x: Double, y: Double, z: Double, t: Double) {
        if (value == null) {
            s1x = x; s1y = y; s1z = z
            vx = x; vy = y; vz = z
            rateSince = t
        } else {
            val k = 1 - exp(-max(0.0, t - lastT) / tau)
            s1x += (x - s1x) * k; s1y += (y - s1y) * k; s1z += (z - s1z) * k
            vx += (s1x - vx) * k; vy += (s1y - vy) * k; vz += (s1z - vz) * k
        }
        value = Vec3(vx, vy, vz)
        lastT = t
        count++
        if (t - rateSince >= 1) {
            rate = count / (t - rateSince)
            count = 0
            rateSince = t
        }
    }
}

/**
 * The phone's accelerometer (gravity included), through MotionFilter.
 * Readings arrive on the sensor thread; `latest()` is read on the UI thread.
 */
class MotionSensor(private val sensors: SensorManager) : SensorEventListener {
    private val filter = MotionFilter()
    private val lock = Any()
    val accelerometer: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    var onFirstReading: (() -> Unit)? = null
    private var seen = false

    val rate: Double get() = synchronized(lock) { filter.rate }

    fun latest(): Vec3? = synchronized(lock) { filter.value }

    /** Ask for 100 readings a second (10 ms); phones deliver what they can. */
    fun start(): Boolean {
        val a = accelerometer ?: return false
        return sensors.registerListener(this, a, 10_000)
    }

    fun stop() = sensors.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val first: Boolean
        synchronized(lock) {
            filter.feed(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble(), e.timestamp / 1e9)
            first = !seen
            seen = true
        }
        if (first) onFirstReading?.invoke()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
