package com.mizu.nativeapp

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import com.mizu.nativeapp.render.CupRenderer
import com.mizu.nativeapp.render.SCENE_W
import com.mizu.nativeapp.render.Theme
import com.mizu.nativeapp.sensors.DriveStats
import com.mizu.nativeapp.sensors.GpsSpeed
import com.mizu.nativeapp.sensors.MountReason
import com.mizu.nativeapp.sensors.MotionSensor
import com.mizu.nativeapp.sensors.SensorCar
import com.mizu.nativeapp.sim.Calibration
import com.mizu.nativeapp.sim.Forces
import com.mizu.nativeapp.sim.Particles
import com.mizu.nativeapp.sim.ShallowWater
import com.mizu.nativeapp.ui.Diag
import com.mizu.nativeapp.ui.Hud
import com.mizu.nativeapp.ui.SPILL_HOLD
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val STEP = 1.0 / 120

/** Water in the cup, ml: 50–310 in 5 ml steps; 250 by default (1.9 cm below the rim). */
private const val FILL_MIN = 50
private const val FILL_MAX = 310
private const val FILL_STEP = 5
private const val FILL_DEFAULT = 250

/**
 * The whole app on one hardware-accelerated canvas: the scene and the cup
 * (CupRenderer) in scene points, the interface (Hud) in dp. Physics runs at a
 * fixed 120 Hz from the display's frame callback, as in the web app.
 */
@SuppressLint("ViewConstructor")
class MizuView(private val activity: MainActivity) : View(activity), Choreographer.FrameCallback {
    val diag = Diag()
    private val density = resources.displayMetrics.density
    private val hud = Hud(density)
    private val water = ShallowWater()
    private val particles = Particles()
    private val calibration = Calibration()
    private val car = SensorCar()
    private val renderer = CupRenderer()
    val motion = MotionSensor(context.getSystemService(SensorManager::class.java))
    val gps = GpsSpeed(context.getSystemService(LocationManager::class.java))
    private val prefs = context.getSharedPreferences("mizu", Context.MODE_PRIVATE)

    private var felt = Forces()
    private var acc = 0.0
    private var lastFrameNs = 0L
    private var running = false
    /** Spill episodes for the log: water fraction when the first drop left, or −1. */
    private var spillFrom = -1.0
    private val drive = DriveStats()
    private var startedOnce = false
    private var fillMl = prefs.getInt("fillMl", FILL_DEFAULT).coerceIn(FILL_MIN, FILL_MAX)
    private var fillLogged = fillMl
    private var reduceMotion = false
    private var dialog: AlertDialog? = null
    private var topInsetDp = 0f
    private var bottomInsetDp = 0f

    // Touch
    private var downTarget: Hud.Target? = null
    private var cupDown: Triple<Float, Float, Long>? = null

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    init {
        isHapticFeedbackEnabled = true
        water.setFill(water.geometry.levelFor(fillMl.toDouble()))
        renderer.clear = prefs.getBoolean("clear", false)
        hud.clearOn = renderer.clear
        applyTheme(resources.configuration)
        hud.onState = { s -> diag.log("State: ${s.label}", Diag.Kind.INFO) }

        calibration.onPhase { p ->
            diag.log(when (p) {
                Calibration.Phase.SAMPLING -> "Calibration started"
                Calibration.Phase.DONE -> "Calibration done"
                Calibration.Phase.IDLE -> "Calibration idle"
            })
            if (p == Calibration.Phase.SAMPLING) car.beginMount()
            if (p == Calibration.Phase.DONE) {
                if (!car.endMount()) diag.log("Mount not measured: no motion readings", Diag.Kind.ERROR)
                else {
                    val u = car.frame!!.up
                    val still = car.mountNoise < 0.5
                    diag.log("Mount measured: up = (%.2f, %.2f, %.2f) in phone axes, noise %.2f m/s²%s".format(
                        u.x, u.y, u.z, car.mountNoise, if (still) "" else ". The phone was moving: calibrate again when stopped"),
                        if (still) Diag.Kind.EVENT else Diag.Kind.WARN)
                }
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                rumble(90, 0.4)
            }
        }
        motion.onFirstReading = {
            post {
                diag.log("Motion sensor on: ${motion.accelerometer?.name ?: "?"}", Diag.Kind.INFO)
                // The mount watch measures how the phone sits once it's still (sensors/MountWatch.kt)
            }
        }
        gps.onStatus = { s -> diag.log("GPS: ${s.label}", if (s == GpsSpeed.Status.DENIED || s == GpsSpeed.Status.UNAVAILABLE) Diag.Kind.WARN else Diag.Kind.INFO) }
    }

    fun applyTheme(cfg: Configuration) {
        val night = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        hud.theme = if (night) Theme.NIGHT else Theme.DAY
        reduceMotion = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        renderer.motion = if (reduceMotion) 0f else 1f
    }

    fun logStart() {
        val dm = resources.displayMetrics
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        diag.log("Started: Mizu Native $version, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, " +
            "screen ${(dm.widthPixels / density).roundToInt()}×${(dm.heightPixels / density).roundToInt()} dp, ${fillMl} ml, see-through ${if (renderer.clear) "on" else "off"}")
        val a = motion.accelerometer
        if (a == null) diag.log("No accelerometer: the water can't follow the car", Diag.Kind.ERROR)
        else diag.log("Accelerometer: ${a.name} (${a.vendor}), fastest ${if (a.minDelay > 0) 1_000_000 / a.minDelay else 0} Hz", Diag.Kind.INFO)
    }

    // ------------------------------------------------------------------ lifecycle

    fun resume() {
        if (running) return
        running = true
        lastFrameNs = 0L
        // Back from the background, the phone may sit differently: hold the water until that's checked
        if (startedOnce) car.resumed()
        startedOnce = true
        if (!motion.start()) diag.log("Motion sensor didn't start", Diag.Kind.ERROR)
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun pause() {
        running = false
        motion.stop()
        gps.stop()
        Choreographer.getInstance().removeFrameCallback(this)
        diag.log("Paused", Diag.Kind.INFO)
        if (drive.active) diag.log("Drive so far: ${drive.s}", Diag.Kind.INFO)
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
        // The first frame after a resume has no interval: don't let a paused minute become one step
        val dtMs = if (lastFrameNs == 0L) 0.0 else (frameTimeNanos - lastFrameNs) / 1e6
        lastFrameNs = frameTimeNanos
        acc += min(0.1, dtMs / 1000)
        val t0 = SystemClock.elapsedRealtimeNanos()
        val reading = motion.latest()
        val gpsSpeed = gps.speed
        while (acc >= STEP) {
            val raw = car.step(STEP, reading, gpsSpeed)
            felt = calibration.apply(raw, STEP)
            val before = if (spillFrom < 0) water.fraction() else spillFrom
            val spills = water.step(STEP, felt)
            // Rumble once at the start of each spill, on the same step the water leaves
            if (spills.isNotEmpty() && particles.sinceSpill > 0.5) rumble(120, 0.6)
            if (spills.isNotEmpty() && spillFrom < 0) {
                spillFrom = before
                diag.log("Spill started at ${kmhText(car.speed)}", Diag.Kind.WARN)
            }
            particles.spawn(spills, water, STEP)
            particles.step(STEP, felt, water)
            acc -= STEP
        }
        val phys = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        if (hud.update(dtMs / 1000, felt, water, particles, calibration, car.speed, reduceMotion)) spillBuzz()
        val why = car.watch.wants
        if (why != null && calibration.phase == Calibration.Phase.IDLE && dialog == null) {
            val off = car.watch.offAngle.roundToInt()
            diag.log(when (why) {
                MountReason.FIRST -> "Phone still: measuring the mount"
                MountReason.NOISY -> "The mount was measured on the move: measuring again"
                MountReason.MOVED -> "Phone moved in its mount ($off° off): measuring again"
                MountReason.RESUME -> "Back from the background, phone $off° off: measuring again"
            }, if (why == MountReason.FIRST) Diag.Kind.INFO else Diag.Kind.WARN)
            calibration.start()
        }
        val counting = car.hold < 0.05 && calibration.phase == Calibration.Phase.IDLE
        val sloshing = hud.state == Hud.State.SLOSH || hud.state == Hud.State.SPILL
        drive.step(min(0.1, dtMs / 1000), car.speed, felt, counting, sloshing)?.let { diag.log("Drive: $it") }
        // A logged spill lasts as long as the pill says Spilling, so one slosh is one entry
        if (spillFrom >= 0 && hud.state != Hud.State.SPILL && particles.sinceSpill >= SPILL_HOLD) {
            val left = water.fraction()
            diag.log("Spill ended: ${lossText(spillFrom - left)}, ${"%.1f".format(left * 100)}% left", Diag.Kind.WARN)
            drive.spill((spillFrom - left) * water.geometry.mlAt(water.fullLevel))
            spillFrom = -1.0
        }
        if (dtMs > 0) diag.frame(dtMs, phys)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val zoom = width / SCENE_W
        c.save()
        c.scale(zoom, zoom)
        renderer.draw(c, car, water, particles, hud.theme)
        c.restore()
        c.save()
        c.scale(density, density)
        hud.draw(c, felt, water, fillMl, fillCaption(), ::fillPos, diag, if (hud.diagOpen) stats() else emptyList())
        c.restore()
    }

    // ------------------------------------------------------------------ touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x / density
        val y = e.y / density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val t = hud.hit(x, y)
                downTarget = t
                hud.pressed = t
                when {
                    t == Hud.Target.SLIDER -> setFillFrom(x)
                    t != null -> {}
                    hud.fillOpen -> toggleFill(false) // tap outside closes the panel
                    else -> {
                        val zoom = width / SCENE_W
                        if (dialog == null && renderer.hitCup(e.x / zoom, e.y / zoom)) cupDown = Triple(e.x / zoom, e.y / zoom, e.eventTime)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (downTarget == Hud.Target.SLIDER) setFillFrom(x)
                val cd = cupDown
                if (cd != null) {
                    val zoom = width / SCENE_W
                    if (hypot(e.x / zoom - cd.first, e.y / zoom - cd.second) >= 10) cupDown = null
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
                if (cd != null && e.eventTime - cd.third < 600) {
                    val zoom = width / SCENE_W
                    if (renderer.hitCup(e.x / zoom, e.y / zoom)) askToCalibrate()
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
            Hud.Target.FILL_BTN -> toggleFill(!hud.fillOpen)
            Hud.Target.DIAG_BTN -> toggleDiag(!hud.diagOpen)
            Hud.Target.CLEAR_BTN -> setClear(!renderer.clear)
            Hud.Target.REFILL -> refill()
            Hud.Target.DIAG_COPY -> copyDiag()
            Hud.Target.DIAG_CLEAR -> diag.clear()
            Hud.Target.DIAG_CLOSE -> toggleDiag(false)
            else -> {}
        }
    }

    private fun setClear(on: Boolean) {
        renderer.clear = on
        hud.clearOn = on
        prefs.edit().putBoolean("clear", on).apply()
        diag.log("See-through ${if (on) "on" else "off"}")
    }

    private fun toggleDiag(open: Boolean) {
        hud.diagOpen = open
        if (open) toggleFill(false)
    }

    private fun toggleFill(open: Boolean) {
        hud.fillOpen = open
        if (open) hud.diagOpen = false else logFill()
    }

    fun refill() {
        if (dialog != null) return
        diag.log("Refill (was ${(water.fraction() * 100).roundToInt()}%)")
        water.reset()
        particles.reset()
        car.reset()
        spillFrom = -1.0
    }

    // ------------------------------------------------------------------ water volume

    private fun fillPos(ml: Int) = (ml - FILL_MIN).toFloat() / (FILL_MAX - FILL_MIN)

    private fun fillCaption(): String {
        val g = water.geometry
        val z = g.levelFor(fillMl.toDouble())
        return "${(fillMl / g.mlAt(g.height) * 100).roundToInt()}% of the brim · ${"%.1f".format(g.height - z)} cm to the rim"
    }

    private fun setFillFrom(x: Float) {
        val raw = FILL_MIN + hud.sliderAt(x) * (FILL_MAX - FILL_MIN)
        val next = ((raw / FILL_STEP).roundToInt() * FILL_STEP).coerceIn(FILL_MIN, FILL_MAX)
        if (next == fillMl) return
        fillHaptic(fillMl, next)
        fillMl = next
        water.setFill(water.geometry.levelFor(fillMl.toDouble()))
        // Mid-spill, keep the episode and measure it from the new fill (a reset logged a new spill per step)
        if (spillFrom >= 0) spillFrom = water.fraction()
        prefs.edit().putInt("fillMl", fillMl).apply()
    }

    private fun logFill() {
        if (fillMl == fillLogged) return
        diag.log("Water set to $fillMl ml (%.2f cm deep)".format(water.geometry.levelFor(fillMl.toDouble())))
        fillLogged = fillMl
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

    // ------------------------------------------------------------------ calibration, haptics

    fun askToCalibrate() {
        if (dialog != null || calibration.phase == Calibration.Phase.SAMPLING) return
        dialog = AlertDialog.Builder(context)
            .setTitle("Calibrate Mizu?")
            .setMessage("Stop the car and keep the phone still in its mount for a moment. Mizu will measure how the phone sits and treat that as level.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Calibrate") { _, _ -> calibration.start() }
            .setOnDismissListener { dialog = null; activity.hideSystemBars() }
            .show()
    }

    private fun spillBuzz() {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
    }

    /** Rumble the game controller, if one with a motor is connected. */
    fun rumble(ms: Long, strength: Double) {
        if (Build.VERSION.SDK_INT < 31) return
        for (id in InputDevice.getDeviceIds()) {
            val d = InputDevice.getDevice(id) ?: continue
            if (d.sources and InputDevice.SOURCE_GAMEPAD != InputDevice.SOURCE_GAMEPAD) continue
            val vm = d.vibratorManager
            if (vm.vibratorIds.isEmpty()) continue
            val amp = (strength * 255).toInt().coerceIn(1, 255)
            vm.vibrate(android.os.CombinedVibration.createParallel(VibrationEffect.createOneShot(ms, amp)))
        }
    }

    // ------------------------------------------------------------------ diagnostics

    private fun kmhText(v: Double) = if (v.isFinite()) "${(v * 3.6).roundToInt()} km/h" else "unknown speed"

    /** A lost fraction of the cup as "lost 0.04% (0.1 ml)". */
    private fun lossText(lost: Double): String {
        val full = water.geometry.mlAt(water.fullLevel)
        val pct = lost * 100
        val ml = lost * full
        val p = if (pct < 0.005) "<0.01" else if (pct < 0.1) "%.2f".format(pct) else "%.1f".format(pct)
        val m = if (ml < 0.1) "<0.1" else if (ml < 10) "%.1f".format(ml) else ml.roundToInt().toString()
        return "lost $p% ($m ml)"
    }

    private fun stats(): List<Pair<String, String>> {
        val (mean, p95) = diag.frameStats()
        return listOf(
            "frame" to "%.1f ms".format(mean),
            "p95" to "%.1f ms".format(p95),
            "phys" to "%.2f ms".format(diag.physMs),
            "speed" to kmhText(car.speed),
            "water" to "%.1f%%".format(water.fraction() * 100),
            "calib" to calibration.phase.name.lowercase(),
            "motion" to if (motion.latest() != null) "%.0f Hz".format(motion.rate) else "none",
            "forces" to "$felt g",
            "mount" to (if (car.frame != null) "%.2f · %.0f° off".format(car.mountNoise, car.watch.offAngle) else "not measured") + if (car.watch.holding) " · held" else "",
            "drive" to if (drive.active) "%.1f km · %.2f/%.2f/%.2f g".format(drive.s.km, drive.s.brake, drive.s.accel, drive.s.side) else "none",
            "gps" to gps.status.label + (gps.accuracy?.let { " ±${it.roundToInt()} m" } ?: ""),
            "drops" to particles.drops.size.toString(),
            "fill" to "$fillMl ml",
        )
    }

    private fun copyDiag() {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Mizu diagnostics", diag.text(stats())))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Diagnostics copied", Toast.LENGTH_SHORT).show()
    }
}
