package com.mizu.nativeapp.sensors

import com.mizu.nativeapp.sim.Forces
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

private fun ease(dt: Double, tau: Double) = 1 - exp(-dt / tau)
/** Lateral g that draws the road at full bend. */
private const val FULL_BEND_G = 0.38

/**
 * The real car, felt through the phone. Forces come from the accelerometer,
 * turned into the car's axes by the mount frame; speed comes from GPS. The
 * camera motion and the drawn road follow the forces, so the scene moves
 * with the real drive. Same maths as the web app's SensorCar.
 *
 * The mount frame is measured while the car stands still: `beginMount()` starts
 * collecting readings and `endMount()` turns their average into the frame.
 * Until the first frame exists, the forces are zero.
 */
class SensorCar {
    val forces = Forces()
    /** m/s; NaN when unknown (no GPS speed yet). */
    var speed = Double.NaN
        private set
    var pitch = 0.0; private set
    var roll = 0.0; private set
    var heave = 0.0; private set
    /** −1 … 1: how hard the road bends, for drawing it. */
    var curve = 0.0; private set
    /** Metres travelled, for the road markings. */
    var distance = 0.0; private set
    var heading = 0.0; private set
    var frame: MountFrame? = null
        private set
    /** How much the readings varied while the frame was measured, m/s² (RMS). */
    var mountNoise = 0.0
        private set
    /** Checks the mount still fits; holds the water level while it doesn't. */
    val watch = MountWatch()
    /** 0..1: how much the forces are held back (eased, so a hold doesn't hit the water like a step). */
    var hold = 1.0
        private set

    private var heaveV = 0.0
    private var sx = 0.0; private var sy = 0.0; private var sz = 0.0
    private var sumSq = 0.0
    private var n = 0
    private var collecting = false

    /** Back from the background: hold the water at once until the mount is checked. */
    fun resumed() {
        watch.resumed()
        hold = 1.0
    }

    /** Start measuring the mount. Keep the car still. */
    fun beginMount() {
        sx = 0.0; sy = 0.0; sz = 0.0
        sumSq = 0.0
        n = 0
        collecting = true
        watch.measuring()
    }

    /** Finish measuring: the average reading becomes "up". False with too few readings. */
    fun endMount(): Boolean {
        collecting = false
        if (n < 10) return false
        val m = Vec3(sx / n, sy / n, sz / n)
        mountNoise = sqrt(max(0.0, sumSq / n - (m dot m)))
        frame = frameFromGravity(m)
        return true
    }

    /**
     * One physics step. `reading` is the smoothed accelerometer (m/s², phone
     * axes) or null without a sensor; `gpsSpeed` is m/s or null.
     */
    fun step(dt: Double, reading: Vec3?, gpsSpeed: Double?): Forces {
        val f = forces
        if (reading != null && collecting) {
            sx += reading.x; sy += reading.y; sz += reading.z
            sumSq += reading dot reading
            n++
        }
        watch.step(dt, reading, frame, mountNoise, gpsSpeed, collecting)
        // Hold quickly (forces that can't be trusted are emptying the cup), release gently
        val holdTo = if (watch.holding) 1.0 else 0.0
        hold += (holdTo - hold) * ease(dt, if (holdTo > hold) 0.06 else 0.25)
        val fr = frame
        if (reading != null && fr != null) {
            toForces(reading, fr, f)
            val k = 1 - hold
            f.set(f.ax * k, f.ay * k, f.az * k)
        } else f.set(0.0, 0.0, 0.0)

        // GPS speed jumps once a second; ease it so the gauge and road don't step
        speed = when {
            gpsSpeed == null -> Double.NaN
            speed.isNaN() -> gpsSpeed
            else -> speed + (gpsSpeed - speed) * ease(dt, 0.5)
        }

        // Camera and road
        val v = if (speed.isNaN()) 0.0 else speed
        pitch += (-f.ay - pitch) * ease(dt, 0.18)
        roll += (f.ax - roll) * ease(dt, 0.2)
        heaveV += (f.az * 900 - heave * 160 - heaveV * 13) * dt
        heave += heaveV * dt
        curve += ((f.ax / FULL_BEND_G).coerceIn(-1.0, 1.0) * (if (v > 2) 1 else 0) - curve) * ease(dt, 0.6)
        distance += v * dt
        heading += curve * v * dt * 0.012
        return f
    }

    fun reset() {
        pitch = 0.0; roll = 0.0; heave = 0.0; heaveV = 0.0; curve = 0.0
    }
}
