package com.mizu.nativeapp.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * The water: a shallow-water solver on a staggered 40 × 40 grid over the cup's
 * opening ("virtual pipes"). The same model as the web app's v2
 * (app/src/sim/shallowWater.ts), ported line for line, with the same constants.
 *
 * Calibrated to real water in a 7.6 cm paper cup:
 *  - Slosh 3.43 Hz: deep-water first mode, ω² = g·k·tanh(k·h), k = 1.841/R.
 *  - Damping ratio ≈ 0.01 for small sloshes, ≈ 0.013 for big ones.
 *  - Spill: sharp-crested weir, q = ⅔·Cd·√(2g)·H^1.5 with Cd ≈ 0.6, so k ≈ 0.4.
 */
class ShallowWater(private val random: () -> Double = { Random.nextDouble() }) {
    val geometry = CupGeometry(rTop = 4.0, rBottom = 2.9, height = 9.0)

    /** The fill the cup starts at and refills to, cm above the floor. */
    var fullLevel = 7.45
        private set
    /** Mean surface height above the cup floor, cm. */
    var level = fullLevel
        private set
    /** Gravity the water currently feels, in g. */
    var gEff = 1.0
        private set
    /** Distance from the highest point of the surface to the rim, cm (negative while spilling). */
    var margin = 0.0
        private set

    /** Surface displacement per cell, cm. Mean over the cup is kept at 0. */
    private val eta = FloatArray(N * N)
    /** Face velocities, cm/s. ux[idx] = face between idx and idx+1; uy[idx] = idx and idx+N. */
    private val ux = FloatArray(N * N)
    private val uy = FloatArray(N * N)
    private val qx = FloatArray(N * N)
    private val qy = FloatArray(N * N)
    private var prevAz = 0.0
    /** Highest surface displacement after the last step, cm (sets the substep count). */
    private var maxEta = 0.0
    /** Overflow per angle bin this step. */
    private val spillBins = DoubleArray(SPILL_SAMPLES)
    private val events = ArrayList<SpillEvent>(SPILL_SAMPLES)
    private val eventPool = Array(SPILL_SAMPLES) { SpillEvent() }

    fun radiusAt(z: Double) = geometry.radiusAt(z)

    /** Change how much water is in the cup now, cm above the floor; this becomes the new full. Waves carry on. */
    fun setFill(level: Double) {
        fullLevel = level
        this.level = level
    }

    /** Remaining water as a fraction of a full cup. */
    fun fraction() = geometry.mlAt(level) / geometry.mlAt(fullLevel)

    fun reset() {
        level = fullLevel
        settle()
        prevAz = 0.0
    }

    /** Calm the surface without changing how much water is left. */
    fun settle() {
        maxEta = 0.0
        eta.fill(0f)
        ux.fill(0f)
        uy.fill(0f)
    }

    /** Surface displacement from `level` at (u, w), cm. u across (−1 left … 1 right), w along the car (−1 driver … 1 front). */
    fun height(u: Double, w: Double): Double {
        val fx = min(N - 1.001, max(0.0, (u + EXT) / DX - 0.5))
        val fy = min(N - 1.001, max(0.0, (w + EXT) / DX - 0.5))
        val i = floor(fx).toInt()
        val j = floor(fy).toInt()
        val tx = fx - i
        val ty = fy - j
        val a = j * N + i
        val top = eta[a] + (eta[a + 1] - eta[a]) * tx
        val bot = eta[a + N] + (eta[a + N + 1] - eta[a + N]) * tx
        return top + (bot - top) * ty
    }

    /** Drop a gaussian bump onto the surface, then re-centre it so no water is created. */
    fun disturb(u: Double, w: Double, amp: Double, radius: Double) {
        val r2 = radius * radius
        for (idx in INNER) {
            val du = CU[idx] - u
            val dw = CW[idx] - w
            val d2 = du * du + dw * dw
            if (d2 < 9 * r2) eta[idx] += (amp * exp(-d2 / r2)).toFloat()
        }
        recentre()
    }

    /** Keep mean(eta) at 0: `level` alone says how much water is in the cup. */
    private fun recentre() {
        var mean = 0.0
        for (n in INNER.indices) mean += eta[INNER[n]]
        mean /= INNER.size
        val m = mean.toFloat()
        for (n in INNER.indices) eta[INNER[n]] -= m
    }

    /** One physics step. The returned list is reused: read it before the next step. */
    fun step(dt: Double, f: Forces): List<SpillEvent> {
        val gEff = max(0.03, 1 + f.az)
        this.gEff = gEff
        val r = radiusAt(level)
        val dxp = DX * r // cell size, cm
        val gp = gEff * G_CM
        val k1 = 1.841 / r // first sloshing mode of a cylinder
        val he = tanh(k1 * level) / k1 * TUNE_FREQ_SCALE * TUNE_FREQ_SCALE
        val axc = f.ax * G_CM * TUNE_PUSH
        val ayc = f.ay * G_CM * TUNE_PUSH

        val lo = he * 0.25
        val hi = he * 3
        // Substeps from the fastest wave actually present: the deepest column seen last
        // step (plus 10%). Calm water needs fewer substeps than a violent slosh.
        val dMax = min(hi, max(he, he + TUNE_NONLINEAR * maxEta))
        val c = sqrt(gp * dMax) * 1.1
        val subs = min(16, max(1, ceil(dt / (CFL * dxp / c)).toInt()))
        val h = dt / subs

        // The hot loop (about 16 000 cell updates a step, 120 steps a second): single
        // precision like the arrays, every constant worked out once, the arrays in locals.
        // Double maths with a conversion on every read cost the phone about 0.85 ms a step.
        val e = eta; val uxs = ux; val uys = uy; val qxs = qx; val qys = qy
        val xf = XF; val yf = YF; val inner = INNER
        val push = (h * gp / dxp).toFloat()
        val bx = (h * axc).toFloat()
        val by = (h * ayc).toFloat()
        val damp = (1 + h * TUNE_DAMP).toFloat()
        val drag = (h * TUNE_DRAG).toFloat()
        val heF = he.toFloat()
        val nl = TUNE_NONLINEAR.toFloat()
        val loF = lo.toFloat()
        val hiF = hi.toFloat()
        val k = (h / dxp).toFloat()
        repeat(subs) {
            // Momentum: pressure gradient plus the car's pseudo-force, with friction
            for (n in xf.indices) {
                val a = xf[n]
                val ea = e[a]
                val eb = e[a + 1]
                var v = uxs[a] - push * (eb - ea) - bx
                v /= damp + drag * abs(v)
                uxs[a] = v
                val d = heF + nl * (if (v > 0) ea else eb)
                qxs[a] = v * (if (d < loF) loF else if (d > hiF) hiF else d)
            }
            for (n in yf.indices) {
                val a = yf[n]
                val ea = e[a]
                val eb = e[a + N]
                var v = uys[a] - push * (eb - ea) - by
                v /= damp + drag * abs(v)
                uys[a] = v
                val d = heF + nl * (if (v > 0) ea else eb)
                qys[a] = v * (if (d < loF) loF else if (d > hiF) hiF else d)
            }
            // Continuity: closed walls have q = 0 (those faces are never written)
            for (n in inner.indices) {
                val i = inner[n]
                e[i] -= k * (qxs[i] - qxs[i - 1] + qys[i] - qys[i - N])
            }
        }

        // Vertical shocks scatter ripples
        val jz = (f.az - prevAz) / dt
        prevAz = f.az
        val jzAbs = abs(jz)
        if (jzAbs > 2.5 && random() < jzAbs * dt * 0.9) {
            val rr = sqrt(random()) * 0.7
            val t = random() * PI * 2
            disturb(rr * cos(t), rr * sin(t), sign(jz) * -min(0.22, jzAbs * 0.012), 0.16)
        }
        if (random() < abs(f.az) * dt * 5) {
            val rr = sqrt(random()) * 0.85
            val t = random() * PI * 2
            disturb(rr * cos(t), rr * sin(t), (random() - 0.5) * 0.05, 0.1)
        }

        // --- spill: water above the rim leaves the wall cells -------------------
        // When the car goes light, water climbs the walls: the effective rim drops.
        val rim = geometry.height - max(0.0, 0.5 - gEff) * 3.5
        // Spill events come from the same cells that lose the water, binned by angle,
        // so every drop of lost water shows up as a spill (and nothing else does).
        spillBins.fill(0.0)
        var removed = 0.0
        var maxZ = Double.NEGATIVE_INFINITY
        for (n in RIM.indices) {
            val i = RIM[n]
            val z = level + eta[i]
            if (z > maxZ) maxZ = z
            val o = z - rim
            if (o <= 0) continue
            val d = o * min(1.0, TUNE_SPILL_K * sqrt(2 * gp * o) * dt / dxp)
            eta[i] -= d.toFloat()
            removed += d
            val b = RIM_BIN[i]
            if (o > spillBins[b]) spillBins[b] = o
        }
        // Hard limits for violent inputs: no crest far above the rim, no trough below
        // the cup floor. Clamping moves water around but never adds or removes it.
        val top = (rim + 0.4 - level).toFloat()
        val floorZ = (-level * 0.95).toFloat()
        var clamped = removed > 0
        var maxE = 0f
        for (n in INNER.indices) {
            val i = INNER[n]
            if (eta[i] > top) { eta[i] = top; clamped = true }
            else if (eta[i] < floorZ) { eta[i] = floorZ; clamped = true }
            if (eta[i] > maxE) maxE = eta[i]
        }
        maxEta = maxE.toDouble()
        if (clamped) {
            // Only what went over the rim leaves the cup. Whatever the clamps added or
            // cut is spread evenly over every cell, so volume is exact.
            level = max(1.2, level - removed / INNER.size)
            recentre()
        }
        for (k in OUT_IDX.indices) eta[OUT_IDX[k]] = eta[OUT_SRC[k]]

        events.clear()
        for (b in 0 until SPILL_SAMPLES) if (spillBins[b] > 0) {
            val e = eventPool[events.size]
            e.angle = (b + 0.5) / SPILL_SAMPLES * PI * 2
            e.amount = spillBins[b]
            events.add(e)
        }
        margin = rim - maxZ
        return events
    }

    companion object {
        const val N = 40
        private const val EXT = 1.1
        private const val DX = 2 * EXT / N
        const val SPILL_SAMPLES = 72

        // Tuning, as in the web app's TUNE defaults
        /** Scales the slosh frequency. 1 = physical. */
        private const val TUNE_FREQ_SCALE = 1.0
        /** Linear velocity damping, 1/s (boundary-layer friction). ζ ≈ damp / (2·ω). */
        private const val TUNE_DAMP = 0.4
        /** Quadratic drag, 1/cm. Large sloshes lose energy faster, like breaking. */
        private const val TUNE_DRAG = 0.015
        /** How much the local depth changes the wave speed (0 = linear, 1 = full shallow water). */
        private const val TUNE_NONLINEAR = 0.45
        /** Weir discharge coefficient for water going over the rim. */
        private const val TUNE_SPILL_K = 0.4
        /** Multiplies the car's push on the water (1 = physical). */
        private const val TUNE_PUSH = 1.0
        /** Courant number per substep. */
        private const val CFL = 0.45

        private fun cell(i: Int) = -EXT + (i + 0.5) * DX

        // The grid's fixed layout, shared by every ShallowWater, built once.
        private val CU = DoubleArray(N * N)
        private val CW = DoubleArray(N * N)
        private val INNER: IntArray
        private val XF: IntArray
        private val YF: IntArray
        private val RIM: IntArray
        private val RIM_BIN = IntArray(N * N)
        private val OUT_IDX: IntArray
        private val OUT_SRC: IntArray

        init {
            val mask = BooleanArray(N * N)
            val inner = ArrayList<Int>()
            for (j in 0 until N) for (i in 0 until N) {
                val idx = j * N + i
                val u = cell(i)
                val w = cell(j)
                CU[idx] = u
                CW[idx] = w
                if (u * u + w * w <= 1) {
                    mask[idx] = true
                    inner.add(idx)
                }
            }
            val xf = ArrayList<Int>()
            val yf = ArrayList<Int>()
            val rim = ArrayList<Int>()
            for (idx in inner) {
                if (mask[idx + 1]) xf.add(idx)
                if (mask[idx + N]) yf.add(idx)
                if (!mask[idx - 1] || !mask[idx + 1] || !mask[idx - N] || !mask[idx + N]) rim.add(idx)
            }
            // Angle bin of each rim cell, for spill events
            for (r in rim) {
                val a = (atan2(CW[r], CU[r]) + PI * 2) % (PI * 2)
                RIM_BIN[r] = min(SPILL_SAMPLES - 1, floor(a / (PI * 2) * SPILL_SAMPLES).toInt())
            }
            // Every cell outside the cup copies its nearest rim cell, so sampling near the wall is smooth
            val outIdx = ArrayList<Int>()
            val outSrc = ArrayList<Int>()
            for (idx in 0 until N * N) {
                if (mask[idx]) continue
                var best = -1
                var bd = Double.POSITIVE_INFINITY
                for (r in rim) {
                    val du = CU[r] - CU[idx]
                    val dw = CW[r] - CW[idx]
                    val d = du * du + dw * dw
                    if (d < bd) { bd = d; best = r }
                }
                outIdx.add(idx)
                outSrc.add(best)
            }
            INNER = inner.toIntArray()
            XF = xf.toIntArray()
            YF = yf.toIntArray()
            RIM = rim.toIntArray()
            OUT_IDX = outIdx.toIntArray()
            OUT_SRC = outSrc.toIntArray()
        }
    }
}
