package com.mizu.nativeapp

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.os.Build
import android.provider.Settings
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mizu.nativeapp.engine.Engine
import com.mizu.nativeapp.engine.FILL_MARKS
import com.mizu.nativeapp.engine.Haptics
import com.mizu.nativeapp.engine.FILL_MAX
import com.mizu.nativeapp.engine.FILL_MIN
import com.mizu.nativeapp.render.CupRenderer
import com.mizu.nativeapp.render.S
import com.mizu.nativeapp.render.SCENE_W
import com.mizu.nativeapp.render.Theme
import com.mizu.nativeapp.ui.Controls
import com.mizu.nativeapp.sim.Calibration
import com.mizu.nativeapp.ui.Diag
import com.mizu.nativeapp.ui.Hud
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The screen: the scene and the cup (CupRenderer) in scene points, and the
 * gauge and bottom card (Hud) in dp, on one hardware-accelerated canvas, with
 * the Material controls ([Controls]) on top. The simulation itself runs in
 * [Engine] on its own thread; this view only draws it once per display frame,
 * keeps the controls in step, and turns taps on the cup into calibration.
 */
@SuppressLint("ViewConstructor")
/** Water surface points (cup units) the adaptive frame rate watches. */
private val PROBE_UV = doubleArrayOf(0.0, 0.0, 0.6, 0.0, -0.6, 0.0, 0.0, 0.6, 0.0, -0.6, 0.85, 0.0, -0.85, 0.0, 0.0, 0.85, 0.0, -0.85)
/** Plus the car and g-meter (7) and the HUD's speed and refill button (2). */
private val PROBE_N = PROBE_UV.size / 2 + 9
/** Settings → Scenery (on unless turned off). */
const val PREF_SCENERY = "scenery"

/** Scene px per cm ([S]) times the scene's zoom on a 1080 px wide screen (2.75). */
private const val PX_PER_CM = S * 2.75
/** While nothing moves, look for motion about 30 times a second instead of every vsync. */
private const val CALM_CHECK_MS = 25L
/** And redraw anyway once a second, in case something changed that the probes don't see. */
private const val IDLE_FRAME_NS = 1_000_000_000L
/** Low-power mode: frames at least this far apart (60 fps, less 2 ms of vsync jitter). */
private const val LOW_POWER_FRAME_NS = 14_666_667L
/** Frames to keep drawing after the last motion: the g-meter's trail (18 dots) settling. */
private const val SETTLE_FRAMES = 18

class MizuView(private val activity: MainActivity) : View(activity), Choreographer.FrameCallback, Controls.Host {
    private val e = Engine
    private val density = resources.displayMetrics.density
    private val hud = Hud(density)
    private val renderer = CupRenderer()
    private var theme = Theme.NIGHT

    private var lastFrameNs = 0L
    private var running = false
    private var fillLogged = e.fillMl
    private var reduceMotion = false
    private var dialog: AlertDialog? = null
    private var topInsetDp = 0f
    private var bottomInsetDp = 0f
    private var wasDriving = false
    private var controls: Controls? = null
    private var fillOpen = false

    // Adaptive frame rate: a new frame every vsync (90 Hz on the A52) while anything on
    // screen moves; while nothing visibly changes (parked, water still) no new frames at all,
    // only a check for motion about 30 times a second and a safety redraw once a second
    private val probe = DoubleArray(PROBE_N)
    private val drawn = DoubleArray(PROBE_N)
    private var lastDrawNs = 0L
    private var settle = 0
    private var calm = false
    /** Battery Saver or a warm phone (set by the activity): no more than 60 fps. */
    var lowPower = false
    private var touching = false

    // Touch: a tap on the cup asks to calibrate
    private var cupDown: Triple<Float, Float, Long>? = null

    init {
        isHapticFeedbackEnabled = true
        renderer.clear = e.prefs.getBoolean("clear", false)
        applyTheme(resources.configuration)
    }

    fun applyTheme(cfg: Configuration) {
        val night = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        theme = if (night) Theme.NIGHT else Theme.DAY
        reduceMotion = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        renderer.motion = if (reduceMotion) 0f else 1f
    }

    /**
     * (Re)build the Material controls from `themed` (the main theme, day or
     * night) into `parent`, over this view. Called at start and when the
     * system switches between light and dark.
     */
    fun buildControls(parent: FrameLayout, themed: Context) {
        val open = fillOpen
        if (open) toggleFill(false)
        controls?.detach()
        val c = Controls(themed, this)
        controls = c
        parent.addView(c.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        hud.colors = c.colors
        c.setClear(renderer.clear)
        if (width > 0) c.place(hud)
        invalidate()
    }

    fun logScreen() {
        val dm = resources.displayMetrics
        e.diag.log("Screen ${(dm.widthPixels / density).roundToInt()}×${(dm.heightPixels / density).roundToInt()} dp, see-through ${if (renderer.clear) "on" else "off"}", Diag.Kind.INFO)
    }

    // ------------------------------------------------------------------ lifecycle

    fun resume() {
        // Settings may have changed it while Mizu was in the background
        renderer.scenery = e.prefs.getBoolean(PREF_SCENERY, true)
        if (running) return
        running = true
        calm = false
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        if (fillOpen) toggleFill(false)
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
        controls?.place(hud)
    }

    // ------------------------------------------------------------------ frame loop

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dtMs = if (lastFrameNs == 0L) 0.0 else (frameTimeNanos - lastFrameNs) / 1e6
        lastFrameNs = frameTimeNanos
        val driving: Boolean
        val moving: Boolean
        synchronized(e.lock) {
            val cal = if (e.calibration.phase == Calibration.Phase.SAMPLING) e.calibration.progress.toFloat() else -1f
            driving = e.driving
            hud.driving = driving
            hud.update(min(0.1, dtMs / 1000), e.felt, e.water, e.particles, cal, e.car.speed, reduceMotion)
            sample()
            moving = moving(driving)
        }
        // Views change outside the lock: the physics thread never waits on them
        controls?.frame(hud.dim, driving, hud.refillShown, hud.calProgress)
        // Driving: drop whatever the finger was doing, close the water panel and the calibrate question
        if (driving && !wasDriving) {
            cupDown = null
            if (fillOpen) toggleFill(false)
            dialog?.dismiss()
        }
        wasDriving = driving
        // Frame times only while animating: calm checks come 33 ms apart by design
        if (dtMs > 0 && !calm) e.diag.frame(dtMs, e.physMs)
        // The g-meter's trail needs a few more frames to catch up with its dot; a ripple doesn't
        if (moving && (driving || meterMoved())) settle = SETTLE_FRAMES
        val sinceDraw = frameTimeNanos - lastDrawNs
        val draw = (moving || settle > 0 || sinceDraw >= IDLE_FRAME_NS) && !(lowPower && sinceDraw < LOW_POWER_FRAME_NS)
        if (draw) {
            if (!moving) settle--
            lastDrawNs = frameTimeNanos
            System.arraycopy(probe, 0, drawn, 0, PROBE_N)
            invalidate()
        }
        calm = !draw && !moving && settle <= 0
        if (calm) Choreographer.getInstance().postFrameCallbackDelayed(this, CALM_CHECK_MS)
        else Choreographer.getInstance().postFrameCallback(this)
    }

    /** Back to checking every vsync now (a touch, the water panel): don't wait out a calm check. */
    private fun wake() {
        if (!running || !calm) return
        calm = false
        val ch = Choreographer.getInstance()
        ch.removeFrameCallback(this)
        ch.postFrameCallback(this)
    }

    /**
     * Fills [probe] with where things will be drawn, roughly in screen pixels: the
     * water surface at a few points, the view's tilt and bob, the g-meter. Under the lock.
     */
    private fun sample() {
        val w = e.water
        var i = 0
        for (k in PROBE_UV.indices step 2) probe[i++] = (w.level + w.height(PROBE_UV[k], PROBE_UV[k + 1])) * PX_PER_CM
        val car = e.car
        probe[i++] = car.pitch * 126; probe[i++] = car.roll * 40; probe[i++] = car.heave * 1.7; probe[i++] = car.heading * 20
        val f = e.felt
        probe[i++] = f.ax * 110; probe[i++] = f.ay * 110; probe[i++] = f.az * 63
        probe[i++] = hud.kmhShown.toDouble(); probe[i] = if (hud.refillShown) 1.0 else 0.0
    }

    /** The g-meter dot moved (the probes after the water points and the car's four). */
    private fun meterMoved(): Boolean {
        val i = PROBE_UV.size / 2 + 4
        return abs(probe[i] - drawn[i]) > 0.33 || abs(probe[i + 1] - drawn[i + 1]) > 0.33
    }

    /** Anything moved more than a third of a pixel since the last drawn frame, or is moving by itself. */
    private fun moving(driving: Boolean): Boolean {
        if (driving || touching || fillOpen || hud.animating || e.particles.drops.isNotEmpty() ||
            e.calibration.phase == Calibration.Phase.SAMPLING || (e.car.speed.isFinite() && e.car.speed > 0.5)) return true
        for (k in 0 until PROBE_N) if (abs(probe[k] - drawn[k]) > 0.33) return true
        return false
    }

    override fun onDraw(c: Canvas) {
        val zoom = width / SCENE_W
        synchronized(e.lock) {
            c.save()
            c.scale(zoom, zoom)
            renderer.PERF = e.perfSkip
            renderer.zoom = zoom
            renderer.draw(c, e.car, e.water, e.particles, theme)
            c.restore()
            if (controls != null && (e.perfSkip and 32) == 0) {
                c.save()
                c.scale(density, density)
                hud.draw(c, e.felt)
                c.restore()
            }
        }
    }

    // ------------------------------------------------------------------ touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // Touches on the controls never reach here: this is the scene around them
        val zoom = width / SCENE_W
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                wake()
                cupDown = null
                when {
                    fillOpen -> toggleFill(false) // a tap outside closes the panel, and does nothing else
                    e.driving -> {}
                    dialog == null && renderer.hitCup(ev.x / zoom, ev.y / zoom) -> cupDown = Triple(ev.x / zoom, ev.y / zoom, ev.eventTime)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val cd = cupDown
                if (cd != null && hypot(ev.x / zoom - cd.first, ev.y / zoom - cd.second) >= 10) cupDown = null
            }
            MotionEvent.ACTION_UP -> {
                touching = false
                // A deliberate tap on the cup: starts and ends on it, under 10 pt and 600 ms
                val cd = cupDown
                if (cd != null && ev.eventTime - cd.third < 600 && renderer.hitCup(ev.x / zoom, ev.y / zoom)) askToCalibrate()
                cupDown = null
            }
            MotionEvent.ACTION_CANCEL -> { cupDown = null; touching = false }
        }
        return true
    }

    // ------------------------------------------------------------------ controls

    // While driving the controls ignore touches (Controls); these also cover clicks from TalkBack or a keyboard
    override fun openSettings() { if (!e.driving) activity.openSettings() }
    override fun fillButton() { if (!e.driving) toggleFill(!fillOpen) }
    override fun clearButton() { if (!e.driving) setClear(!renderer.clear) }
    override fun refillButton() = refill()

    override fun slide(ml: Int) {
        val next = ml.coerceIn(FILL_MIN, FILL_MAX)
        if (next == e.fillMl) return
        fillHaptic(e.fillMl, next)
        e.setFill(next)
        controls?.setFill(next, fillCaption())
        wake()
    }

    override fun slideEnded() = logFill()

    private fun setClear(on: Boolean) {
        renderer.clear = on
        controls?.setClear(on)
        invalidate()
        e.prefs.edit().putBoolean("clear", on).apply()
        e.diag.log("See-through ${if (on) "on" else "off"}")
    }

    /** Told when the water panel opens or closes, so Back can close it first. */
    var onFillOpenChanged: ((Boolean) -> Unit)? = null

    /** Back with the water panel open closes the panel rather than the app. */
    fun closeFill() { if (fillOpen) toggleFill(false) }

    private fun toggleFill(open: Boolean) {
        fillOpen = open
        onFillOpenChanged?.invoke(open)
        wake()
        controls?.setFillOpen(open, e.fillMl, fillCaption())
        if (!open) logFill()
    }

    fun refill() {
        if (dialog != null || e.driving) return
        e.refill()
    }

    // ------------------------------------------------------------------ water volume

    /** "81% of the brim · 1.9 cm to the rim" */
    private fun fillCaption(): String = synchronized(e.lock) {
        val g = e.water.geometry
        val z = g.levelFor(e.fillMl.toDouble())
        "${(e.fillMl / g.mlAt(g.height) * 100).roundToInt()}% of the brim · ${"%.1f".format(g.height - z)} cm to the rim"
    }

    private fun logFill() {
        if (e.fillMl == fillLogged) return
        val depth = synchronized(e.lock) { e.water.geometry.levelFor(e.fillMl.toDouble()) }
        e.diag.log("Water set to ${e.fillMl} ml (%.2f cm deep)".format(depth))
        fillLogged = e.fillMl
    }

    /**
     * Haptics while sliding, like detents: a light tick every 10 ml, a firmer
     * one on a 50 ml mark (the 250 ml default is one), and the firmest at either end.
     */
    private fun fillHaptic(from: Int, to: Int) {
        val onMark = to in FILL_MARKS
        val crossedTen = if (to > from) floor(from / 10.0) != floor(to / 10.0) else ceil(from / 10.0) != ceil(to / 10.0)
        val kind = when {
            to == FILL_MIN || to == FILL_MAX -> Haptics.Kind.END
            onMark -> Haptics.Kind.MARK
            crossedTen -> Haptics.Kind.TICK
            else -> return
        }
        Haptics.play(kind)
    }

    // ------------------------------------------------------------------ calibration

    fun askToCalibrate() {
        if (dialog != null || e.driving || e.calibration.phase == Calibration.Phase.SAMPLING) return
        dialog = MaterialAlertDialogBuilder(controls?.context ?: context, R.style.ThemeOverlay_Mizu_Dialog_PrimaryAction)
            .setTitle("Calibrate Mizu?")
            .setMessage("Stop the car and keep the phone still in its mount for a moment. Mizu will measure how the phone sits and treat that as level.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Calibrate") { _, _ -> e.calibrate() }
            .setOnDismissListener { dialog = null; activity.hideSystemBars() }
            .show()
    }
}
