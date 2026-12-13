package com.mizu.nativeapp.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.mizu.nativeapp.sensors.SensorCar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Scene width in points; every screen draws the same 393-pt-wide scene. */
const val SCENE_W = 393f
private const val CX = SCENE_W / 2

/**
 * Pre-dawn mountain road through the windscreen. Everything here is outside
 * the car. A port of the web app's scenery.ts.
 */
class Scenery(private val dashTop: Float) {
    private class Star(val x: Float, val y: Float, val r: Float, val a: Float)

    /** Fixed star field, seeded as in the web app. */
    private val stars: List<Star> = run {
        var s = 7L
        fun rnd(): Float { s = (s * 16807) % 2147483647; return (s / 2147483647.0).toFloat() }
        List(46) { Star(rnd() * (SCENE_W + 160) - 80, rnd() * 220, 0.4f + rnd() * 0.9f, 0.25f + rnd() * 0.6f) }
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = Paint() // road rows: crisp, many of them
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val m = Matrix()
    private var theme: Theme? = null
    private lateinit var sky: LinearGradient
    private lateinit var ground: LinearGradient
    private lateinit var glow: RadialGradient
    private lateinit var roof: LinearGradient
    private val pillarL = Path().apply { moveTo(0f, 0f); lineTo(58f, 0f); lineTo(10f, dashTop - 30); lineTo(0f, dashTop - 20); close() }
    private val pillarR = Path().apply { moveTo(SCENE_W, 0f); lineTo(SCENE_W - 58, 0f); lineTo(SCENE_W - 10, dashTop - 30); lineTo(SCENE_W, dashTop - 20); close() }

    // Road rows, reused every frame
    private val rowY = FloatArray(160)
    private val rowC = FloatArray(160)
    private val rowHw = FloatArray(160)
    private val rowP = FloatArray(160)

    private fun shaders(t: Theme) {
        if (theme === t) return
        theme = t
        // Unit-length gradients, placed each frame with a local matrix
        sky = LinearGradient(0f, -250f, 0f, 4f, t.skyColors, t.skyStops, Shader.TileMode.CLAMP)
        ground = LinearGradient(0f, 0f, 0f, 1f, t.ground0, t.ground1, Shader.TileMode.CLAMP)
        val bottom = dashTop + 30
        glow = RadialGradient(CX, bottom + 10, 240f, intArrayOf(t.glow, t.glow.withAlpha(0.0)), floatArrayOf(10f / 240f, 1f), Shader.TileMode.CLAMP)
        roof = LinearGradient(0f, 0f, 0f, 70f, t.roof, t.roof.withAlpha(0.0), Shader.TileMode.CLAMP)
    }

    private fun ridge(x: Float, seed: Float, f: Float) =
        sin(x * f + seed) * 0.5f + sin(x * f * 2.3f + seed * 1.7f) * 0.28f + sin(x * f * 5.1f + seed * 0.3f) * 0.12f

    fun draw(c: Canvas, v: SensorCar, t: Theme, motion: Float) {
        shaders(t)
        val hy = 236f + ((-v.pitch * 46 + v.heave * 0.6) * motion).toFloat()
        c.save()
        c.rotate((-v.roll * 0.07 * motion * 180 / Math.PI).toFloat(), CX, hy)

        // Sky
        m.setTranslate(0f, hy)
        sky.setLocalMatrix(m)
        fill.alpha = 255
        fill.shader = sky
        c.drawRect(-120f, hy - 420, SCENE_W + 120, hy + 10, fill)
        fill.shader = null

        val drift = (v.heading * 6).toFloat()
        fill.color = 0xFFE8EEFF.toInt()
        val span = SCENE_W + 160
        for (s in stars) {
            val x = (((s.x - drift * 0.2f) % span) + span) % span - 80
            fill.alpha = (s.a * max(0f, 1 - s.y / 200) * t.stars * 255).toInt()
            if (fill.alpha > 0) c.drawCircle(x, hy - 250 + s.y, s.r, fill)
        }
        fill.alpha = 255

        // Mountains, two layers of parallax
        fun layer(base: Float, amp: Float, f: Float, seed: Float, off: Float, color: Int) {
            fill.color = color
            path.rewind()
            path.moveTo(-120f, hy + 2)
            var x = -120f
            while (x <= SCENE_W + 120) {
                path.lineTo(x, hy - base - amp * (0.6f + ridge(x + off, seed, f)))
                x += 5f
            }
            path.lineTo(SCENE_W + 120, hy + 2)
            path.close()
            c.drawPath(path, fill)
        }
        layer(34f, 30f, 0.011f, 1.3f, drift * 0.35f, t.mountainFar)
        layer(10f, 22f, 0.02f, 4.1f, drift * 0.9f, t.mountainNear)

        // Ground
        m.setScale(1f, dashTop + 40 - hy)
        m.postTranslate(0f, hy)
        ground.setLocalMatrix(m)
        fill.alpha = 255
        fill.shader = ground
        c.drawRect(-120f, hy, SCENE_W + 120, dashTop + 120, fill)
        fill.shader = null

        // Road
        val bottom = dashTop + 30
        var rows = 0
        var y = hy + 1
        while (y <= bottom && rows < rowY.size) {
            val p = (y - hy) / (bottom - hy)
            val curve = v.curve.toFloat()
            rowY[rows] = y
            rowC[rows] = CX + curve * 150 * (1 - p) * (1 - p) - curve * 10
            rowHw[rows] = 3 + 230 * p
            rowP[rows] = p
            rows++
            y += 2
        }
        fill.color = t.road
        path.rewind()
        for (i in 0 until rows) if (i == 0) path.moveTo(rowC[i] - rowHw[i], rowY[i]) else path.lineTo(rowC[i] - rowHw[i], rowY[i])
        for (i in rows - 1 downTo 0) path.lineTo(rowC[i] + rowHw[i], rowY[i])
        path.close()
        c.drawPath(path, fill)

        // Headlight pool
        if (Color.alpha(t.glow) > 0) {
            fill.alpha = 255
            fill.shader = glow
            c.drawRect(-120f, hy, SCENE_W + 120, bottom + 40, fill)
            fill.shader = null
        }

        // Edge lines, centre dashes, guard rail posts
        val dist = v.distance
        for (i in 0 until rows) {
            val p = rowP[i]
            val fade = min(1f, p * 5)
            val s = 5.0 / max(p, 0.01f) // metres ahead
            val cx = rowC[i]
            val hw = rowHw[i]
            val ry = rowY[i]
            rect.color = t.edge.withAlpha(0.55 * fade)
            val lw = 0.6f + 2.2f * p
            c.drawRect(cx - hw + 4 * p, ry, cx - hw + 4 * p + lw, ry + 2, rect)
            c.drawRect(cx + hw - 4 * p - lw, ry, cx + hw - 4 * p, ry + 2, rect)
            if (((s + dist) / 8) % 1 < 0.42) {
                val dw = 0.8f + 4.5f * p
                rect.color = t.dash.withAlpha(0.85 * fade)
                c.drawRect(cx - dw / 2, ry, cx + dw / 2, ry + 2, rect)
            }
            if (((s + dist) / 3.5) % 1 < 0.1) {
                rect.color = t.rail.withAlpha(0.5 * fade)
                val ph = 3 + 26 * p
                val x0 = cx + hw * 1.14f
                c.drawRect(x0, ry - ph, x0 + 0.8f + 2 * p, ry, rect)
            }
        }
        // Guard rail
        stroke.color = t.rail.withAlpha(0.45)
        stroke.strokeWidth = 1.2f
        path.rewind()
        for (i in 0 until rows) {
            val x = rowC[i] + rowHw[i] * 1.14f
            val yy = rowY[i] - (3 + 22 * rowP[i])
            if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
        }
        c.drawPath(path, stroke)
        c.restore()

        // Roof and A-pillars (part of the car, so not rotated)
        fill.alpha = 255
        fill.shader = roof
        c.drawRect(0f, 0f, SCENE_W, 70f, fill)
        fill.shader = null
        fill.color = t.pillar
        c.drawPath(pillarL, fill)
        c.drawPath(pillarR, fill)
    }
}
