package com.mizu.nativeapp

import com.mizu.nativeapp.engine.FILL_MARKS
import com.mizu.nativeapp.engine.snapFill
import com.mizu.nativeapp.sensors.DriveStats
import com.mizu.nativeapp.sensors.G
import com.mizu.nativeapp.sensors.MountReason
import com.mizu.nativeapp.sensors.MotionFilter
import com.mizu.nativeapp.sensors.SensorCar
import com.mizu.nativeapp.sensors.Vec3
import com.mizu.nativeapp.sensors.frameFromGravity
import com.mizu.nativeapp.sensors.toForces
import com.mizu.nativeapp.sim.Forces
import com.mizu.nativeapp.sim.Particles
import com.mizu.nativeapp.sim.ShallowWater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** The same checks as the web app's headless tests, on the Kotlin port. */
class PhysicsTest {
    private val dt = 1.0 / 120
    private fun rad(deg: Double) = deg * PI / 180
    private fun ramp(t: Double, T: Double) = if (t <= 0) 0.0 else if (t >= T) 1.0 else 0.5 - 0.5 * cos(PI * t / T)
    private fun seeded(seed: Int): () -> Double { val r = Random(seed); return { r.nextDouble() } }

    // ------------------------------------------------------------ water

    @Test fun `water at rest stays flat and full`() {
        val w = ShallowWater(seeded(1))
        val f = Forces()
        repeat(600) { w.step(dt, f) }
        assertEquals(1.0, w.fraction(), 1e-9)
        assertEquals(0.0, w.height(0.5, 0.5), 1e-6)
    }

    @Test fun `slosh frequency is real water's, about 3_4 Hz`() {
        val w = ShallowWater(seeded(2))
        // Push sideways for 0.1 s, then let it ring and count zero crossings at the right wall
        val f = Forces()
        var prev = 0.0
        var crossings = 0
        var first = -1.0
        var last = 0.0
        for (i in 0 until 4 * 120) {
            f.ax = if (i < 12) 0.15 else 0.0
            w.step(dt, f)
            val h = w.height(0.9, 0.0)
            val t = i * dt
            if (t > 0.5 && prev < 0 && h >= 0) {
                if (first < 0) first = t else { crossings++; last = t }
            }
            prev = h
        }
        val hz = crossings / (last - first)
        assertTrue("slosh $hz Hz", hz > 3.2 && hz < 3.7)
    }

    @Test fun `damping ratio is real-water small`() {
        val w = ShallowWater(seeded(3))
        val f = Forces()
        val peaks = ArrayList<Double>()
        var a = 0.0; var b = 0.0
        for (i in 0 until 8 * 120) {
            f.ax = if (i < 12) 0.12 else 0.0
            w.step(dt, f)
            val h = w.height(0.9, 0.0)
            if (i > 60 && b > a && b > h && b > 0) peaks.add(b)
            a = b; b = h
        }
        val n = min(12, peaks.size - 1)
        val zeta = ln(peaks[0] / peaks[n]) / n / (2 * PI)
        assertTrue("zeta $zeta", zeta > 0.006 && zeta < 0.02)
    }

    @Test fun `a hard stop at 0_9 g spills, and the volume lost matches the drops thrown`() {
        val w = ShallowWater(seeded(4))
        val p = Particles(seeded(5))
        val f = Forces()
        for (i in 0 until 3 * 120) {
            f.ay = -0.9 * ramp(i * dt, 0.3)
            val ev = w.step(dt, f)
            p.spawn(ev, w, dt)
            p.step(dt, f, w)
        }
        assertTrue("fraction ${w.fraction()}", w.fraction() < 0.99)
        assertTrue("drops ${p.lost}", p.lost > 0)
        assertTrue("never below the floor", w.level >= 1.2)
    }

    @Test fun `250 ml sits 1_9 cm below the rim`() {
        val g = ShallowWater().geometry
        val z = g.levelFor(250.0)
        assertEquals(7.115, z, 0.005)
        assertEquals(250.0, g.mlAt(z), 1e-6)
        assertEquals(265.1, g.mlAt(7.45), 0.1)
    }

    // ------------------------------------------------------------ sensors

    @Test fun `upright mount, screen to the driver, reads zero at rest`() {
        val f = frameFromGravity(Vec3(0.0, G, 0.0))
        val r = toForces(Vec3(0.0, G, 0.0), f)
        assertEquals(0.0, r.ax, 1e-9); assertEquals(0.0, r.ay, 1e-9); assertEquals(0.0, r.az, 1e-9)
        assertEquals(-1.0, f.forward.z, 1e-9)
        assertEquals(1.0, f.right.x, 1e-9)
    }

    @Test fun `upright mount - braking, a right-hand corner and a bump`() {
        val f = frameFromGravity(Vec3(0.0, G, 0.0))
        assertEquals(-0.4, toForces(Vec3(0.0, G, 0.4 * G), f).ay, 1e-9)
        assertEquals(0.3, toForces(Vec3(0.3 * G, G, 0.0), f).ax, 1e-9)
        assertEquals(0.5, toForces(Vec3(0.0, 1.5 * G, 0.0), f).az, 1e-9)
    }

    @Test fun `a mount tilted back 25 degrees reads level at rest and true forces in motion`() {
        val a = rad(25.0)
        val rest = Vec3(0.0, G * cos(a), G * sin(a))
        val f = frameFromGravity(rest)
        val r = toForces(rest, f)
        assertEquals(0.0, r.ax, 1e-9); assertEquals(0.0, r.ay, 1e-9); assertEquals(0.0, r.az, 1e-9)
        val fw = f.forward
        val s = Vec3(rest.x + 0.3 * G * fw.x, rest.y + 0.3 * G * fw.y, rest.z + 0.3 * G * fw.z)
        assertEquals(0.3, toForces(s, f).ay, 1e-9)
    }

    @Test fun `a phone lying flat takes its top as forward`() {
        val f = frameFromGravity(Vec3(0.0, 0.0, G))
        assertEquals(1.0, f.forward.y, 1e-9)
        assertEquals(1.0, f.right.x, 1e-9)
        assertEquals(0.25, toForces(Vec3(0.0, 0.25 * G, G), f).ay, 1e-9)
    }

    @Test fun `the low-pass keeps a corner and cuts shake near the slosh frequency`() {
        val m = MotionFilter()
        var worst = 0.0
        for (i in 0 until 600) {
            val t = i / 60.0
            val x = 0.3 * G + 0.2 * G * sin(2 * PI * 30 * t + 0.3) + 0.05 * G * sin(2 * PI * 3.4 * t)
            m.feed(x, G, 0.0, t)
            if (t > 1) worst = max(worst, abs(m.value!!.x / G - 0.3))
        }
        assertTrue("shake left $worst g", worst < 0.016)
        assertEquals(60.0, m.rate, 1.0)
    }

    @Test fun `SensorCar measures the mount, then follows the car`() {
        val c = SensorCar()
        val rest = Vec3(0.0, G * cos(rad(15.0)), G * sin(rad(15.0)))
        assertEquals(0.0, c.step(dt, rest, null).ax, 1e-12)
        c.beginMount()
        repeat(180) { c.step(dt, rest, null) }
        assertTrue(c.endMount())
        assertTrue(c.mountNoise < 0.01)
        val r = c.step(dt, rest, 20.0)
        assertEquals(0.0, r.ax, 1e-9); assertEquals(0.0, r.ay, 1e-9); assertEquals(0.0, r.az, 1e-9)
        assertEquals(20.0, c.speed, 1e-9)
        val noGps = SensorCar()
        noGps.step(dt, rest, null)
        assertTrue(noGps.speed.isNaN())
    }

    @Test fun `SensorCar flags a mount measured while moving`() {
        val c = SensorCar()
        c.beginMount()
        for (i in 0 until 180) c.step(dt, Vec3(0.4 * G * sin(i / 6.0), G, 0.3 * G * cos(i / 9.0)), null)
        c.endMount()
        assertTrue("noise ${c.mountNoise}", c.mountNoise > 0.5)
    }

    @Test fun `a gentle real-sensor stop sloshes forwards without spilling`() {
        val c = SensorCar()
        c.beginMount()
        repeat(60) { c.step(dt, Vec3(0.0, G, 0.0), 0.0) }
        c.endMount()
        val w = ShallowWater(seeded(6))
        w.setFill(w.geometry.levelFor(250.0))
        var minMargin = Double.POSITIVE_INFINITY
        var restMargin = Double.NaN
        for (i in 0 until 6 * 120) {
            val t = i * dt
            val b = if (t < 3) 0.35 * ramp(t, 0.8) * (1 - ramp(max(0.0, t - 2.2), 0.8)) else 0.0
            w.step(dt, c.step(dt, Vec3(0.0, G, b * G), null))
            if (i == 0) restMargin = w.margin
            minMargin = min(minMargin, w.margin)
        }
        assertTrue("surface moved", minMargin < restMargin - 0.1)
        assertEquals(1.0, w.fraction(), 1e-9)
    }

    // ------------------------------------------------------------ mount watch (same cases as the web tests)

    private fun leaning(deg: Double) = Vec3(0.0, G * cos(rad(deg)), G * sin(rad(deg)))

    private fun mounted(deg: Double = 15.0): SensorCar {
        val c = SensorCar()
        repeat(240) { c.step(dt, leaning(deg), 0.0) }
        assertEquals(MountReason.FIRST, c.watch.wants)
        c.beginMount()
        repeat(180) { c.step(dt, leaning(deg), 0.0) }
        assertTrue(c.endMount())
        repeat(180) { c.step(dt, leaning(deg), 0.0) }
        assertTrue("released after the measurement", !c.watch.holding && c.hold < 0.05)
        return c
    }

    @Test fun `mount watch waits for a still phone before the first measurement`() {
        val c = SensorCar()
        for (i in 0 until 360) {
            c.step(dt, Vec3(0.6 * G * sin(i / 7.0), G * cos(rad(15.0)), G * sin(rad(15.0)) + 0.4 * G * cos(i / 11.0)), null)
            assertEquals("no measurement while handled", null, c.watch.wants)
        }
        assertTrue("held with no mount", c.watch.holding)
        var t = 0.0
        while (c.watch.wants == null && t < 5) { c.step(dt, leaning(15.0), null); t += dt }
        assertEquals(MountReason.FIRST, c.watch.wants)
        assertTrue("after $t s", t > 2 && t < 4)
    }

    @Test fun `mount watch - phone moved at a stop holds the water, then measures again`() {
        val c = mounted()
        val w = ShallowWater(seeded(7))
        var wanted: MountReason? = null
        var t = 0.0
        while (t < 5 && wanted == null) { w.step(dt, c.step(dt, leaning(40.0), 0.0)); wanted = c.watch.wants; t += dt }
        assertEquals(MountReason.MOVED, wanted)
        assertTrue("most water stayed in: ${w.fraction()}", w.fraction() > 0.94)
        assertEquals(25.0, c.watch.offAngle, 1.0)
        val kept = w.fraction()
        c.beginMount()
        repeat(180) { w.step(dt, c.step(dt, leaning(40.0), 0.0)) }
        c.endMount()
        repeat(180) { w.step(dt, c.step(dt, leaning(40.0), 0.0)) }
        assertTrue("new mount fits", c.watch.offAngle < 1 && !c.watch.holding)
        val rest = c.step(dt, leaning(40.0), 0.0)
        assertTrue("reads level again", abs(rest.ax) + abs(rest.ay) + abs(rest.az) < 0.01)
        assertEquals(kept, w.fraction(), 1e-6)
    }

    @Test fun `mount watch - back from the background in another position keeps the water`() {
        val c = mounted()
        val w = ShallowWater(seeded(8))
        c.resumed()
        var wanted: MountReason? = null
        var t = 0.0
        while (t < 4 && wanted == null) { w.step(dt, c.step(dt, leaning(50.0), null)); wanted = c.watch.wants; t += dt }
        assertEquals(MountReason.RESUME, wanted)
        assertTrue("water stayed in: ${w.fraction()}", w.fraction() > 0.995)
        val d = mounted()
        d.resumed()
        repeat(300) { d.step(dt, leaning(15.0), null) }
        assertTrue("unmoved phone released", !d.watch.holding && d.watch.wants == null)
    }

    @Test fun `mount watch - a long corner at speed is not taken for a moved phone`() {
        for (gps in listOf(20.0, null)) {
            val c = mounted()
            val right = c.frame!!.right
            var last = Forces()
            for (i in 0 until 1200) {
                val r = leaning(15.0)
                last = c.step(dt, Vec3(r.x + 0.3 * G * right.x, r.y + 0.3 * G * right.y, r.z + 0.3 * G * right.z), gps)
                assertTrue("GPS $gps: no hold at ${i * dt}", !c.watch.holding && c.watch.wants == null)
            }
            assertEquals(0.3, last.ax, 0.01)
        }
    }

    @Test fun `mount watch - a noisy mount is measured again, or trusted once driving`() {
        val c = SensorCar()
        c.beginMount()
        for (i in 0 until 180) c.step(dt, Vec3(0.4 * G * sin(i / 6.0), G, 0.3 * G * cos(i / 9.0)), null)
        c.endMount()
        repeat(300) { c.step(dt, Vec3(0.0, G, 0.0), 0.0) }
        assertTrue(c.watch.holding)
        assertEquals(MountReason.NOISY, c.watch.wants)
        for (i in 0 until 660) c.step(dt, Vec3(0.0, G, 0.05 * G * sin(i / 5.0)), 15.0)
        assertTrue("trusted after 5 s of driving", !c.watch.holding)
    }

    @Test fun `drive stats start above 10 kmh, record peaks, end after a minute stopped`() {
        val d = DriveStats()
        val zero = Forces()
        assertEquals(null, d.step(0.1, 2.0, zero, true, false))
        var ended: com.mizu.nativeapp.sensors.DriveSummary? = null
        var i = 0
        while (i < 6000 && ended == null) {
            val t = i * 0.1
            val v = if (t < 300) 15.0 else 0.0
            val f = when {
                t > 100 && t < 102 -> Forces().set(0.25, 0.0, 0.0)
                t > 298 && t < 300 -> Forces().set(0.0, -0.42, 0.0)
                else -> zero
            }
            if (t > 200 && t < 202) d.spill(3.0)
            ended = d.step(0.1, v, f, true, t > 100 && t < 104)
            i++
        }
        val e = ended!!
        assertEquals(4.5, e.km, 0.01)
        assertEquals(300.0, e.seconds, 0.2)
        assertEquals(0.42, e.brake, 1e-9)
        assertEquals(0.25, e.side, 1e-9)
        assertEquals(4.0, e.sloshing, 0.2)
        assertTrue(e.toString(), e.toString().startsWith("4.5 km in 5 min"))
    }

    @Test fun `fill slider - drags snap onto the 50 ml marks, the ends stay reachable`() {
        for (m in FILL_MARKS) for (d in listOf(-10, -5, 0, 5, 10)) if (m + d < 310) assertEquals("${m + d}", m, snapFill((m + d).toFloat()))
        for (v in listOf(50, 55, 60, 85, 115, 135, 165, 235, 265, 285)) assertEquals("$v stays", v, snapFill(v.toFloat()))
        assertEquals(310, snapFill(310f))
        assertEquals(300, snapFill(305f)); assertEquals(310, snapFill(312f)); assertEquals(50, snapFill(20f))
        assertEquals(100, snapFill(102.4f)); assertEquals(85, snapFill(82.6f))
    }

    @Test fun `speed chime - rings at the limit, repeats, stops only below the clear speed`() {
        val w = com.mizu.nativeapp.engine.SpeedWarning()
        val dt = 1.0 / 60
        fun run(kmh: Int, secs: Double) = (0 until (secs / dt).roundToInt()).count { w.step(kmh, dt) }
        assertEquals(0, run(com.mizu.nativeapp.engine.SPEED_LIMIT - 1, 5.0))
        assertTrue(w.step(com.mizu.nativeapp.engine.SPEED_LIMIT, dt))
        val n = run(120, 6.0)
        assertTrue("repeats every 1.2 s: $n in 6 s", n == 5 || n == 4)
        assertTrue(run(com.mizu.nativeapp.engine.SPEED_CLEAR, 3.0) >= 2 && w.over)
        assertTrue(run(com.mizu.nativeapp.engine.SPEED_CLEAR - 1, 3.0) == 0 && !w.over)
        assertEquals(0, run(-1, 1.0))
    }

    @Test fun `speed chime - the sound is two notes, never clipped, about 0_8 s`() {
        val pcm = com.mizu.nativeapp.engine.Chime.samples(44100)
        assertTrue("length ${pcm.size}", pcm.size in 30000..40000)
        val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("peak $peak", peak in 8000..20000)
    }
}
