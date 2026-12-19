package com.mizu.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.mizu.nativeapp.render.withAlpha
import com.mizu.nativeapp.sim.Forces
import com.mizu.nativeapp.sim.Particles
import com.mizu.nativeapp.sim.ShallowWater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Full scale of the speed gauge, km/h. */
private const val SPEEDO_MAX = 180
/** From this speed (km/h) the gauge turns to the error colours. */
private const val SPEEDO_RED = com.mizu.nativeapp.engine.SPEED_LIMIT

/** Material colour roles the canvas draws with, read from the theme (Controls.colors). */
class HudColors(
    val surface: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outlineVariant: Int,
    val primary: Int,
    val tertiary: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val error: Int,
)

/**
 * The parts of the interface drawn on the scene's canvas every frame, in dp:
 * the speed gauge, the bottom card (g-meter and water left) and the spill
 * vignette, as Material 3 surfaces in the theme's colours. The buttons and
 * the water panel are real Material views on top ([Controls]); this class
 * also lays out where they go, so the two line up.
 */
class Hud(private val density: Float) {
    // Layout, dp
    var w = 393f; private set
    var h = 852f; private set
    private var safeTop = 30f
    private var safeBottom = 0f

    lateinit var colors: HudColors
    /** The car is moving: controls dim and ignore taps. */
    var driving = false
    /** 0 = controls fully shown, 1 = fully dimmed. */
    var dim = 0f; private set

    private var waterValue = 100.0
    private var waterVel = 0.0
    private var waterTarget = 100.0
    /** Something on the HUD is still moving by itself: the water readout springing, the spill vignette fading, the controls dimming. */
    val animating get() = vignette > 0.01f || abs(waterVel) > 0.05 || abs(waterTarget - waterValue) > 0.05 || (dim > 0f && dim < 1f)
    /** There's water to refill: the refill button shows. */
    var refillShown = false; private set
    private var kmh = -2
    /** The speed the gauge shows, km/h (−2 when unknown). */
    val kmhShown get() = kmh
    private var vignette = 0f
    /** Calibration progress 0..1, or −1 when not calibrating. */
    var calProgress = -1f; private set

    // g-meter trail
    private val trailX = FloatArray(18)
    private val trailY = FloatArray(18)
    private var trailHead = 0

    // Layout, dp: the top row (title at the left, two buttons at the right), the gauge under the title,
    // the card at the bottom with the refill button at its right, and the water panel under the buttons
    var top = 40f; private set
    val fillBtn = RectF(); val clearBtn = RectF()
    val speedo = RectF(); val card = RectF(); val refill = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** Blurred shadows are rendered once per size into bitmaps: blurring every frame would cost GPU time for nothing. */
    private val shadowCache = HashMap<Long, Bitmap>()
    // Text that changes rarely, kept so a frame builds no strings (less garbage to collect)
    private val percents = Array(101) { it.toString() }
    private var kmhText = ""; private var kmhFor = Int.MIN_VALUE
    private var gText = ""; private var gFor = Int.MIN_VALUE
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val medium = Typeface.create(Typeface.DEFAULT, 500, false)
    private val semibold = Typeface.create(Typeface.DEFAULT, 600, false)
    private val r = RectF()
    private val path = Path()
    private var vignetteShader: RadialGradient? = null

    fun layout(widthDp: Float, heightDp: Float, topInset: Float, bottomInset: Float) {
        w = widthDp; h = heightDp
        safeTop = max(topInset, 30f)
        safeBottom = bottomInset
        top = safeTop + 8
        // Buttons: 48 dp touch targets (40 dp to see)
        clearBtn.set(w - 16 - 48, top, w - 16, top + 48)
        fillBtn.set(clearBtn.left - 4 - 48, top, clearBtn.left - 4, top + 48)
        speedo.set(20f, top + 48 + 12, 20f + 88, top + 48 + 12 + 88)
        card.set(16f, h - safeBottom - 16 - 80, w - 16, h - safeBottom - 16)
        refill.set(card.right - 12 - 48, card.centerY() - 24, card.right - 12, card.centerY() + 24)
        vignetteShader = RadialGradient(w / 2, h * 0.55f, max(w * 0.6f, h * 0.4f) * 1.25f,
            intArrayOf(0, 0, 0x8CE0603F.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    // ------------------------------------------------------------------ state

    /** Once a frame. `dt` in s; `speed` in m/s (NaN when unknown); `calibrating` 0..1 or −1. */
    fun update(dt: Double, f: Forces, water: ShallowWater, particles: Particles, calibrating: Float, speed: Double, reduceMotion: Boolean) {
        kmh = if (speed.isFinite()) (speed * 3.6).roundToInt() else -2
        calProgress = calibrating
        dim = if (reduceMotion) (if (driving) 1f else 0f) else approach(dim, if (driving) 1f else 0f, dt, 0.35)

        // Spring the readout towards the real value instead of jumping
        val target = water.fraction() * 100
        waterTarget = target
        if (reduceMotion) { waterValue = target; waterVel = 0.0 } else {
            val ww = 2 * PI / 0.4
            val step = min(0.05, dt)
            waterVel += (ww * ww * (target - waterValue) - 2 * ww * waterVel) * step
            waterValue += waterVel * step
        }
        refillShown = water.fraction() < 0.995
        vignette = (max(0.0, 1 - particles.sinceSpill / 0.6) * 0.9).toFloat()

        // g-meter trail
        trailHead = (trailHead + 1) % trailX.size
        meterDot(f, trailHead)
    }

    private fun approach(v: Float, to: Float, dt: Double, time: Double): Float {
        val step = (dt / time).toFloat()
        return if (v < to) min(to, v + step) else max(to, v - step)
    }

    private fun meterDot(f: Forces, into: Int) {
        val rr = 25f
        val full = 0.6f
        // Dot shows where the water is pushed: opposite to the car's acceleration
        var px = (-f.ax / full * rr).toFloat()
        var py = (f.ay / full * rr).toFloat()
        val mm = hypot(px, py)
        if (mm > rr) { px *= rr / mm; py *= rr / mm }
        trailX[into] = px
        trailY[into] = py
    }

    // ------------------------------------------------------------------ drawing

    /** A Material surface over the scene: a soft elevation shadow, then the container colour. */
    private fun surface(c: Canvas, rect: RectF, radius: Float, color: Int) {
        c.save()
        path.rewind()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.clipOutPath(path)
        val blur = 8f
        val bmp = shadowBitmap(rect.width(), rect.height(), radius, 0x40000000, blur)
        val pad = blur * 2
        r.set(rect.left - pad, rect.top - pad + 3, rect.right + pad, rect.bottom + pad + 3)
        c.drawBitmap(bmp, null, r, bitmapPaint)
        c.restore()
        fill.color = color
        c.drawRoundRect(rect, radius, radius, fill)
    }

    private fun shadowBitmap(w: Float, h: Float, radius: Float, color: Int, blur: Float): Bitmap {
        val key = (w.roundToInt().toLong() shl 48) or (h.roundToInt().toLong() shl 32) or ((radius * 16).roundToInt().toLong() shl 16) or (color.toLong() ushr 24 and 0xFF) or (blur.roundToInt().toLong() shl 8)
        shadowCache[key]?.let { return it }
        val pad = blur * 2
        val bmp = Bitmap.createBitmap(((w + 2 * pad) * density).roundToInt(), ((h + 2 * pad) * density).roundToInt(), Bitmap.Config.ARGB_8888)
        val bc = Canvas(bmp) // software canvas: the blur runs once, here
        bc.scale(density, density)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL) }
        bc.drawRoundRect(RectF(pad, pad, pad + w, pad + h), radius, radius, p)
        if (shadowCache.size > 40) shadowCache.clear()
        shadowCache[key] = bmp
        return bmp
    }

    fun draw(c: Canvas, f: Forces) {
        // Spill vignette
        if (vignette > 0.01f) {
            fill.shader = vignetteShader
            fill.alpha = (vignette * 255).toInt()
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
            fill.alpha = 255
        }
        drawSpeedo(c)
        drawCard(c, f)
    }

    private fun drawSpeedo(c: Canvas) {
        val k = colors
        val known = kmh >= 0
        val fast = known && kmh >= SPEEDO_RED
        surface(c, speedo, speedo.width() / 2, if (fast) k.errorContainer else k.surface)
        val fg = if (fast) k.onErrorContainer else k.onSurface
        val cx = speedo.centerX()
        val cy = speedo.centerY()
        val s = speedo.width() / 100f
        val rad = 40 * s
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = 5 * s
        stroke.color = if (fast) fg.withAlpha(0.2) else k.outlineVariant
        c.drawArc(r, 150f, 240f, false, stroke)
        // Ticks every 30 km/h
        stroke.strokeWidth = 1.4f * s
        stroke.color = (if (fast) fg else k.onSurfaceVariant).withAlpha(0.6)
        for (i in 0..6) {
            val a = Math.toRadians(150.0 + 240.0 * i / 6)
            c.drawLine(cx + (30.5 * s * cos(a)).toFloat(), cy + (30.5 * s * sin(a)).toFloat(),
                cx + (34 * s * cos(a)).toFloat(), cy + (34 * s * sin(a)).toFloat(), stroke)
        }
        if (known && kmh > 0) {
            val p = min(1f, kmh / SPEEDO_MAX.toFloat())
            stroke.strokeWidth = 5 * s
            stroke.color = if (fast) k.error else k.primary
            c.drawArc(r, 150f, 240f * p, false, stroke)
        }
        stroke.strokeCap = Paint.Cap.BUTT
        text.textAlign = Paint.Align.CENTER
        text.typeface = semibold; text.textSize = 26f; text.letterSpacing = -0.03f
        text.fontFeatureSettings = "tnum"
        text.color = fg
        if (kmh != kmhFor) { kmhFor = kmh; kmhText = if (known) kmh.toString() else "–" }
        c.drawText(kmhText, cx, cy + 5, text)
        text.fontFeatureSettings = null
        text.typeface = medium; text.textSize = 10f; text.letterSpacing = 0.04f
        text.color = if (fast) fg.withAlpha(0.8) else k.onSurfaceVariant
        c.drawText("km/h", cx, speedo.bottom - 15, text)
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
    }

    private fun drawCard(c: Canvas, f: Forces) {
        val k = colors
        surface(c, card, 28f, k.surface)
        // g-meter, 120 × 60 at the left
        val gx = card.left + 14
        val gy = card.centerY() - 30
        val cx = gx + 30
        val cy = gy + 30
        val rr = 25f
        stroke.color = k.outlineVariant
        stroke.strokeWidth = 1f
        c.drawCircle(cx, cy, rr, stroke)
        c.drawCircle(cx, cy, rr / 2, stroke)
        c.drawLine(cx - rr, cy, cx + rr, cy, stroke)
        c.drawLine(cx, cy - rr, cx, cy + rr, stroke)
        val n = trailX.size
        for (i in 1..n) {
            val j = (trailHead + i) % n
            fill.color = k.primary.withAlpha((i - 1.0) / n * 0.4)
            c.drawCircle(cx + trailX[j], cy + trailY[j], 2.5f, fill)
        }
        fill.color = k.primary
        c.drawCircle(cx + trailX[trailHead], cy + trailY[trailHead], 4f, fill)
        // Vertical: effective gravity, 0 g to 2 g
        val bx = gx + 78
        val top = gy + 6
        val bot = gy + 54
        val mid = (top + bot) / 2
        val yv = (mid - f.az * (bot - top) / 2).toFloat().coerceIn(top, bot)
        val light = f.az < -0.3
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = 4f
        c.drawLine(bx, top, bx, bot, stroke)
        stroke.color = if (light) k.tertiary else k.primary
        if (abs(yv - mid) > 0.1f) c.drawLine(bx, mid, bx, yv, stroke)
        else c.drawPoint(bx, mid, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        text.textAlign = Paint.Align.LEFT
        text.typeface = medium; text.textSize = 10f; text.color = k.onSurfaceVariant
        c.drawText("G", gx + 90, top + 6 + 3.5f, text)
        text.typeface = semibold; text.textSize = 13f; text.color = k.onSurface
        val tenths = ((1 + f.az) * 10).roundToInt()
        if (tenths != gFor) { gFor = tenths; gText = "%.1f".format(tenths / 10.0) }
        c.drawText(gText, gx + 90, mid + 4 + 4.5f, text)

        // Water left, springing towards the real value; room at the right for the refill button
        val right = refill.left - 10
        text.textAlign = Paint.Align.RIGHT
        text.typeface = semibold; text.textSize = 17f; text.color = k.onSurfaceVariant
        val pctW = text.measureText("%")
        c.drawText("%", right, card.centerY() + 17, text)
        text.textSize = 32f; text.color = k.onSurface; text.letterSpacing = -0.025f
        text.fontFeatureSettings = "tnum"
        c.drawText(percents[waterValue.roundToInt().coerceIn(0, 100)], right - pctW - 1, card.centerY() + 17, text)
        text.typeface = medium; text.letterSpacing = 0.06f; text.textSize = 11f; text.color = k.onSurfaceVariant
        c.drawText("WATER", right, card.centerY() - 17, text)
        text.letterSpacing = 0f
        text.fontFeatureSettings = null
        text.textAlign = Paint.Align.LEFT
    }
}
