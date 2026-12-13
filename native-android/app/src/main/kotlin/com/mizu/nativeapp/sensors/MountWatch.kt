package com.mizu.nativeapp.sensors

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sqrt

/** Why the mount should be measured (again). */
enum class MountReason { FIRST, NOISY, MOVED, RESUME }

/** m/s (2 km/h): below this GPS says the car stands. */
private const val STOPPED = 0.6
/** m/s² RMS: below this the phone isn't being handled or shaken. */
private const val STILL = 0.3
/** Degrees: a phone resting further than this from its mount has moved in it. */
private const val OFF_DEG = 10.0
/** m/s² RMS: a mount measured with more noise than this was measured on the move. */
const val MOUNT_NOISY = 0.5
/** s of driving after which a doubtful mount is used anyway, rather than holding the water forever. */
private const val TRUST_AFTER = 5.0
/** s after a measurement starts before another may. */
private const val COOLDOWN = 3.0
/**
 * s a stopped car's phone must sit off its mount before it counts as moved.
 * Not instant: GPS lags about a second, so the last of a braking stop can
 * read as "stopped" while still pressing the water forward.
 */
private const val MOVED_AFTER = 0.3
/** s back from the background before deciding whether the phone moved (the filters need to catch up). */
private const val RESUME_SETTLE = 1.0

/**
 * Watches whether the measured mount still fits how the phone sits. Same
 * logic as the web app's `vehicle/mountWatch.ts`.
 *
 * If the phone moves in its holder, or comes back from the background in
 * another position, the old mount turns a still phone into a car that seems
 * to tilt, and the cup empties at a standstill. So while the mount is in
 * doubt the water is held level, and once the car is stopped and the phone
 * is still, `wants` asks for the mount to be measured again. "Moved" is only
 * judged while GPS says the car stands: on the move, 10° off can be a long
 * corner or a hill.
 */
class MountWatch {
    /** Degrees between where the phone rests now and the mount's up. */
    var offAngle = 0.0; private set
    /** Recent shake of the phone, m/s² RMS. */
    var noise = 0.0; private set
    /** Keep the water level: the mount can't be trusted right now. */
    var holding = false; private set
    /** Set when the mount should be measured; cleared when a measurement starts. */
    var wants: MountReason? = null; private set

    private var mx = 0.0; private var my = 0.0; private var mz = 0.0
    private var hasMean = false
    private var var2 = 0.0
    private var stillFor = 0.0
    private var offFor = 0.0
    private var movingFor = 0.0
    private var resume = false
    private var resumeT = 0.0
    private var cool = 0.0

    /** Back from the background: the phone may have been moved meanwhile. */
    fun resumed() {
        resume = true
        resumeT = 0.0
        hasMean = false
        stillFor = 0.0
    }

    /** A measurement has started. */
    fun measuring() {
        wants = null
        resume = false
        cool = COOLDOWN
        stillFor = 0.0
        offFor = 0.0
    }

    fun step(dt: Double, reading: Vec3?, frame: MountFrame?, mountNoise: Double, gpsSpeed: Double?, collecting: Boolean) {
        if (cool > 0) cool -= dt
        if (reading == null) {
            holding = frame == null
            wants = null
            return
        }
        if (!hasMean) {
            mx = reading.x; my = reading.y; mz = reading.z
            var2 = 0.0
            hasMean = true
        }
        // Resting direction over ~0.3 s; shake over ~0.2 s, so "still" is noticed soon after handling stops
        val k = 1 - exp(-dt / 0.3)
        val dx = reading.x - mx; val dy = reading.y - my; val dz = reading.z - mz
        mx += dx * k; my += dy * k; mz += dz * k
        var2 += (dx * dx + dy * dy + dz * dz - var2) * (1 - exp(-dt / 0.2))
        noise = sqrt(var2)
        if (frame != null) {
            val l = sqrt(mx * mx + my * my + mz * mz).takeIf { it > 0 } ?: 1.0
            val c = (mx * frame.up.x + my * frame.up.y + mz * frame.up.z) / l
            offAngle = acos(c.coerceIn(-1.0, 1.0)) * 180 / PI
        }

        val stopped: Boolean? = gpsSpeed?.let { it < STOPPED }
        stillFor = if (noise < STILL && stopped != false) stillFor + dt else 0.0
        movingFor = if (stopped == false) movingFor + dt else 0.0
        val off = frame != null && offAngle > OFF_DEG
        offFor = if (off && stopped == true) offFor + dt else 0.0
        if (resume) {
            resumeT += dt
            // Back where it was: nothing to do
            if (resumeT >= RESUME_SETTLE && !off) resume = false
            if (movingFor > TRUST_AFTER) resume = false
        }
        val noisy = frame != null && mountNoise >= MOUNT_NOISY

        val reason = when {
            frame == null -> MountReason.FIRST
            noisy -> MountReason.NOISY
            resume && resumeT >= RESUME_SETTLE -> MountReason.RESUME
            offFor >= MOVED_AFTER -> MountReason.MOVED
            else -> null
        }
        val needStill = if (stopped == true) 1.0 else 2.0
        wants = if (reason != null && !collecting && cool <= 0 && stillFor >= needStill) reason else null
        holding = frame == null || collecting || resume || offFor >= MOVED_AFTER || (noisy && movingFor <= TRUST_AFTER)
    }
}
