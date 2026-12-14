package com.mizu.nativeapp

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Canvas
import android.os.Build
import android.provider.Settings
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.mizu.nativeapp.engine.Engine
import com.mizu.nativeapp.engine.FILL_DEFAULT
import com.mizu.nativeapp.engine.FILL_MAX
import com.mizu.nativeapp.engine.FILL_MIN
import com.mizu.nativeapp.engine.FILL_STEP
import com.mizu.nativeapp.render.CupRenderer
import com.mizu.nativeapp.render.SCENE_W
import com.mizu.nativeapp.render.Theme
import com.mizu.nativeapp.sim.Calibration
import com.mizu.nativeapp.ui.Diag
import com.mizu.nativeapp.ui.Hud
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The screen: the scene and the cup (CupRenderer) in scene points, the
 * interface (Hud) in dp, on one hardware-accelerated canvas. The simulation
 * itself runs in [Engine] on its own thread; this view only draws it once per
 * display frame and turns taps into actions.
 */
@SuppressLint("ViewConstructor")
class MizuView(private val activity: MainActivity) : View(activity), Choreographer.FrameCallback {
    private val e = Engine
    private val density = resources.displayMetrics.density
    private val hud = Hud(density)
    private val renderer = CupRenderer()

    private var lastFrameNs = 0L
    private var running = false
    private var fillLogged = e.fillMl
    private var reduceMotion = false
    private var dialog: AlertDialog? = null
    private var topInsetDp = 0f
    private var bottomInsetDp = 0f
    private var wasDriving = false

    // Touch
    private var downTarget: Hud.Target? = null
    private var cupDown: Triple<Float, Float, Long>? = null

    init {
        isHapticFeedbackEnabled = true
        renderer.clear = e.prefs.getBoolean("clear", false)
        hud.clearOn = renderer.clear
        applyTheme(resources.configuration)
    }

    fun applyTheme(cfg: Configuration) {
        val night = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        hud.theme = if (night) Theme.NIGHT else Theme.DAY
        reduceMotion = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        renderer.motion = if (reduceMotion) 0f else 1f
    }

    fun logScreen() {
        val dm = resources.displayMetrics
        e.diag.log("Screen ${(dm.widthPixels / density).roundToInt()}×${(dm.heightPixels / density).roundToInt()} dp, see-through ${if (renderer.clear) "on" else "off"}", Diag.Kind.INFO)
    }

    // ------------------------------------------------------------------ lifecycle

    fun resume() {
        if (running) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        if (hud.fillOpen) toggleFill(false)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cut = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        topInsetDp = cut.top / density
        bottomInsetDp = cut.bottom / density
        layoutHud()
        return insets
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        renderer.setSceneHeight(h / (w / SCENE_W))
        layoutHud()
    }

    private fun layoutHud() {
        if (width == 0) return
        hud.layout(width / density, height / density, topInsetDp, bottomInsetDp)
    }

    // ------------------------------------------------------------------ frame loop

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        val dtMs = if (lastFrameNs == 0L) 0.0 else (frameTimeNanos - lastFrameNs) / 1e6
        lastFrameNs = frameTimeNanos
        synchronized(e.lock) {
            val cal = if (e.calibration.phase == Calibration.Phase.SAMPLING) e.calibration.progress.toFloat() else -1f
            hud.driving = e.driving
            hud.update(min(0.1, dtMs / 1000), e.felt, e.water, e.particles, cal, e.car.speed, reduceMotion)
        }
        // Driving: drop whatever the finger was doing and close the calibrate question
        if (e.driving && !wasDriving) {
            downTarget = null; hud.pressed = null; cupDown = null
            dialog?.dismiss()
        }
        wasDriving = e.driving
        if (dtMs > 0) e.diag.frame(dtMs, e.physMs)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val zoom = width / SCENE_W
        synchronized(e.lock) {
            c.save()
            c.scale(zoom, zoom)
            renderer.draw(c, e.car, e.water, e.particles, hud.theme)
            c.restore()
            c.save()
            c.scale(density, density)
            hud.draw(c, e.felt, e.water, e.fillMl, fillCaption(), ::fillPos)
            c.restore()
        }
    }

    // ------------------------------------------------------------------ touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val x = ev.x / density
        val y = ev.y / density
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val t = hud.hit(x, y)
                downTarget = t
                hud.pressed = t
                when {
                    t == Hud.Target.SLIDER -> setFillFrom(x)
                    t != null -> {}
                    hud.fillOpen -> toggleFill(false) // tap outside closes the panel
                    e.driving -> {}
                    else -> {
                        val zoom = width / SCENE_W
                        if (dialog == null && renderer.hitCup(ev.x / zoom, ev.y / zoom)) cupDown = Triple(ev.x / zoom, ev.y / zoom, ev.eventTime)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (downTarget == Hud.Target.SLIDER) setFillFrom(x)
                val cd = cupDown
                if (cd != null) {
                    val zoom = width / SCENE_W
                    if (hypot(ev.x / zoom - cd.first, ev.y / zoom - cd.second) >= 10) cupDown = null
                }
            }
            MotionEvent.ACTION_UP -> {
                val t = downTarget
                if (t != null && t != Hud.Target.SLIDER && hud.hit(x, y) == t) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    act(t)
                }
                if (t == Hud.Target.SLIDER) logFill()
                // A deliberate tap on the cup: starts and ends on it, under 10 pt and 600 ms
                val cd = cupDown
                if (cd != null && ev.eventTime - cd.third < 600) {
                    val zoom = width / SCENE_W
                    if (renderer.hitCup(ev.x / zoom, ev.y / zoom)) askToCalibrate()
                }
                cupDown = null
                downTarget = null
                hud.pressed = null
            }
            MotionEvent.ACTION_CANCEL -> {
                cupDown = null; downTarget = null; hud.pressed = null
            }
        }
        return true
    }

    private fun act(t: Hud.Target) {
        when (t) {
            Hud.Target.TITLE -> activity.openSettings()
            Hud.Target.FILL_BTN -> toggleFill(!hud.fillOpen)
            Hud.Target.CLEAR_BTN -> setClear(!renderer.clear)
            Hud.Target.REFILL -> refill()
            else -> {}
        }
    }

    private fun setClear(on: Boolean) {
        renderer.clear = on
        hud.clearOn = on
        e.prefs.edit().putBoolean("clear", on).apply()
        e.diag.log("See-through ${if (on) "on" else "off"}")
    }

    private fun toggleFill(open: Boolean) {
        hud.fillOpen = open
        if (!open) logFill()
    }

    fun refill() {
        if (dialog != null || e.driving) return
        e.refill()
    }

    // ------------------------------------------------------------------ water volume

    private fun fillPos(ml: Int) = (ml - FILL_MIN).toFloat() / (FILL_MAX - FILL_MIN)

    private fun fillCaption(): String {
        val g = e.water.geometry
        val z = g.levelFor(e.fillMl.toDouble())
        return "${(e.fillMl / g.mlAt(g.height) * 100).roundToInt()}% of the brim · ${"%.1f".format(g.height - z)} cm to the rim"
    }

    private fun setFillFrom(x: Float) {
        val raw = FILL_MIN + hud.sliderAt(x) * (FILL_MAX - FILL_MIN)
        val next = ((raw / FILL_STEP).roundToInt() * FILL_STEP).coerceIn(FILL_MIN, FILL_MAX)
        if (next == e.fillMl) return
        fillHaptic(e.fillMl, next)
        e.setFill(next)
    }

    private fun logFill() {
        if (e.fillMl == fillLogged) return
        e.diag.log("Water set to ${e.fillMl} ml (%.2f cm deep)".format(e.water.geometry.levelFor(e.fillMl.toDouble())))
        fillLogged = e.fillMl
    }

    /**
     * Haptics while sliding, like detents: a light tick every 10 ml, a firmer
     * one at the 250 ml default, and the firmest at either end.
     */
    private fun fillHaptic(from: Int, to: Int) {
        val modern = Build.VERSION.SDK_INT >= 34
        val crossedDefault = (from - FILL_DEFAULT) * (to - FILL_DEFAULT) <= 0 && from != FILL_DEFAULT
        val crossedTen = if (to > from) floor(from / 10.0) != floor(to / 10.0) else ceil(from / 10.0) != ceil(to / 10.0)
        val effect = when {
            to == FILL_MIN || to == FILL_MAX -> if (modern) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.LONG_PRESS
            crossedDefault -> if (modern) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CONTEXT_CLICK
            crossedTen -> if (modern) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
            else -> return
        }
        performHapticFeedback(effect)
    }

    // ------------------------------------------------------------------ calibration

    fun askToCalibrate() {
        if (dialog != null || e.driving || e.calibration.phase == Calibration.Phase.SAMPLING) return
        dialog = AlertDialog.Builder(context)
            .setTitle("Calibrate Mizu?")
            .setMessage("Stop the car and keep the phone still in its mount for a moment. Mizu will measure how the phone sits and treat that as level.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Calibrate") { _, _ -> e.calibrate() }
            .setOnDismissListener { dialog = null; activity.hideSystemBars() }
            .show()
    }
}
