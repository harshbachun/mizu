package com.mizu.nativeapp.sim

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Height of the console surface around the cup holder, cm above the cup floor. */
const val Z_CONSOLE = 2.0
const val HOLDER_PAD = 0.45

class Drop {
    var x = 0.0; var y = 0.0; var z = 0.0
    var vx = 0.0; var vy = 0.0; var vz = 0.0
    var size = 0.0
    var mode = Mode.AIR
    var life = 1.0

    enum class Mode { AIR, RUNNER, SPLAT }
}

/** Droplets thrown over the rim, drips running down the wall, and splashes on the console. */
class Particles(private val random: () -> Double = { Random.nextDouble() }) {
    val drops = ArrayList<Drop>(MAX)
    private val pool = ArrayDeque<Drop>()
    /** Seconds since water last left the cup. */
    var sinceSpill = Double.POSITIVE_INFINITY
        private set
    /** Drops lost since reset. */
    var lost = 0
        private set

    fun reset() {
        pool.addAll(drops)
        drops.clear()
        sinceSpill = Double.POSITIVE_INFINITY
        lost = 0
    }

    fun spawn(events: List<SpillEvent>, water: ShallowWater, dt: Double) {
        if (events.isNotEmpty()) sinceSpill = 0.0
        val g = water.geometry
        for (e in events) {
            val expected = e.amount * dt * 200
            var n = floor(expected).toInt() + if (random() < expected % 1) 1 else 0
            while (n-- > 0 && drops.size < MAX) {
                lost++
                val phi = e.angle + (random() - 0.5) * 0.12
                val cx = cos(phi)
                val cy = sin(phi)
                val runner = random() < 0.3
                val out = 12 + random() * 30 + e.amount * 40
                val r = g.rTop + if (runner) 0.08 else 0.2
                val d = pool.removeLastOrNull() ?: Drop()
                d.x = cx * r
                d.y = cy * r
                d.z = g.height + if (runner) -0.1 else 0.1
                d.vx = cx * out + (random() - 0.5) * 10
                d.vy = cy * out + (random() - 0.5) * 10
                d.vz = if (runner) -4.0 else 8 + random() * 26
                d.size = 0.1 + random() * 0.16 + min(0.12, e.amount * 0.3)
                d.mode = if (runner) Drop.Mode.RUNNER else Drop.Mode.AIR
                d.life = 1.0
                drops.add(d)
            }
        }
    }

    fun step(dt: Double, f: Forces, water: ShallowWater) {
        sinceSpill += dt
        val holder = water.radiusAt(Z_CONSOLE) + HOLDER_PAD
        // Slowed slightly so the eye can follow a drop
        val k = 0.6 * G_CM
        val axL = -f.ax * k
        val ayL = -f.ay * k
        val azL = -(1 + f.az) * k
        val h = water.geometry.height
        // Compact in place: this runs 120 times a second
        var n = 0
        for (i in drops.indices) {
            val d = drops[i]
            if (keep(d, dt, f, water, holder, axL, ayL, azL, h)) drops[n++] = d else pool.addLast(d)
        }
        while (drops.size > n) drops.removeAt(drops.size - 1)
    }

    private fun keep(d: Drop, dt: Double, f: Forces, water: ShallowWater, holder: Double, axL: Double, ayL: Double, azL: Double, h: Double): Boolean {
        if (d.mode == Drop.Mode.SPLAT) {
            d.life -= dt / 4
            return d.life > 0
        }
        if (d.mode == Drop.Mode.RUNNER) {
            d.z -= (6 + 10 * max(0.0, 1 + f.az)) * dt
            val phi = atan2(d.y, d.x) + -f.ax * 0.6 * dt
            val r = water.radiusAt(d.z) + 0.06
            d.x = cos(phi) * r
            d.y = sin(phi) * r
            return d.z > Z_CONSOLE
        }
        d.vx += axL * dt
        d.vy += ayL * dt
        d.vz += azL * dt
        d.x += d.vx * dt
        d.y += d.vy * dt
        d.z += d.vz * dt
        val rxy = hypot(d.x, d.y)
        // Fell back in through the opening: it rejoins the water
        if (d.z < h && rxy < water.radiusAt(d.z) - 0.05) return false
        // Hit the outside of the wall: runs down it
        if (d.z < h && d.z > Z_CONSOLE && rxy < water.radiusAt(d.z) + 0.05) {
            d.mode = Drop.Mode.RUNNER
            return true
        }
        if (d.z <= Z_CONSOLE) {
            if (rxy <= holder) return false
            d.z = Z_CONSOLE
            d.mode = Drop.Mode.SPLAT
            d.size *= 2 + random()
            return true
        }
        return d.z > -20 && rxy < 40
    }

    companion object {
        const val MAX = 500
    }
}
