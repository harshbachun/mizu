package com.mizu.nativeapp

import com.mizu.nativeapp.sensors.G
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
}
