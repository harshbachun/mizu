package com.mizu.nativeapp.sensors

import com.mizu.nativeapp.sim.Forces
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** m/s: a drive starts above 10 km/h and ends after a minute below 2 km/h. */
private const val START = 10 / 3.6
private const val STOP = 2 / 3.6
private const val END_AFTER = 60.0

class DriveSummary {
    var seconds = 0.0
    var km = 0.0
    /** Peak forces felt by the cup, g: braking, accelerating, sideways. */
    var brake = 0.0
    var accel = 0.0
    var side = 0.0
    /** Seconds the water was sloshing or spilling. */
    var sloshing = 0.0
    var spills = 0
    var ml = 0.0

    override fun toString(): String {
        val dur = if (seconds < 60) "${seconds.roundToInt()} s" else "${(seconds / 60).roundToInt()} min"
        val slosh = if (sloshing < 60) "${sloshing.roundToInt()} s" else "${floor(sloshing / 60).toInt()} min ${(sloshing % 60).roundToInt()} s"
        val lost = when {
            spills == 0 -> "no spills"
            else -> "$spills spill${if (spills > 1) "s" else ""}, ${if (ml < 0.1) "<0.1" else if (ml < 10) "%.1f".format(ml) else ml.roundToInt().toString()} ml lost"
        }
        return "%.1f km in %s · peak brake %.2f g, accel %.2f g, side %.2f g · sloshing %s · %s".format(km, dur, brake, accel, side, slosh, lost)
    }
}

/**
 * One drive, summed up for the log: how far, how hard, how much sloshing and
 * spilling. Same as the web app's `vehicle/driveStats.ts`.
 */
class DriveStats {
    var active = false; private set
    var s = DriveSummary(); private set
    private var stoppedFor = 0.0

    /**
     * One frame. `speed` is m/s or NaN; `counting` is false while the forces
     * can't be trusted (mount being measured or held). Returns the drive when it ends.
     */
    fun step(dt: Double, speed: Double, f: Forces, counting: Boolean, sloshing: Boolean): DriveSummary? {
        val known = !speed.isNaN()
        if (!active) {
            if (!known || speed < START) return null
            active = true
            s = DriveSummary()
            stoppedFor = 0.0
        }
        s.seconds += dt
        if (known) s.km += speed * dt / 1000
        if (counting) {
            s.brake = max(s.brake, -f.ay)
            s.accel = max(s.accel, f.ay)
            s.side = max(s.side, abs(f.ax))
        }
        if (sloshing) s.sloshing += dt
        stoppedFor = if (known && speed < STOP) stoppedFor + dt else 0.0
        if (stoppedFor < END_AFTER) return null
        active = false
        s.seconds -= stoppedFor
        return s
    }

    /** A spill episode ended, losing this much. */
    fun spill(ml: Double) {
        if (!active) return
        s.spills++
        s.ml += ml
    }
}
