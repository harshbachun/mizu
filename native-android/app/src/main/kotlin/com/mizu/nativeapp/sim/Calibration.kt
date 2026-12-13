package com.mizu.nativeapp.sim

import kotlin.math.exp
import kotlin.math.min

/** Seconds for a new offset to blend in. An instant change would hit the water like a step. */
private const val BLEND = 0.35

/**
 * The 1.5 s "keep still" phase. With real sensors the mount frame, measured
 * over the same time (see SensorCar), is what makes rest read zero, so no
 * force offset is captured by default (`captureOffset = false`), exactly as
 * the web app runs in sensor mode.
 */
class Calibration(private val duration: Double = 1.5) {
    enum class Phase { IDLE, SAMPLING, DONE }

    /** Offset being applied now; eases towards `target`. */
    val offset = Forces()
    val target = Forces()
    var phase = Phase.IDLE
        private set
    var captureOffset = false
    /** 0..1 while sampling. */
    var progress = 0.0
        private set
    private val sum = Forces()
    private var n = 0
    private var t = 0.0
    private var doneFor = 0.0
    private val listeners = ArrayList<(Phase) -> Unit>()
    private val out = Forces()

    fun onPhase(fn: (Phase) -> Unit) { listeners.add(fn) }

    fun start() {
        sum.set(0.0, 0.0, 0.0)
        n = 0
        t = 0.0
        progress = 0.0
        set(Phase.SAMPLING)
    }

    /** Feed raw forces each physics step; returns the calibrated forces (reused object). */
    fun apply(raw: Forces, dt: Double): Forces {
        if (phase == Phase.SAMPLING) {
            sum.ax += raw.ax; sum.ay += raw.ay; sum.az += raw.az
            n++
            t += dt
            progress = min(1.0, t / duration)
            if (t >= duration) {
                if (captureOffset) target.set(sum.ax / n, sum.ay / n, sum.az / n) else target.set(0.0, 0.0, 0.0)
                doneFor = 1.4
                set(Phase.DONE)
            }
        } else if (phase == Phase.DONE) {
            doneFor -= dt
            if (doneFor <= 0) set(Phase.IDLE)
        }
        val k = 1 - exp(-dt / BLEND)
        offset.ax += (target.ax - offset.ax) * k
        offset.ay += (target.ay - offset.ay) * k
        offset.az += (target.az - offset.az) * k
        return out.set(raw.ax - offset.ax, raw.ay - offset.ay, raw.az - offset.az)
    }

    private fun set(p: Phase) {
        phase = p
        listeners.forEach { it(p) }
    }
}
