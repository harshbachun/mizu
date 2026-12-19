package com.mizu.nativeapp.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RenderNode
import android.graphics.Shader
import com.mizu.nativeapp.sensors.SensorCar
import com.mizu.nativeapp.sim.Drop
import com.mizu.nativeapp.sim.HOLDER_PAD
import com.mizu.nativeapp.sim.Particles
import com.mizu.nativeapp.sim.ShallowWater
import com.mizu.nativeapp.sim.Z_CONSOLE
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Camera: orthographic, looking down at the cup from the driver's seat.
private const val CX = SCENE_W / 2
// The user's design of 19 Dec (from the web preview's design panel): cup 87 pt higher and
// 1.11× bigger, dash 58 pt higher (was 676, 27 px/cm and 392). Same numbers in renderer.ts.
private const val BASE_Y = 589f
const val S = 29.97f // px per cm
private val TILT = 38 * PI / 180
private val SIN = sin(TILT).toFloat()
private val COS = cos(TILT).toFloat()
const val DASH_TOP = 334f

// Water mesh (polar)
private const val NR = 18
private const val NA = 96
private const val LIP_SAMPLES = 72
/** cos and sin of each mesh angle, worked out once instead of 1 824 times a frame. */
private val COS_A = DoubleArray(NA) { cos(it.toDouble() / NA * PI * 2) }
private val SIN_A = DoubleArray(NA) { sin(it.toDouble() / NA * PI * 2) }

private const val INK = 0xFF1B2233.toInt()
private const val DEEP = 0xFF3F8FCF.toInt()
private const val MID = 0xFF6DB4E8.toInt()
private const val LIGHT = 0xFF9DD5F5.toInt()
private const val EDGE = 0xFF4F9DD8.toInt()
private const val SHINE = 0xFFE9F8FF.toInt()
private const val CUP_LIGHT = 0xFFFBF7EF.toInt()
private const val CUP = 0xFFEEE5D5.toInt()
private const val CUP_SHADE = 0xFFD8CCB6.toInt()
private const val CUP_SHADE2 = 0xFFC8B99F.toInt()

private fun rgba(r: Int, g: Int, b: Int, a: Double) = Color.argb((a * 255 + 0.5).toInt(), r, g, b)

/**
 * The scene, the cup and the water, drawn with Android's hardware-accelerated
 * Canvas. A port of the web app's renderer.ts; the look and the numbers are
 * the same. Coordinates are scene points: 393 across, the height follows the
 * screen.
 *
 * The water surface is a polar mesh of 18 × 96 quads, shaded flat
 * (cel-style) and painted back to front in one drawVertices call.
 */
class CupRenderer {
    /**
     * Debug and profile builds: parts to skip, for measuring their cost (1 scenery, 2 water layer,
     * 4 clip, 8 dash/holder/cup, 16 water, 32 HUD, 64 water base, 128 waterline, 256 reflections, 512 rim).
     */
    @Volatile var PERF = 0
    /** Scene height in points: the screen's height at 393 points across. */
    var sceneH = 852f
        private set
    /** 0..1: scales camera shake and body motion (0 when system animations are off). */
    var motion = 1f
    /** Settings → Scenery: the sky, road and windscreen; off, a plain backdrop in the roof's colour. */
    var scenery = true
    /** See-through cup: clear plastic walls, the whole water body visible. */
    var clear = false
        set(v) { if (field != v) { field = v; invalidateLayers() } }

    private val landscape = Scenery(DASH_TOP)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val plain = Paint() // drawVertices: no anti-aliasing, so neighbouring triangles leave no seams
    private val atop = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
    private val path = Path()
    private val oval = RectF()

    // Mesh buffers
    private val sx = FloatArray((NR + 1) * NA)
    private val sy = FloatArray((NR + 1) * NA)
    private val wx = FloatArray((NR + 1) * NA)
    private val wy = FloatArray((NR + 1) * NA)
    private val wz = FloatArray((NR + 1) * NA)
    private val fx = FloatArray(NA)
    private val fy = FloatArray(NA)
    /** Quads back to front (far side of the cup first). */
    private val order: IntArray
    private val verts = FloatArray(NR * NA * 12)
    private val vcols = IntArray(NR * NA * 6)
    private val bodyV = FloatArray(NA * 12)
    private val lineV = FloatArray(NA * 36)
    private val lineC = IntArray(NA * 18)
    private val lineNx = FloatArray(NA)
    private val lineNy = FloatArray(NA)
    private val linePaint = Paint()
    private var lineN = 0
    private var lineK = 0
    private var depthShade: LinearGradient? = null
    private var depthTop = 0f
    private var depthFloor = 0f
    private val bodyPaint = Paint() // no anti-aliasing: drawVertices
    private val overLip = DoubleArray(LIP_SAMPLES)
    private var tiltU = 0.0
    private var tiltV = 0.0

    // Built once per scene height
    private var dash: LinearGradient? = null
    private val dashPath = Path()
    private val dashLip = Path()
    private val consolePath = Path()
    private val trimFront = Path()
    private val trimLight = Path()
    private val body = Path()
    private val occl1 = Path()
    private val occl2 = Path()
    private val opening = Path()
    private val openingOval = RectF()
    private val box = RectF()
    private var cupShade: LinearGradient? = null
    private var openingFill: LinearGradient? = null
    private var holderTrim: LinearGradient? = null
    private var holderWell: LinearGradient? = null
    private var sideGrad: LinearGradient? = null
    private val streaks = ArrayList<Triple<LinearGradient, FloatArray, Float>>()
    private val hitRegion = Region()
    private var builtFor = -1f

    /** Device pixels per scene point: the scene is drawn scaled by this. */
    var zoom = 1f
    /**
     * Parts that never change between frames (dash and holder, the cup and console,
     * the see-through cup's front), drawn once into GPU layers and then only moved.
     * Drawn afresh each frame, their anti-aliased outlines were rasterised on the CPU
     * and uploaded again every frame: the head bob moved them by a fraction of a pixel.
     */
    private val backLayer = Layer("mizu-dash")
    private val cupLayer = Layer("mizu-cup")
    private val frontLayer = Layer("mizu-cup-front")
    private var layersH = -1f
    private var layersZoom = -1f
    private var layersTheme: Theme? = null

    private class Layer(name: String) {
        val node = RenderNode(name).apply { setUseCompositingLayer(true, null) }
        var top = 0f
        var valid = false
    }

    /** Draw `layer`, recording it with `draw` first if it's stale. Scene rows `top`..`bottom`. */
    private inline fun cached(c: Canvas, layer: Layer, top: Float, bottom: Float, draw: (Canvas) -> Unit) {
        if (!c.isHardwareAccelerated) { draw(c); return }
        val n = layer.node
        if (!layer.valid || !n.hasDisplayList()) {
            val t0 = floor(top * zoom) / zoom
            val wPx = ceil(SCENE_W * zoom).toInt()
            val hPx = ceil((bottom - t0) * zoom).toInt()
            n.setPosition(0, 0, wPx, hPx)
            val rc = n.beginRecording(wPx, hPx)
            rc.scale(zoom, zoom)
            rc.translate(0f, -t0)
            draw(rc)
            n.endRecording()
            layer.top = t0
            layer.valid = true
        }
        c.save()
        c.translate(0f, layer.top)
        c.scale(1 / zoom, 1 / zoom)
        c.drawRenderNode(n)
        c.restore()
    }

    init {
        val keys = ArrayList<Pair<Int, Double>>(NR * NA)
        for (ri in 0 until NR) for (ai in 0 until NA) {
            val r = (ri + 0.5) / NR
            val a = (ai + 0.5) / NA * PI * 2
            keys.add(ri * NA + ai to r * sin(a))
        }
        order = keys.sortedByDescending { it.second }.map { it.first }.toIntArray()
    }

    private fun px(x: Double) = (CX + x * S).toFloat()
    private fun py(y: Double, z: Double) = (BASE_Y - z * COS * S - y * SIN * S).toFloat()

    private fun ring(p: Path, r: Double, z: Double, from: Double, to: Double, move: Boolean = true, steps: Int = 48) {
        for (i in 0..steps) {
            val a = from + (to - from) * i / steps
            val x = px(r * cos(a))
            val y = py(r * sin(a), z)
            if (i == 0 && move) p.moveTo(x, y) else p.lineTo(x, y)
        }
    }

    /** Fit the scene to a screen: always 393 points across, the height follows its aspect. */
    fun setSceneHeight(h: Float) {
        sceneH = h
    }

    private fun build(water: ShallowWater) {
        if (builtFor == sceneH) return
        builtFor = sceneH
        val g = water.geometry
        val rT = g.rTop
        val rB = g.rBottom
        val ht = g.height
        val h = sceneH

        dash = LinearGradient(0f, DASH_TOP - 30, 0f, h, intArrayOf(0xFF1D2330.toInt(), 0xFF141924.toInt(), 0xFF0B0E15.toInt()), floatArrayOf(0f, 0.12f, 1f), Shader.TileMode.CLAMP)
        dashPath.rewind()
        dashPath.moveTo(-10f, DASH_TOP + 22)
        dashPath.quadTo(CX, DASH_TOP - 34, SCENE_W + 10, DASH_TOP + 22)
        dashPath.lineTo(SCENE_W + 10, h + 20)
        dashPath.lineTo(-10f, h + 20)
        dashPath.close()
        dashLip.rewind()
        dashLip.moveTo(-10f, DASH_TOP + 23)
        dashLip.quadTo(CX, DASH_TOP - 33, SCENE_W + 10, DASH_TOP + 23)

        // Holder
        val hx = px(0.0)
        val hy = py(0.0, Z_CONSOLE)
        val holderR = water.radiusAt(Z_CONSOLE) + HOLDER_PAD
        val r = (holderR * S).toFloat()
        val bez = 0.32f * S
        holderTrim = LinearGradient(0f, hy - r * SIN - bez, 0f, hy + r * SIN + bez, 0xFF2B3243.toInt(), 0xFF171B26.toInt(), Shader.TileMode.CLAMP)
        holderWell = LinearGradient(0f, hy - r * SIN, 0f, hy + r * SIN, 0xFF010204.toInt(), 0xFF0B0E16.toInt(), Shader.TileMode.CLAMP)

        // Console in front of the holder
        consolePath.rewind()
        val plx = px(-holderR)
        consolePath.moveTo(-10f, hy)
        consolePath.lineTo(plx, hy)
        ring(consolePath, holderR, Z_CONSOLE, PI, PI * 2, move = false)
        consolePath.lineTo(SCENE_W + 10, hy)
        consolePath.lineTo(SCENE_W + 10, h + 20)
        consolePath.lineTo(-10f, h + 20)
        consolePath.close()
        trimFront.rewind()
        ring(trimFront, holderR, Z_CONSOLE, PI, PI * 2)
        ring(trimFront, holderR + 0.32, Z_CONSOLE, PI * 2, PI, move = false)
        trimFront.close()
        trimLight.rewind()
        ring(trimLight, holderR + 0.3, Z_CONSOLE, PI * 1.06, PI * 1.94)

        // Silhouette of the cone
        body.rewind()
        body.moveTo(px(-rT), py(0.0, ht))
        body.lineTo(px(-rB), py(0.0, 0.0))
        for (i in 0..40) {
            val a = PI + PI * i / 40
            body.lineTo(px(rB * cos(a)), py(rB * sin(a), 0.0))
        }
        for (i in 0..40) {
            val a = PI * i / 40
            body.lineTo(px(rT * cos(a)), py(rT * sin(a), ht))
        }
        body.close()
        val bounds = RectF()
        body.computeBounds(bounds, true)
        val clip = Region(Rect(bounds.left.toInt() - 2, bounds.top.toInt() - 2, bounds.right.toInt() + 2, bounds.bottom.toInt() + 2))
        hitRegion.setPath(body, clip)

        // Cel shading: light, base, two shadow steps
        val lx = px(-rT)
        val rx = px(rT)
        cupShade = LinearGradient(
            lx, 0f, rx, 0f,
            intArrayOf(CUP, CUP, CUP_LIGHT, CUP_LIGHT, CUP, CUP, CUP_SHADE, CUP_SHADE, CUP_SHADE2, CUP_SHADE2),
            floatArrayOf(0f, 0.08f, 0.08f, 0.36f, 0.36f, 0.7f, 0.7f, 0.9f, 0.9f, 1f),
            Shader.TileMode.CLAMP,
        )
        fun band(p: Path, z0: Double, z1: Double) {
            p.rewind()
            ring(p, water.radiusAt(z0), z0, PI, PI * 2)
            ring(p, water.radiusAt(z1), z1, PI * 2, PI, move = false)
            p.close()
        }
        band(occl1, Z_CONSOLE - 1, Z_CONSOLE + 0.95)
        band(occl2, Z_CONSOLE - 1, Z_CONSOLE + 0.45)

        // Opening (inner wall)
        val ox = px(0.0)
        val oy = py(0.0, ht)
        val rIn = ((rT - 0.1) * S).toFloat()
        openingOval.set(ox - rIn, oy - rIn * SIN, ox + rIn, oy + rIn * SIN)
        opening.rewind()
        opening.addOval(openingOval, Path.Direction.CW)
        openingFill = LinearGradient(0f, oy - rIn * SIN, 0f, oy + rIn * SIN, intArrayOf(0xFFE6DCC9.toInt(), 0xFFCFC1A8.toInt(), 0xFFB9AA8F.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

        // Screen box that holds the water layer
        val pad = 0.4
        val top = py(0.0, ht + 0.3)
        val bot = py(0.0, 0.0)
        val bx = ((rT + pad) * S).toFloat()
        box.set(ox - bx, top - ((rT + pad) * S * SIN).toFloat(), ox + bx, bot + ((rB + pad) * S * SIN).toFloat())

        sideGrad = LinearGradient(lx, 0f, rx, 0f, intArrayOf(MID, EDGE, DEEP), floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP)

        // Two vertical reflections of the windscreen on the curved front wall (see-through cup)
        streaks.clear()
        for ((a, w, alpha) in listOf(Triple(PI * 1.22, 7f, 0.32), Triple(PI * 1.32, 2.5f, 0.42), Triple(PI * 1.8, 3f, 0.16))) {
            val t0x = px(rT * cos(a)); val t0y = py(rT * sin(a), ht)
            val b0x = px(rB * cos(a)); val b0y = py(rB * sin(a), 0.0)
            val grad = LinearGradient(0f, t0y, 0f, b0y, rgba(235, 245, 255, alpha), rgba(235, 245, 255, alpha * 0.25), Shader.TileMode.CLAMP)
            streaks.add(Triple(grad, floatArrayOf(t0x, t0y, b0x, b0y), w))
        }
    }

    /** Is a point (scene points) on the cup? */
    fun hitCup(x: Float, y: Float) = hitRegion.contains(x.toInt(), y.toInt())

    fun draw(c: Canvas, car: SensorCar, water: ShallowWater, particles: Particles, theme: Theme) {
        build(water)
        val pf = PERF
        if (layersH != sceneH || layersZoom != zoom || layersTheme !== theme) {
            layersH = sceneH; layersZoom = zoom; layersTheme = theme
            invalidateLayers()
        }
        c.save()
        // Head bob from road texture, in whole screen pixels so the cached layers stay crisp
        c.translate(0f, (car.forces.az * 2.2 * motion * zoom).roundToInt() / zoom)
        if (!scenery) c.drawColor(theme.roof)
        else if ((pf and 1) == 0) landscape.draw(c, car, theme, motion, zoom)
        val g = water.geometry
        val cupTop = py(0.0, g.height) - (g.rTop * S * SIN).toFloat() - 12
        if ((pf and 8) == 0) cached(c, backLayer, DASH_TOP - 31, sceneH) {
            drawDash(it, theme)
            drawHolder(it, water.radiusAt(Z_CONSOLE) + HOLDER_PAD)
        }
        drawDrops(c, particles.drops, behind = true)
        if ((pf and 8) == 0) cached(c, cupLayer, cupTop, sceneH) {
            drawCup(it, water)
            if (!clear) drawOpening(it)
        }
        if ((pf and 16) == 0) drawWater(c, water)
        if (clear && (pf and 8) == 0) cached(c, frontLayer, cupTop, sceneH) {
            drawGlassFront(it)
            // X-ray: the console still sits in front, but you can see the water through it
            drawConsole(it, 0.42)
        }
        if ((pf and 512) == 0) drawRim(c, water)
        drawDrops(c, particles.drops, behind = false)
        c.restore()
    }

    private fun drawDash(c: Canvas, t: Theme) {
        fill.alpha = 255
        fill.shader = dash
        c.drawPath(dashPath, fill)
        fill.shader = null
        // Sky reflected along the dash lip
        stroke.color = t.dashLip
        stroke.strokeWidth = 1.2f
        c.drawPath(dashLip, stroke)
        // Vent slats
        stroke.color = rgba(255, 255, 255, 0.04)
        stroke.strokeWidth = 2f
        for (i in 0 until 5) {
            c.drawLine(40f, DASH_TOP + 40 + i * 6, 92f, DASH_TOP + 37 + i * 6, stroke)
            c.drawLine(SCENE_W - 40, DASH_TOP + 40 + i * 6, SCENE_W - 92, DASH_TOP + 37 + i * 6, stroke)
        }
    }

    private fun drawHolder(c: Canvas, holderR: Double) {
        val x = px(0.0)
        val y = py(0.0, Z_CONSOLE)
        val r = (holderR * S).toFloat()
        val bez = 0.32f * S
        fill.alpha = 255
        fill.shader = holderTrim
        oval.set(x - r - bez, y - (r + bez) * SIN, x + r + bez, y + (r + bez) * SIN)
        c.drawOval(oval, fill)
        // Well, darkest at the far wall
        fill.alpha = 255
        fill.shader = holderWell
        oval.set(x - r, y - r * SIN, x + r, y + r * SIN)
        c.drawOval(oval, fill)
        fill.shader = null
        // Light catching the back edge of the trim
        stroke.color = rgba(170, 190, 230, 0.22)
        stroke.strokeWidth = 1f
        val rr = r + bez - 0.5f
        oval.set(x - rr, y - rr * SIN, x + rr, y + rr * SIN)
        c.drawArc(oval, 198f, 144f, false, stroke)
    }

    private fun drawCup(c: Canvas, water: ShallowWater) {
        val g = water.geometry
        if (clear) {
            // Clear cup, back half: faint tinted plastic and the far wall's edges
            fill.color = rgba(205, 225, 255, 0.07)
            c.drawPath(body, fill)
            stroke.color = rgba(215, 232, 255, 0.28)
            stroke.strokeWidth = 1.2f
            path.rewind()
            ring(path, g.rBottom, 0.0, 0.0, PI)
            c.drawPath(path, stroke)
            path.rewind()
            ring(path, g.rBottom, 0.0, PI, PI * 2)
            c.drawPath(path, stroke)
            return
        }
        c.save()
        c.clipPath(body)
        fill.alpha = 255
        fill.shader = cupShade
        c.drawPath(body, fill)
        fill.shader = null
        // A plain paper cup: no print

        // Paper seam
        stroke.color = rgba(27, 34, 51, 0.12)
        stroke.strokeWidth = 1f
        val ht = g.height
        c.drawLine(
            px(water.radiusAt(ht) * cos(4.05)), py(water.radiusAt(ht) * sin(4.05), ht),
            px(water.radiusAt(0.0) * cos(4.05)), py(water.radiusAt(0.0) * sin(4.05), 0.0), stroke,
        )

        // Cel-shaded occlusion where the cup sinks into the holder: two hard steps
        fill.color = rgba(27, 34, 51, 0.16)
        c.drawPath(occl1, fill)
        fill.color = rgba(27, 34, 51, 0.34)
        c.drawPath(occl2, fill)

        // Cool rim light from the windscreen along the left edge
        stroke.color = rgba(178, 205, 245, 0.75)
        stroke.strokeWidth = 3f
        c.drawLine(px(-g.rTop) + 1.6f, py(0.0, ht), px(-g.rBottom) + 1.6f, py(0.0, 0.0), stroke)
        c.restore()

        stroke.color = INK
        stroke.strokeWidth = 2.2f
        c.drawPath(body, stroke)
        drawConsole(c, 1.0)
    }

    /** Console in front of the holder, hiding the bottom of the cup. */
    private fun drawConsole(c: Canvas, alpha: Double) {
        fill.alpha = 255
        fill.shader = dash
        fill.alpha = (alpha * 255).toInt()
        c.drawPath(consolePath, fill)
        fill.shader = null
        // Front half of the trim, drawn over the cup
        fill.color = 0xFF1E2330.toInt().withAlpha(alpha)
        c.drawPath(trimFront, fill)
        fill.alpha = 255
        stroke.color = rgba(190, 205, 235, 0.2 * alpha)
        stroke.strokeWidth = 1.5f
        c.drawPath(trimLight, stroke)
    }

    /** Clear cup, front half: gloss streaks and the outline, drawn over the water. */
    private fun drawGlassFront(c: Canvas) {
        c.save()
        c.clipPath(body)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.color = Color.WHITE // the gradient carries the alpha
        for ((grad, p, w) in streaks) {
            stroke.shader = grad
            stroke.strokeWidth = w
            c.drawLine(p[0], p[1], p[2], p[3], stroke)
        }
        stroke.shader = null
        stroke.strokeCap = Paint.Cap.BUTT
        c.restore()
        stroke.color = rgba(220, 236, 255, 0.6)
        stroke.strokeWidth = 1.4f
        c.drawPath(body, stroke)
    }

    /** The cup's inner wall, seen through the opening (the water goes over it). */
    private fun drawOpening(c: Canvas) {
        fill.alpha = 255
        fill.shader = openingFill
        c.drawPath(opening, fill)
        fill.shader = null
    }

    /** Record the cached layers again on their next draw. */
    fun invalidateLayers() {
        backLayer.valid = false; cupLayer.valid = false; frontLayer.valid = false
    }

    private fun drawWater(c: Canvas, water: ShallowWater) {
        val g = water.geometry
        val cap = g.height + 0.3

        // Mesh vertices
        for (ri in 0..NR) {
            val r = ri.toDouble() / NR
            for (ai in 0 until NA) {
                val ca = COS_A[ai]
                val sa = SIN_A[ai]
                val z = min(cap, water.level + water.height(r * ca * 0.97, r * sa * 0.97))
                val rr = water.radiusAt(z) * r
                val i = ri * NA + ai
                wx[i] = (rr * ca).toFloat()
                wy[i] = (rr * sa).toFloat()
                wz[i] = z.toFloat()
                sx[i] = px(wx[i].toDouble())
                sy[i] = py(wy[i].toDouble(), z)
            }
        }

        c.save()
        if (!clear && (PERF and 4) == 0) c.clipPath(opening)
        if ((PERF and 2) == 0) c.saveLayerAlpha(box, if (clear) 230 else 237) else c.save()
        if (clear) drawWaterBody(c, water)

        // Base fill under the quads
        path.rewind()
        for (ai in 0 until NA) {
            val i = NR * NA + ai
            if (ai == 0) path.moveTo(sx[i], sy[i]) else path.lineTo(sx[i], sy[i])
        }
        path.close()
        fill.color = MID
        if ((PERF and 64) == 0) c.drawPath(path, fill)

        // Light from upper left, slightly behind
        val lx = -0.42; val ly = 0.5; val lz = 0.76
        val ln = sqrt(lx * lx + ly * ly + lz * lz)
        // Shade only the waves: the bulk tilt is already visible in the geometry
        val r0 = water.radiusAt(water.level)
        val tx = (water.height(0.9, 0.0) - water.height(-0.9, 0.0)) / 1.8 / r0
        val ty = (water.height(0.0, 0.9) - water.height(0.0, -0.9)) / 1.8 / r0
        val pl = sqrt(tx * tx + ty * ty + 1)
        val flat = (-tx * lx - ty * ly + lz) / pl / ln
        tiltU = tx * r0
        tiltV = ty * r0

        // Every quad, flat-shaded, back to front: two triangles each
        var v = 0
        var cc = 0
        for (k in order.indices) {
            val q = order[k]
            val ri = q / NA
            val ai = q % NA
            val a0 = ri * NA + ai
            val a1 = ri * NA + (ai + 1) % NA
            val b1 = a1 + NA
            val b0 = a0 + NA
            // Normal from the diagonals
            val d1x = wx[b1] - wx[a0]; val d1y = wy[b1] - wy[a0]; val d1z = wz[b1] - wz[a0]
            val d2x = wx[b0] - wx[a1]; val d2y = wy[b0] - wy[a1]; val d2z = wz[b0] - wz[a1]
            var nx = (d1y * d2z - d1z * d2y).toDouble()
            var ny = (d1z * d2x - d1x * d2z).toDouble()
            var nz = (d1x * d2y - d1y * d2x).toDouble()
            val nl = sqrt(nx * nx + ny * ny + nz * nz).let { if (it == 0.0) 1.0 else it }
            nx /= nl; ny /= nl; nz /= nl
            if (nz < 0) { nx = -nx; ny = -ny; nz = -nz }
            val lam = (nx * lx + ny * ly + nz * lz) / ln - flat
            val col = if (lam > 0.035) LIGHT else if (lam < -0.035) DEEP else if ((ri + 0.5) / NR > 0.86) EDGE else MID
            // (a0, a1, b1) and (a0, b1, b0)
            v = put(v, a0); v = put(v, a1); v = put(v, b1)
            v = put(v, a0); v = put(v, b1); v = put(v, b0)
            for (j in 0 until 6) vcols[cc++] = col
        }
        plain.color = Color.WHITE
        c.drawVertices(Canvas.VertexMode.TRIANGLES, v, verts, 0, null, 0, vcols, 0, null, 0, 0, plain)

        // Windscreen reflections: smooth shapes in cup space, bent by the local slope
        if ((PERF and 256) == 0) {
            highlight(c, water, -0.12, 0.34, 0.5, 0.13, SHINE, 0.95)
            highlight(c, water, 0.05, 0.6, 0.3, 0.035, LIGHT, 0.9)
            highlight(c, water, 0.42, -0.42, 0.12, 0.05, LIGHT, 0.7)
        }
        c.restore() // layer
        c.restore() // clip

        // Waterline: on the back wall, or all the way round when the cup is clear
        c.save()
        if (!clear) c.clipPath(opening)
        // A ribbon of GPU triangles, its edges fading out over a device pixel (anti-aliasing by
        // hand). As one stroked path, 564 × 349 px, its outline was rasterised on the CPU and
        // uploaded to the GPU every frame; as separate line segments the joints showed.
        if ((PERF and 128) == 0) drawWaterline(c, rgba(233, 248, 255, 0.9), 1.6f)
        c.restore()
    }

    /** The surface's edge ring (from the mesh), `width` scene points wide; only the back half unless the cup is clear. */
    private fun drawWaterline(c: Canvas, color: Int, width: Float) {
        val ring = NR * NA
        for (ai in 0 until NA) {
            val p = ring + (ai + NA - 1) % NA
            val q = ring + (ai + 1) % NA
            val tx = sx[q] - sx[p]
            val ty = sy[q] - sy[p]
            val l = sqrt(tx * tx + ty * ty).let { if (it == 0f) 1f else it }
            lineNx[ai] = -ty / l
            lineNy[ai] = tx / l
        }
        val feather = 0.5f / zoom
        val rIn = width / 2 - feather
        val rOut = width / 2 + feather
        val clearColor = color and 0x00FFFFFF
        lineN = 0
        lineK = 0
        for (ai in 0 until NA) {
            val bi = (ai + 1) % NA
            if (!clear && (SIN_A[ai] <= -0.15 || SIN_A[bi] <= -0.15)) continue
            band(ai, bi, -rOut, -rIn, clearColor, color)
            band(ai, bi, -rIn, rIn, color, color)
            band(ai, bi, rIn, rOut, color, clearColor)
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLES, lineN, lineV, 0, null, 0, lineC, 0, null, 0, 0, linePaint)
    }

    /** One band of the waterline ribbon: offsets o0..o1 across it, colours c0..c1, from ring point a to b. */
    private fun band(a: Int, b: Int, o0: Float, o1: Float, c0: Int, c1: Int) {
        var v = lineN
        var k = lineK
        val ring = NR * NA
        val ia = ring + a; val ib = ring + b
        val ax0 = sx[ia] + lineNx[a] * o0; val ay0 = sy[ia] + lineNy[a] * o0
        val ax1 = sx[ia] + lineNx[a] * o1; val ay1 = sy[ia] + lineNy[a] * o1
        val bx0 = sx[ib] + lineNx[b] * o0; val by0 = sy[ib] + lineNy[b] * o0
        val bx1 = sx[ib] + lineNx[b] * o1; val by1 = sy[ib] + lineNy[b] * o1
        lineV[v++] = ax0; lineV[v++] = ay0; lineV[v++] = bx0; lineV[v++] = by0; lineV[v++] = bx1; lineV[v++] = by1
        lineV[v++] = ax0; lineV[v++] = ay0; lineV[v++] = bx1; lineV[v++] = by1; lineV[v++] = ax1; lineV[v++] = ay1
        lineC[k++] = c0; lineC[k++] = c0; lineC[k++] = c1
        lineC[k++] = c0; lineC[k++] = c1; lineC[k++] = c1
        lineN = v
        lineK = k
    }

    /**
     * The side of the water column, seen through a clear wall: one strip per mesh
     * angle from the cup floor up to the live surface edge, drawn before the surface.
     */
    private fun drawWaterBody(c: Canvas, water: ShallowWater) {
        val rB = water.radiusAt(0.0)
        for (ai in 0 until NA) {
            fx[ai] = px(rB * COS_A[ai])
            fy[ai] = py(rB * SIN_A[ai], 0.0)
        }
        // Two triangles per strip, drawn by the GPU (as one path its outline was rasterised
        // on the CPU every frame). The fill is opaque, so where front and back strips overlap
        // it doesn't matter that both are drawn; the layer's alpha applies once, after.
        var v = 0
        for (ai in 0 until NA) {
            val bi = (ai + 1) % NA
            val t0 = NR * NA + ai
            val t1 = NR * NA + bi
            bodyV[v++] = fx[ai]; bodyV[v++] = fy[ai]; bodyV[v++] = fx[bi]; bodyV[v++] = fy[bi]; bodyV[v++] = sx[t1]; bodyV[v++] = sy[t1]
            bodyV[v++] = fx[ai]; bodyV[v++] = fy[ai]; bodyV[v++] = sx[t1]; bodyV[v++] = sy[t1]; bodyV[v++] = sx[t0]; bodyV[v++] = sy[t0]
        }
        bodyPaint.shader = sideGrad
        c.drawVertices(Canvas.VertexMode.TRIANGLES, v, bodyV, 0, bodyV, 0, null, 0, null, 0, 0, bodyPaint)
        // Deeper water is darker; light near the surface. Over the body only.
        val topY = py(0.0, water.level)
        val floorY = py(0.0, 0.0) + (rB * S * SIN).toFloat()
        // A new gradient only when the level moves (a spill, the slider), not every frame
        if (depthShade == null || topY != depthTop || floorY != depthFloor) {
            depthTop = topY; depthFloor = floorY
            depthShade = LinearGradient(
                0f, topY, 0f, floorY,
                intArrayOf(rgba(233, 248, 255, 0.18), rgba(233, 248, 255, 0.0), rgba(10, 40, 90, 0.42)),
                floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP,
            )
        }
        atop.shader = depthShade
        c.drawRect(box, atop)
        atop.shader = null
    }

    private fun highlight(c: Canvas, water: ShallowWater, cu: Double, cv: Double, ru: Double, rv: Double, color: Int, alpha: Double) {
        val cap = water.geometry.height + 0.3
        val e = 0.04
        path.rewind()
        for (i in 0..40) {
            val t = i / 40.0 * PI * 2
            // Slightly crescent-shaped: flatten the lower edge
            var u = cu + ru * cos(t)
            var v = cv + rv * sin(t) * (if (sin(t) < 0) 0.55 else 1.0)
            val gu = (water.height(u + e, v) - water.height(u - e, v)) / (2 * e) - tiltU
            val gv = (water.height(u, v + e) - water.height(u, v - e)) / (2 * e) - tiltV
            u -= gu * 0.6 + tiltU * 0.12
            v -= gv * 0.6 + tiltV * 0.12
            val r = hypot(u, v)
            if (r > 0.96) { u *= 0.96 / r; v *= 0.96 / r }
            val z = min(cap, water.level + water.height(u, v))
            val rr = water.radiusAt(z)
            val x = px(u * rr)
            val y = py(v * rr, z)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.color = color.withAlpha(alpha)
        c.drawPath(path, fill)
    }

    private fun drawRim(c: Canvas, water: ShallowWater) {
        val g = water.geometry
        val x = px(0.0)
        val y = py(0.0, g.height)
        val rx = (g.rTop * S).toFloat()
        val ry = rx * SIN
        oval.set(x - rx, y - ry, x + rx, y + ry)
        if (clear) {
            // Thin moulded plastic lip
            stroke.color = rgba(27, 34, 51, 0.55); stroke.strokeWidth = 4f
            c.drawOval(oval, stroke)
            stroke.color = rgba(232, 243, 255, 0.85); stroke.strokeWidth = 2f
            c.drawOval(oval, stroke)
        } else {
            stroke.color = INK; stroke.strokeWidth = 7f
            c.drawOval(oval, stroke)
            stroke.color = CUP_LIGHT; stroke.strokeWidth = 4f
            c.drawOval(oval, stroke)
            // Rolled lip highlight on the near edge
            oval.offset(0f, 0.8f)
            stroke.color = CUP_SHADE; stroke.strokeWidth = 1.4f
            c.drawArc(oval, 27f, 126f, false, stroke)
            oval.offset(0f, -0.8f)
        }

        // Water running over the lip: contiguous runs as smooth arcs, in three layers
        // (more water over the lip = wider and more opaque)
        val n = LIP_SAMPLES
        var any = false
        for (s in 0 until n) {
            val phi = s.toDouble() / n * PI * 2
            overLip[s] = water.level + water.height(cos(phi) * 0.97, sin(phi) * 0.97) - g.height
            if (overLip[s] > 0) any = true
        }
        if (!any) return
        stroke.strokeCap = Paint.Cap.ROUND
        val half = PI / n
        for ((thr, width, alpha) in LIP_LAYERS) {
            // Start the walk on a dry sample so runs never wrap; all wet means a full ring
            var start = -1
            for (s in 0 until n) if (overLip[s] <= thr) { start = s; break }
            stroke.color = rgba(157, 213, 245, alpha)
            stroke.strokeWidth = width
            if (start < 0) {
                c.drawOval(oval, stroke)
                continue
            }
            var runFrom = -1
            for (k in 1..n) {
                val s = (start + k) % n
                val wet = overLip[s] > thr && k < n
                if (wet && runFrom < 0) runFrom = start + k
                if (!wet && runFrom >= 0) {
                    // Samples runFrom .. start+k-1 (unwrapped indices); screen angle is −phi
                    val a0 = -((start + k - 1).toDouble() / n) * PI * 2 - half
                    val a1 = -(runFrom.toDouble() / n) * PI * 2 + half
                    c.drawArc(oval, Math.toDegrees(a0).toFloat(), Math.toDegrees(a1 - a0).toFloat(), false, stroke)
                    runFrom = -1
                }
            }
        }
        stroke.strokeCap = Paint.Cap.BUTT
    }

    /** Drops behind the cup (y > 0) or in front of it. */
    private fun drawDrops(c: Canvas, drops: List<Drop>, behind: Boolean) {
        // Splats lie on the dash, under anything in the air: draw them first
        for (i in drops.indices) {
            val d = drops[i]
            if (d.mode != Drop.Mode.SPLAT || (d.y > 0) != behind) continue
            val x = px(d.x)
            val y = py(d.y, d.z)
            val r = max(1.1f, (d.size * S).toFloat())
            val a = min(1.0, d.life * 1.6) * 0.75
            fill.color = EDGE.withAlpha(a)
            oval.set(x - r, y - r * SIN, x + r, y + r * SIN)
            c.drawOval(oval, fill)
            fill.color = LIGHT.withAlpha(a)
            val hx = x - r * 0.25f
            val hy = y - r * SIN * 0.25f
            oval.set(hx - r * 0.35f, hy - r * SIN * 0.3f, hx + r * 0.35f, hy + r * SIN * 0.3f)
            c.drawOval(oval, fill)
        }
        // Flying drops and runners, stretched along their screen-space velocity
        stroke.color = INK
        for (i in drops.indices) {
            val d = drops[i]
            if (d.mode == Drop.Mode.SPLAT || (d.y > 0) != behind) continue
            if (d.mode == Drop.Mode.RUNNER && d.y > 0) continue
            val x = px(d.x)
            val y = py(d.y, d.z)
            val r = max(1.1f, (d.size * S).toFloat())
            val air = d.mode == Drop.Mode.AIR
            val vx = d.vx * S
            val vy = -d.vz * COS * S - d.vy * SIN * S
            val stretch = if (air) min(2.4, 1 + hypot(vx, vy) / 900).toFloat() else 1.3f
            val ang = if (air) Math.toDegrees(atan2(vy, vx)).toFloat() else 90f
            c.save()
            c.translate(x, y)
            c.rotate(ang)
            oval.set(-r * stretch, -r, r * stretch, r)
            fill.color = MID
            c.drawOval(oval, fill)
            stroke.strokeWidth = r / 5
            c.drawOval(oval, stroke)
            fill.color = SHINE
            c.drawCircle(-r * 0.2f, -r * 0.35f, r * 0.32f, fill)
            c.restore()
        }
    }

    private companion object {
        /** Water over the lip: cm over the rim, line width, alpha, per layer. */
        val LIP_LAYERS = listOf(Triple(0.0, 4f, 0.4), Triple(0.1, 6f, 0.4), Triple(0.2, 8f, 0.85))
    }

    private fun put(v: Int, idx: Int): Int {
        verts[v] = sx[idx]
        verts[v + 1] = sy[idx]
        return v + 2
    }
}
