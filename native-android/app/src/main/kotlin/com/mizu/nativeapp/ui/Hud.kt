package com.mizu.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.mizu.nativeapp.render.Theme
import com.mizu.nativeapp.render.withAlpha
import com.mizu.nativeapp.sim.Calibration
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

/** The pill shows Spilling until this long (s) after the last drop leaves; the log uses the same window. */
const val SPILL_HOLD = 0.9
/** Full scale of the speed gauge, km/h. */
private const val SPEEDO_MAX = 180
/** From this speed (km/h) the gauge glows red. */
private const val SPEEDO_RED = 110
private const val RED = 0xFFFF3B30.toInt()

/**
 * The interface around the cup, drawn on the same canvas as the scene, in dp:
 * title, status pill, speed gauge, the three round buttons (water, log,
 * see-through), the bottom card with the g-meter and water left, and the two
 * panels the buttons open. Same layout and numbers as the web app's HUD.
 */
class Hud(private val density: Float) {
    enum class State(val label: String) {
        STEADY("Steady"), SLOSH("Sloshing"), SPILL("Spilling"), FLOAT("Floating"), CALIBRATE("Calibrating"), CALIBRATED("Calibrated")
    }
    enum class Target { FILL_BTN, DIAG_BTN, CLEAR_BTN, REFILL, FILL_PANEL, SLIDER, DIAG_PANEL, DIAG_COPY, DIAG_CLEAR, DIAG_CLOSE }

    // Layout, dp
    var w = 393f; private set
    var h = 852f; private set
    private var safeTop = 30f
    private var safeBottom = 0f

    var theme = Theme.NIGHT
    var state = State.STEADY; private set
    /** Told whenever the status pill changes. */
    var onState: (State) -> Unit = {}
    private var differsSince = 0.0
    private var labelSince = 0.0
    private var clock = 0.0

    private var waterValue = 100.0
    private var waterVel = 0.0
    var refillShown = false; private set
    private var refillAnim = 0f
    var fillOpen = false
    private var fillAnim = 0f
    var diagOpen = false
    var clearOn = false
    var pressed: Target? = null
    private var kmh = -2
    private var vignette = 0f
    private var calProgress = 0f

    // g-meter trail
    private val trailX = FloatArray(18)
    private val trailY = FloatArray(18)
    private var trailHead = 0

    // Hit areas, dp
    val pill = RectF(); val speedo = RectF()
    val fillBtn = RectF(); val diagBtn = RectF(); val clearBtn = RectF()
    val card = RectF(); val refill = RectF()
    val fillPanel = RectF(); val slider = RectF()
    val diagPanel = RectF(); val diagCopy = RectF(); val diagClear = RectF(); val diagClose = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /** Blurred shadows are rendered once per size into bitmaps: blurring every frame would cost GPU time for nothing. */
    private val shadowCache = HashMap<String, Bitmap>()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val soft = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val semibold = Typeface.create(Typeface.DEFAULT, 600, false)
    private val bold = Typeface.create(Typeface.DEFAULT, 700, false)
    private val medium = Typeface.create(Typeface.DEFAULT, 500, false)
    private val mono = Typeface.MONOSPACE
    private val border = LinearGradient(0f, 0f, 1f, 1f,
        intArrayOf(0x99FFFFFF.toInt(), 0x1AFFFFFF, 0x0AFFFFFF, 0x52FFFFFF), floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    private val m = Matrix()
    private val r = RectF()
    private val path = Path()
    private var vignetteShader: RadialGradient? = null

    fun layout(widthDp: Float, heightDp: Float, topInset: Float, bottomInset: Float) {
        w = widthDp; h = heightDp
        safeTop = max(topInset, 30f)
        safeBottom = bottomInset
        speedo.set(22f, safeTop + 68, 22f + 88, safeTop + 68 + 88)
        val by = safeTop + 54
        clearBtn.set(w - 22 - 44, by, w - 22, by + 44)
        diagBtn.set(w - 74 - 44, by, w - 74, by + 44)
        fillBtn.set(w - 126 - 44, by, w - 126, by + 44)
        card.set(16f, h - safeBottom - 16 - 80, w - 16, h - safeBottom - 16)
        refill.set(card.right - 12 - 44, card.centerY() - 22, card.right - 12, card.centerY() + 22)
        fillPanel.set(w - 14 - 236, safeTop + 106, w - 14, safeTop + 106 + 128)
        slider.set(fillPanel.left + 16, fillPanel.top + 44, fillPanel.right - 16, fillPanel.top + 72)
        diagPanel.set(14f, safeTop + 106, w - 14, min(safeTop + 106 + 330, card.top - 12))
        val bt = diagPanel.top + 12
        diagClose.set(diagPanel.right - 12 - 30, bt, diagPanel.right - 12, bt + 30)
        diagClear.set(diagClose.left - 6 - 54, bt, diagClose.left - 6, bt + 30)
        diagCopy.set(diagClear.left - 6 - 54, bt, diagClear.left - 6, bt + 30)
        vignetteShader = RadialGradient(w / 2, h * 0.55f, max(w * 0.6f, h * 0.4f) * 1.25f,
            intArrayOf(0, 0, 0x8CE0603F.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }

    /** Which control is at (x, y), dp, or null. */
    fun hit(x: Float, y: Float): Target? {
        if (fillOpen && fillPanel.contains(x, y)) {
            val hs = RectF(slider).apply { inset(-4f, -10f) }
            return if (hs.contains(x, y)) Target.SLIDER else Target.FILL_PANEL
        }
        if (diagOpen && diagPanel.contains(x, y)) return when {
            diagCopy.contains(x, y) -> Target.DIAG_COPY
            diagClear.contains(x, y) -> Target.DIAG_CLEAR
            diagClose.contains(x, y) -> Target.DIAG_CLOSE
            else -> Target.DIAG_PANEL
        }
        if (inCircle(fillBtn, x, y)) return Target.FILL_BTN
        if (inCircle(diagBtn, x, y)) return Target.DIAG_BTN
        if (inCircle(clearBtn, x, y)) return Target.CLEAR_BTN
        if (refillShown && inCircle(refill, x, y)) return Target.REFILL
        return null
    }

    private fun inCircle(b: RectF, x: Float, y: Float) = hypot(x - b.centerX(), y - b.centerY()) <= b.width() / 2 + 6

    /** Slider value 0..1 at x (dp): the thumb's centre travels 12 dp in from each end. */
    fun sliderAt(x: Float) = ((x - slider.left - 12) / (slider.width() - 24)).coerceIn(0f, 1f)

    // ------------------------------------------------------------------ state

    /** Once a frame. `dt` in s; `speed` in m/s (NaN when unknown). Returns true when Spilling starts. */
    fun update(dt: Double, f: Forces, water: ShallowWater, particles: Particles, cal: Calibration, speed: Double, reduceMotion: Boolean): Boolean {
        clock += dt
        kmh = if (speed.isFinite()) (speed * 3.6).roundToInt() else -2
        calProgress = cal.progress.toFloat()

        var s = when {
            cal.phase == Calibration.Phase.SAMPLING -> State.CALIBRATE
            cal.phase == Calibration.Phase.DONE -> State.CALIBRATED
            particles.sinceSpill < SPILL_HOLD -> State.SPILL
            water.gEff < 0.55 -> State.FLOAT
            water.margin < 0.75 -> State.SLOSH
            else -> State.STEADY
        }
        // Hysteresis: the label changes once the shown state has been wrong for 220 ms,
        // then shows whatever is true now. Spilling and calibration show at once.
        if (s == state) differsSince = clock
        val instant = s == State.SPILL || s == State.CALIBRATE || s == State.CALIBRATED
        if (!instant && clock - differsSince < 0.22) s = state
        var spillStarted = false
        if (s != state) {
            spillStarted = s == State.SPILL
            state = s
            differsSince = clock
            labelSince = clock
            onState(s)
        }

        // Spring the readout towards the real value instead of jumping
        val target = water.fraction() * 100
        if (reduceMotion) { waterValue = target; waterVel = 0.0 } else {
            val ww = 2 * PI / 0.4
            val step = min(0.05, dt)
            waterVel += (ww * ww * (target - waterValue) - 2 * ww * waterVel) * step
            waterValue += waterVel * step
        }
        refillShown = water.fraction() < 0.995
        refillAnim = approach(refillAnim, if (refillShown) 1f else 0f, dt, 0.25)
        fillAnim = approach(fillAnim, if (fillOpen) 1f else 0f, dt, 0.18)
        vignette = (max(0.0, 1 - particles.sinceSpill / 0.6) * 0.9).toFloat()

        // g-meter trail
        val (px, py) = meterDot(f)
        trailHead = (trailHead + 1) % trailX.size
        trailX[trailHead] = px
        trailY[trailHead] = py
        return spillStarted
    }

    private fun approach(v: Float, to: Float, dt: Double, time: Double): Float {
        val step = (dt / time).toFloat()
        return if (v < to) min(to, v + step) else max(to, v - step)
    }

    private fun meterDot(f: Forces): Pair<Float, Float> {
        val rr = 25f
        val full = 0.6f
        // Dot shows where the water is pushed: opposite to the car's acceleration
        var px = (-f.ax / full * rr).toFloat()
        var py = (f.ay / full * rr).toFloat()
        val mm = hypot(px, py)
        if (mm > rr) { px *= rr / mm; py *= rr / mm }
        return px to py
    }

    // ------------------------------------------------------------------ drawing

    private fun glass(c: Canvas, rect: RectF, radius: Float, tint: Int, glow: Int = 0) {
        // Shadow outside the shape only, like a CSS box-shadow under translucent glass
        c.save()
        path.rewind()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        c.clipOutPath(path)
        val blur = 12f
        val bmp = shadowBitmap(rect.width(), rect.height(), radius, if (glow != 0) glow else 0x52000000, blur)
        val pad = blur * 2
        val dy = if (glow != 0) 0f else 6f
        r.set(rect.left - pad, rect.top - pad + dy, rect.right + pad, rect.bottom + pad + dy)
        c.drawBitmap(bmp, null, r, bitmapPaint)
        c.restore()
        fill.color = tint
        c.drawRoundRect(rect, radius, radius, fill)
        m.setScale(rect.width(), rect.height())
        m.postTranslate(rect.left, rect.top)
        border.setLocalMatrix(m)
        stroke.color = Color.WHITE
        stroke.shader = border
        stroke.strokeWidth = 1f
        r.set(rect); r.inset(0.5f, 0.5f)
        c.drawRoundRect(r, radius - 0.5f, radius - 0.5f, stroke)
        stroke.shader = null
    }

    private fun shadowBitmap(w: Float, h: Float, radius: Float, color: Int, blur: Float): Bitmap {
        val key = "${w.roundToInt()}x${h.roundToInt()}r${radius}c$color"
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

    /** A soft round glow: a radial gradient, cheap on the GPU. */
    private fun softDot(c: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        soft.shader = RadialGradient(x, y, radius, intArrayOf(color, color.withAlpha(0.0)), null, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, radius, soft)
        soft.shader = null
    }

    private fun press(t: Target, c: Canvas, b: RectF) {
        if (pressed == t) c.scale(0.92f, 0.92f, b.centerX(), b.centerY())
    }

    fun draw(c: Canvas, f: Forces, water: ShallowWater, fillMl: Int, fillCaption: String, fillPos: (Int) -> Float, diag: Diag, stats: List<Pair<String, String>>) {
        val t = theme
        // Spill vignette
        if (vignette > 0.01f) {
            fill.shader = vignetteShader
            fill.alpha = (vignette * 255).toInt()
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
            fill.alpha = 255
        }

        // Title
        text.typeface = bold; text.textSize = 30f; text.color = t.fg; text.textAlign = Paint.Align.LEFT
        text.letterSpacing = -0.02f
        c.drawText("Mizu", 22f, safeTop + 10 + 27, text)
        text.typeface = medium; text.textSize = 13f; text.color = t.fg2; text.letterSpacing = 0.01f
        c.drawText("水 · keep every drop", 22f, safeTop + 10 + 32 + 16, text)
        text.letterSpacing = 0f

        drawPill(c)
        drawSpeedo(c)
        drawButton(c, Target.FILL_BTN, fillBtn, fillOpen) { drawDropIcon(c, it, fillOpen) }
        drawButton(c, Target.DIAG_BTN, diagBtn, diagOpen) { drawLinesIcon(c, it) }
        drawButton(c, Target.CLEAR_BTN, clearBtn, clearOn) { drawCupIcon(c, it, clearOn) }
        drawCard(c, f)
        if (fillAnim > 0f) drawFillPanel(c, fillMl, fillCaption, fillPos)
        if (diagOpen) drawDiag(c, diag, stats)
    }

    private fun drawPill(c: Canvas) {
        val t = theme
        text.typeface = semibold; text.textSize = 13f
        val label = state.label
        val tw = text.measureText(label)
        val pw = max(108f, 11 + 7 + 7 + tw + 13)
        pill.set(w - 22 - pw, safeTop + 14, w - 22, safeTop + 44)
        val spill = state == State.SPILL
        val tint = when {
            spill -> if (t.night) 0x61E0603F else 0x80E0603F.toInt()
            else -> t.glassTint
        }
        glass(c, pill, 15f, tint)
        val dot = when (state) {
            State.SLOSH -> 0xFFF2B75B.toInt()
            State.SPILL -> 0xFFFF8A6A.toInt()
            State.FLOAT -> if (t.night) Color.WHITE else t.fg
            State.CALIBRATE -> 0xFF0A84FF.toInt()
            State.CALIBRATED -> 0xFF30D158.toInt()
            State.STEADY -> t.accent
        }
        val x0 = pill.centerX() - (7 + 7 + tw) / 2
        var a = 1.0
        if (state == State.CALIBRATE) a = 0.35 + 0.65 * (0.5 + 0.5 * sin(clock * PI / 0.8))
        if (t.night) {
            softDot(c, x0 + 3.5f, pill.centerY(), 8f, dot.withAlpha(0.7 * a))
        }
        fill.color = dot.withAlpha(a)
        c.drawCircle(x0 + 3.5f, pill.centerY(), 3.5f, fill)
        // New label arrives as a material: fades and rises in over 240 ms
        val k = min(1.0, (clock - labelSince) / 0.24).toFloat()
        val e = 1 - (1 - k) * (1 - k)
        text.color = (if (spill || t.night) Color.WHITE else t.fg).withAlpha(e.toDouble())
        c.drawText(label, x0 + 14, pill.centerY() + 4.5f + (1 - e) * 3, text)
        if (state == State.CALIBRATE) {
            fill.color = 0x26FFFFFF
            c.drawRect(pill.left + 14, pill.bottom - 6, pill.right - 14, pill.bottom - 4, fill)
            fill.color = 0xFF0A84FF.toInt()
            c.drawRect(pill.left + 14, pill.bottom - 6, pill.left + 14 + (pill.width() - 28) * calProgress, pill.bottom - 4, fill)
        }
    }

    private fun drawSpeedo(c: Canvas) {
        val t = theme
        val known = kmh >= 0
        val fast = known && kmh >= SPEEDO_RED
        val tint = if (fast) (if (t.night) 0x3DFF3B30 else 0x4DFF3B30) else if (t.night) t.cardTint else t.glassTint
        glass(c, speedo, 44f, tint, glow = if (fast) 0xA6FF3B30.toInt() else 0)
        val fg = if (fast) 0xFFFFD9D5.toInt() else if (t.night) Color.WHITE else t.fg
        val cx = speedo.centerX()
        val cy = speedo.centerY()
        val k = speedo.width() / 100f
        val rad = 40 * k
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeWidth = 5 * k
        stroke.color = fg.withAlpha(0.16)
        c.drawArc(r, 150f, 240f, false, stroke)
        // Ticks every 30 km/h
        stroke.strokeWidth = 1.4f * k
        stroke.color = fg.withAlpha(0.45)
        for (i in 0..6) {
            val a = Math.toRadians(150.0 + 240.0 * i / 6)
            c.drawLine(cx + (30.5 * k * cos(a)).toFloat(), cy + (30.5 * k * sin(a)).toFloat(),
                cx + (34 * k * cos(a)).toFloat(), cy + (34 * k * sin(a)).toFloat(), stroke)
        }
        if (known && kmh > 0) {
            val p = min(1f, kmh / SPEEDO_MAX.toFloat())
            stroke.strokeWidth = 5 * k
            stroke.color = if (fast) RED else if (t.night) 0xFF9FD6F5.toInt() else 0xFF2F86C8.toInt()
            if (fast) stroke.setShadowLayer(3f, 0f, 0f, 0xE6FF3B30.toInt())
            c.drawArc(r, 150f, 240f * p, false, stroke)
            stroke.clearShadowLayer()
        }
        stroke.strokeCap = Paint.Cap.BUTT
        text.textAlign = Paint.Align.CENTER
        text.typeface = semibold; text.textSize = 26f; text.letterSpacing = -0.03f
        text.color = if (fast) Color.WHITE else fg
        if (fast) text.setShadowLayer(10f, 0f, 0f, 0xE6FF3B30.toInt())
        c.drawText(if (known) kmh.toString() else "–", cx, cy + 9 - 4, text)
        text.clearShadowLayer()
        text.textSize = 10f; text.letterSpacing = 0.04f
        text.color = fg.withAlpha(0.6)
        c.drawText("km/h", cx, speedo.bottom - 15, text)
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
    }

    private inline fun drawButton(c: Canvas, t: Target, b: RectF, on: Boolean, icon: (Int) -> Unit) {
        c.save()
        press(t, c, b)
        val night = theme.night
        val tint = if (on) 0x6B5AC8FA else if (night) 0x52465270 else theme.glassTint
        glass(c, b, 22f, tint)
        icon(if (on || night) Color.WHITE else theme.fg)
        c.restore()
    }

    /** 24-unit icon box centred on the button, drawn at 20 dp. */
    private fun iconBox(b: RectF) = (b.centerX() - 10) to (b.centerY() - 10)

    private fun drawCupIcon(c: Canvas, color: Int, on: Boolean) {
        val (x, y) = iconBox(clearBtn)
        val k = 20f / 24
        c.save(); c.translate(x, y); c.scale(k, k)
        path.rewind(); path.moveTo(6.1f, 11.5f); path.lineTo(17.9f, 11.5f); path.lineTo(17f, 20f); path.lineTo(7f, 20f); path.close()
        fill.color = if (on) 0xE69DD5F5.toInt() else color.withAlpha(0.25)
        c.drawPath(path, fill)
        path.rewind(); path.moveTo(5f, 5f); path.lineTo(19f, 5f); path.lineTo(17.4f, 20f); path.lineTo(6.6f, 20f); path.close()
        stroke.color = color; stroke.strokeWidth = 1.8f; stroke.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, stroke)
        c.restore()
    }

    private fun drawLinesIcon(c: Canvas, color: Int) {
        val (x, y) = iconBox(diagBtn)
        val k = 20f / 24
        c.save(); c.translate(x, y); c.scale(k, k)
        stroke.color = color; stroke.strokeWidth = 1.8f; stroke.strokeCap = Paint.Cap.ROUND
        c.drawLine(5f, 6.5f, 19f, 6.5f, stroke)
        c.drawLine(5f, 10.5f, 19f, 10.5f, stroke)
        c.drawLine(5f, 14.5f, 14f, 14.5f, stroke)
        c.drawLine(5f, 18.5f, 11f, 18.5f, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        c.restore()
    }

    private fun drawDropIcon(c: Canvas, color: Int, on: Boolean) {
        val (x, y) = iconBox(fillBtn)
        val k = 20f / 24
        c.save(); c.translate(x, y); c.scale(k, k)
        // Drop: M12 3.5 c3.4 4.3 5.6 7.6 5.6 10.4 a5.6 5.6 0 0 1 -11.2 0 c0 -2.8 2.2 -6.1 5.6 -10.4z
        path.rewind()
        path.moveTo(12f, 3.5f)
        path.cubicTo(15.4f, 7.8f, 17.6f, 11.1f, 17.6f, 13.9f)
        path.arcTo(6.4f, 8.3f, 17.6f, 19.5f, 0f, 180f, false)
        path.cubicTo(6.4f, 11.1f, 8.6f, 7.8f, 12f, 3.5f)
        path.close()
        // Water in the lower half
        c.save()
        c.clipRect(0f, 13.2f, 24f, 24f)
        fill.color = if (on) 0xE69DD5F5.toInt() else color.withAlpha(0.25)
        c.drawPath(path, fill)
        c.restore()
        stroke.color = color; stroke.strokeWidth = 1.8f; stroke.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, stroke)
        c.restore()
    }

    private fun drawCard(c: Canvas, f: Forces) {
        glass(c, card, 28f, theme.cardTint)
        // g-meter, 120 × 60 at the left
        val gx = card.left + 14
        val gy = card.centerY() - 30
        val cx = gx + 30
        val cy = gy + 30
        val rr = 25f
        stroke.color = 0x29FFFFFF
        stroke.strokeWidth = 1f
        c.drawCircle(cx, cy, rr, stroke)
        c.drawCircle(cx, cy, rr / 2, stroke)
        c.drawLine(cx - rr, cy, cx + rr, cy, stroke)
        c.drawLine(cx, cy - rr, cx, cy + rr, stroke)
        val n = trailX.size
        for (i in 1..n) {
            val k = (trailHead + i) % n
            fill.color = 0xFF9DD5F5.toInt().withAlpha((i - 1.0) / n * 0.35)
            c.drawCircle(cx + trailX[k], cy + trailY[k], 2.5f, fill)
        }
        fill.color = 0xFF9DD5F5.toInt()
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
        stroke.color = if (light) Color.WHITE else 0xFF9DD5F5.toInt()
        if (abs(yv - mid) > 0.1f) c.drawLine(bx, mid, bx, yv, stroke)
        else c.drawPoint(bx, mid, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        text.textAlign = Paint.Align.LEFT
        text.typeface = semibold; text.textSize = 10f; text.color = 0x99FFFFFF.toInt()
        c.drawText("G", gx + 90, top + 6 + 3.5f, text)
        text.textSize = 13f; text.color = 0xEBFFFFFF.toInt()
        c.drawText("%.1f".format(1 + f.az), gx + 90, mid + 4 + 4.5f, text)

        // Water left, springing towards the real value
        val right = card.right - 12 - 44 - 10
        text.textAlign = Paint.Align.RIGHT
        text.typeface = semibold; text.textSize = 17f; text.color = 0x99FFFFFF.toInt()
        val pctW = text.measureText("%")
        c.drawText("%", right, card.centerY() + 17, text)
        text.textSize = 32f; text.color = Color.WHITE; text.letterSpacing = -0.025f
        text.fontFeatureSettings = "tnum"
        c.drawText(waterValue.roundToInt().coerceIn(0, 100).toString(), right - pctW - 1, card.centerY() + 17, text)
        text.letterSpacing = 0.08f; text.textSize = 11f; text.color = 0xB3FFFFFF.toInt()
        c.drawText("WATER", right, card.centerY() - 17, text)
        text.letterSpacing = 0f
        text.fontFeatureSettings = null
        text.textAlign = Paint.Align.LEFT

        // Refill: only when there is something to refill
        if (refillAnim > 0f) {
            c.save()
            val s = (0.8f + 0.2f * refillAnim) * if (pressed == Target.REFILL) 0.92f else 1f
            c.scale(s, s, refill.centerX(), refill.centerY())
            c.saveLayerAlpha(refill.left - 20, refill.top - 20, refill.right + 20, refill.bottom + 30, (refillAnim * 255).toInt())
            glass(c, refill, 22f, 0x389DD5F5)
            val (x, y) = iconBox(refill)
            val k = 20f / 24
            c.translate(x, y); c.scale(k, k)
            stroke.color = Color.WHITE; stroke.strokeWidth = 2f; stroke.strokeCap = Paint.Cap.ROUND; stroke.strokeJoin = Paint.Join.ROUND
            // M20 12 a8 8 0 1 1 -2.34 -5.66 ; M20 4 v4.5 h-4.5
            r.set(4f, 4f, 20f, 20f)
            c.drawArc(r, 0f, 315f, false, stroke)
            path.rewind(); path.moveTo(20f, 4f); path.lineTo(20f, 8.5f); path.lineTo(15.5f, 8.5f)
            c.drawPath(path, stroke)
            stroke.strokeCap = Paint.Cap.BUTT
            c.restore()
            c.restore()
        }
    }

    private fun drawFillPanel(c: Canvas, fillMl: Int, caption: String, fillPos: (Int) -> Float) {
        val t = theme
        val e = 1 - (1 - fillAnim) * (1 - fillAnim)
        c.save()
        // Grows from under the water button
        val s = 0.94f + 0.06f * e
        c.scale(s, s, fillBtn.centerX(), fillPanel.top)
        c.translate(0f, -4 * (1 - e))
        c.saveLayerAlpha(fillPanel.left - 30, fillPanel.top - 30, fillPanel.right + 30, fillPanel.bottom + 40, (e * 255).toInt())
        glass(c, fillPanel, 24f, if (t.night) 0xC7161B26.toInt() else 0xD1F6F6F8.toInt())
        val fg = if (t.night) Color.WHITE else t.fg
        text.color = fg
        text.typeface = semibold; text.textSize = 15f; text.textAlign = Paint.Align.LEFT
        c.drawText("Water", fillPanel.left + 16, fillPanel.top + 14 + 14, text)
        text.textSize = 18.5f; text.textAlign = Paint.Align.RIGHT; text.fontFeatureSettings = "tnum"
        c.drawText("$fillMl ml", fillPanel.right - 16, fillPanel.top + 14 + 15, text)
        text.fontFeatureSettings = null

        // Track, progress and thumb
        val p = fillPos(fillMl)
        val tx0 = slider.left
        val tx1 = slider.right
        val ty = slider.centerY()
        val thumbX = tx0 + 12 + (tx1 - tx0 - 24) * p
        fill.color = if (t.night) 0x29FFFFFF else 0x24141A28
        r.set(tx0, ty - 3, tx1, ty + 3)
        c.drawRoundRect(r, 3f, 3f, fill)
        fill.color = if (t.night) 0xFF5AC8FA.toInt() else 0xFF2F86C8.toInt()
        r.set(tx0, ty - 3, thumbX, ty + 3)
        c.drawRoundRect(r, 3f, 3f, fill)
        softDot(c, thumbX, ty + 2, 15f, 0x59000000)
        fill.color = Color.WHITE
        c.drawCircle(thumbX, ty, 12f, fill)
        if (pressed == Target.SLIDER) {
            fill.color = 0x335AC8FA
            c.drawCircle(thumbX, ty, 20f, fill)
        }

        // Scale: the ends, and a notch at the default
        text.textAlign = Paint.Align.CENTER; text.textSize = 10.5f; text.typeface = medium
        for (mark in intArrayOf(50, 150, 250, 310)) {
            val x = tx0 + 12 + (tx1 - tx0 - 24) * fillPos(mark)
            val def = mark == 250
            val a = if (def) 0.85 else 0.5
            stroke.color = fg.withAlpha(a); stroke.strokeWidth = if (def) 2f else 1f
            c.drawLine(x, slider.bottom + 2, x, slider.bottom + 6, stroke)
            text.color = fg.withAlpha(a)
            text.typeface = if (def) semibold else medium
            c.drawText(mark.toString(), x, slider.bottom + 17, text)
        }
        text.textAlign = Paint.Align.LEFT; text.typeface = medium; text.textSize = 12f
        text.color = fg.withAlpha(0.7)
        c.drawText(caption, fillPanel.left + 16, fillPanel.bottom - 14, text)
        c.restore()
        c.restore()
    }

    private fun drawDiag(c: Canvas, diag: Diag, stats: List<Pair<String, String>>) {
        val t = theme
        glass(c, diagPanel, 24f, if (t.night) 0xF0161B26.toInt() else 0xF2F6F6F8.toInt())
        val fg = if (t.night) Color.WHITE else t.fg
        text.color = fg; text.typeface = semibold; text.textSize = 15f; text.textAlign = Paint.Align.LEFT
        c.drawText("Diagnostics", diagPanel.left + 14, diagPanel.top + 12 + 20, text)
        for ((b, label, target) in listOf(Triple(diagCopy, "Copy", Target.DIAG_COPY), Triple(diagClear, "Clear", Target.DIAG_CLEAR), Triple(diagClose, "✕", Target.DIAG_CLOSE))) {
            fill.color = fg.withAlpha(if (pressed == target) 0.22 else 0.12)
            c.drawRoundRect(b, 15f, 15f, fill)
            text.textAlign = Paint.Align.CENTER; text.textSize = 12f; text.typeface = medium; text.color = fg
            c.drawText(label, b.centerX(), b.centerY() + 4, text)
        }
        text.textAlign = Paint.Align.LEFT

        // Stats grid: three columns of name and value
        text.typeface = mono; text.textSize = 10.5f
        val gx = diagPanel.left + 12
        val gy = diagPanel.top + 52
        val rows = (stats.size + 2) / 3
        val colW = (diagPanel.width() - 24) / 3
        fill.color = 0x38000000
        r.set(gx, gy, diagPanel.right - 12, gy + 10 + rows * 14f)
        c.drawRoundRect(r, 14f, 14f, fill)
        for ((i, kv) in stats.withIndex()) {
            val col = i % 3
            val row = i / 3
            val x = gx + 8 + col * colW
            val y = gy + 17 + row * 14f
            text.color = fg.withAlpha(0.55)
            c.drawText(kv.first, x, y, text)
            text.color = fg
            val kw = text.measureText(kv.first + " ")
            c.drawText(ellipsize(kv.second, colW - kw - 10), x + kw, y, text)
        }

        // Log, newest at the bottom
        val logTop = gy + 10 + rows * 14f + 10
        val lineH = 14f
        val fit = ((diagPanel.bottom - 10 - logTop) / lineH).toInt()
        val from = max(0, diag.entries.size - fit)
        var y = logTop + 10
        for (i in from until diag.entries.size) {
            val e = diag.entries[i]
            text.color = when (e.kind) {
                Diag.Kind.ERROR -> 0xFFFF6B5B.toInt()
                Diag.Kind.WARN -> 0xFFF2B75B.toInt()
                Diag.Kind.INFO -> fg.withAlpha(0.6)
                Diag.Kind.EVENT -> fg
            }
            val line = "%6.1f  %s".format(e.t, e.msg)
            c.drawText(ellipsize(line, diagPanel.width() - 28), diagPanel.left + 14, y, text)
            y += lineH
        }
    }

    private fun ellipsize(s: String, width: Float): String {
        if (text.measureText(s) <= width) return s
        val n = text.breakText(s, true, width - text.measureText("…"), null)
        return s.substring(0, max(0, n)) + "…"
    }
}
