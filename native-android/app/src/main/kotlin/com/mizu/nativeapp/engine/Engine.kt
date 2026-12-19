package com.mizu.nativeapp.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.os.VibrationEffect
import android.view.InputDevice
import com.mizu.nativeapp.R
import com.mizu.nativeapp.sensors.DriveStats
import com.mizu.nativeapp.sensors.GpsSpeed
import com.mizu.nativeapp.sensors.MOUNT_NOISY
import com.mizu.nativeapp.sensors.MotionSensor
import com.mizu.nativeapp.sensors.MountReason
import com.mizu.nativeapp.sensors.SensorCar
import com.mizu.nativeapp.sim.Calibration
import com.mizu.nativeapp.sim.Forces
import com.mizu.nativeapp.sim.Particles
import com.mizu.nativeapp.sim.ShallowWater
import com.mizu.nativeapp.ui.Diag
import kotlin.math.min
import kotlin.math.roundToInt

const val FILL_MIN = 50
const val FILL_MAX = 310
const val FILL_STEP = 5
const val FILL_DEFAULT = 250
/** The slider's magnetic marks: every 50 ml from 100 to 300 (the 250 default is one). */
val FILL_MARKS = intArrayOf(100, 150, 200, 250, 300)
/** Within this many ml of a mark, a drag lands on the mark. */
const val FILL_SNAP = 10

/**
 * Where a dragged slider settles: on a mark when within FILL_SNAP of it,
 * otherwise where the finger is (in FILL_STEP steps). The ends stay
 * reachable: 310 doesn't snap down to 300. Only for drags; keys and TalkBack
 * move in plain steps, or they'd stick on a mark. Same as the web app's `ui/fill.ts`.
 */
fun snapFill(ml: Float): Int {
    val v = ((ml / FILL_STEP).roundToInt() * FILL_STEP).coerceIn(FILL_MIN, FILL_MAX)
    if (v == FILL_MIN || v == FILL_MAX) return v
    for (m in FILL_MARKS) if (kotlin.math.abs(v - m) <= FILL_SNAP) return m
    return v
}
/** s a spill episode lasts after the last drop leaves. */
const val SPILL_HOLD = 0.9

/** Runs `block` as a named section in system traces (atrace / Perfetto: the app's own slices). */
private inline fun <T> traced(name: String, block: () -> T): T {
    Trace.beginSection(name)
    try { return block() } finally { Trace.endSection() }
}

/**
 * The simulation, apart from any screen: sensors, the car, the water, drops,
 * calibration, the mount watch, drive stats and the drive recorder. It steps
 * on its own thread at a fixed 120 Hz, so it keeps going while the app is in
 * the background (kept alive by [com.mizu.nativeapp.DriveService]) and the
 * screen only has to draw it. Readers on other threads hold [lock].
 */
@SuppressLint("StaticFieldLeak") // holds only the application context
object Engine {
    const val STEP = 1.0 / 120

    enum class State(val label: String) {
        STEADY("Steady"), SLOSH("Sloshing"), SPILL("Spilling"), FLOAT("Floating"), CALIBRATE("Calibrating"), CALIBRATED("Calibrated")
    }

    val lock = Any()
    val diag = Diag()
    val water = ShallowWater()
    val particles = Particles()
    val calibration = Calibration()
    val car = SensorCar()
    val drive = DriveStats()
    lateinit var recorder: DriveRecorder; private set
    lateinit var motion: MotionSensor; private set
    lateinit var gps: GpsSpeed; private set
    lateinit var prefs: SharedPreferences; private set
    private lateinit var app: Context

    /** Forces the water feels now, g. */
    var felt = Forces(); private set
    var state = State.STEADY; private set
    var fillMl = FILL_DEFAULT; private set
    var running = false; private set
    /** The car is moving: GPS above 10 km/h; off after 5 s below 3 km/h. The screen dims its controls. */
    var driving = false; private set
    private val speedWarning = SpeedWarning()
    /** Physics time in the last tick, ms. */
    var physMs = 0.0; private set
    /** Called on the main thread after 10 minutes parked with no screen open. */
    var onIdle: (() -> Unit)? = null

    @Volatile private var fakeSpeed: Double? = null
    /** Debug: draw parts the renderer skips (CupRenderer.PERF). */
    @Volatile var perfSkip = 0
    @Volatile private var uiCount = 0
    private var startedOnce = false
    private var spillFrom = -1.0
    private var acc = 0.0
    private var clock = 0.0
    private var differsSince = 0.0
    private var slowFor = 0.0
    private var idleFor = 0.0
    private var lastNs = 0L
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtimeNanos()
            val dt = if (lastNs == 0L) 0.0 else min(0.1, (now - lastNs) / 1e9)
            lastNs = now
            traced("mizu.step") { synchronized(lock) { step(dt) } }
            // 120 Hz physics either way (fixed steps); on screen it ticks about every frame, in the background less often
            handler?.postDelayed(this, if (uiCount > 0) 8 else 25)
        }
    }

    val initialized get() = ::app.isInitialized

    fun init(ctx: Context) {
        if (initialized) return
        app = ctx.applicationContext
        prefs = app.getSharedPreferences("mizu", Context.MODE_PRIVATE)
        recorder = DriveRecorder(app.filesDir)
        diag.onEntry = { kind, msg -> recorder.line(kind, msg) }
        motion = MotionSensor(app.getSystemService(SensorManager::class.java))
        gps = GpsSpeed(app.getSystemService(LocationManager::class.java))
        Haptics.init(app)
        Chime.init(prefs)
        fillMl = prefs.getInt("fillMl", FILL_DEFAULT).coerceIn(FILL_MIN, FILL_MAX)
        water.setFill(water.geometry.levelFor(fillMl.toDouble()))
        calibration.captureOffset = false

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
                    val still = car.mountNoise < MOUNT_NOISY
                    diag.log("Mount measured: up = (%.2f, %.2f, %.2f) in phone axes, noise %.2f m/s²%s".format(
                        u.x, u.y, u.z, car.mountNoise, if (still) "" else ". The phone was moving: it will be measured again when still"),
                        if (still) Diag.Kind.EVENT else Diag.Kind.WARN)
                }
                if (visible) Haptics.play(Haptics.Kind.CALIBRATED)
                rumble(90, 0.4)
            }
        }
        motion.onFirstReading = { main.post { diag.log("Motion sensor on: ${motion.accelerometer?.name ?: "?"}", Diag.Kind.INFO) } }
        gps.onStatus = { s -> diag.log("GPS: ${s.label}", if (s == GpsSpeed.Status.DENIED || s == GpsSpeed.Status.UNAVAILABLE) Diag.Kind.WARN else Diag.Kind.INFO) }

        // Debug and profile builds only: fake a GPS speed for testing on an emulator, whose GPS can't be driven
        // adb shell am broadcast -a com.mizu.nativeapp.FAKE_SPEED --ef kmh 60   (−1 = back to real GPS)
        if (app.resources.getBoolean(R.bool.test_hooks)) {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val kmh = i.getFloatExtra("kmh", -1f)
                    fakeSpeed = if (kmh < 0) null else kmh / 3.6
                    diag.log("Debug: speed ${if (kmh < 0) "from GPS" else "faked at ${kmh.roundToInt()} km/h"}", Diag.Kind.INFO)
                }
            }, IntentFilter("com.mizu.nativeapp.FAKE_SPEED"), Context.RECEIVER_EXPORTED)
            // adb shell am broadcast -a com.mizu.nativeapp.PERF --ei skip 2   (bit flags, see CupRenderer.PERF)
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    perfSkip = i.getIntExtra("skip", 0)
                    diag.log("Debug: skipping draw parts $perfSkip", Diag.Kind.INFO)
                }
            }, IntentFilter("com.mizu.nativeapp.PERF"), Context.RECEIVER_EXPORTED)
        }

        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
        diag.log("Started: Mizu $version, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, $fillMl ml, ${Haptics.describe()}", Diag.Kind.INFO)
        val a = motion.accelerometer
        if (a == null) diag.log("No accelerometer: the water can't follow the car", Diag.Kind.ERROR)
        else diag.log("Accelerometer: ${a.name} (${a.vendor}), fastest ${if (a.minDelay > 0) 1_000_000 / a.minDelay else 0} Hz", Diag.Kind.INFO)
    }

    fun hasLocation(ctx: Context = app) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ lifecycle (main thread)

    /** A screen of the app became visible. */
    fun uiStarted() {
        uiCount++
        idleFor = 0.0
        start()
    }

    /** A screen of the app went away. With no screen and no tracking service, the engine stops. */
    fun uiStopped(tracking: Boolean) {
        uiCount = (uiCount - 1).coerceAtLeast(0)
        if (uiCount > 0) return
        if (tracking) diag.log("In the background: tracking continues", Diag.Kind.INFO) else stop()
    }

    val visible get() = uiCount > 0

    fun start() {
        if (running) return
        running = true
        // After a stop the phone may sit differently: hold the water until that's checked
        synchronized(lock) { if (startedOnce) car.resumed() }
        startedOnce = true
        if (!motion.start()) diag.log("Motion sensor didn't start", Diag.Kind.ERROR)
        gps.start(hasLocation())
        val t = HandlerThread("mizu-engine", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        thread = t
        lastNs = 0L
        handler = Handler(t.looper).also { it.post(tick) }
    }

    fun stop() {
        if (!running) return
        running = false
        handler?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        handler = null
        thread = null
        motion.stop()
        gps.stop()
        synchronized(lock) {
            if (drive.active) diag.log("Drive so far: ${drive.s}", Diag.Kind.INFO)
            recorder.saveNow()
        }
        diag.log("Stopped", Diag.Kind.INFO)
    }

    /** Location was just granted (or refused). */
    fun locationChanged() {
        if (running) { gps.stop(); gps.start(hasLocation()) }
    }

    // ------------------------------------------------------------------ actions (any thread)

    fun setFill(ml: Int) = synchronized(lock) {
        fillMl = ml.coerceIn(FILL_MIN, FILL_MAX)
        water.setFill(water.geometry.levelFor(fillMl.toDouble()))
        // Mid-spill, keep the episode and measure it from the new fill (a reset logged a new spill per step)
        if (spillFrom >= 0) spillFrom = water.fraction()
        prefs.edit().putInt("fillMl", fillMl).apply()
    }

    fun refill() = synchronized(lock) {
        diag.log("Refill (was ${(water.fraction() * 100).roundToInt()}%)")
        water.reset()
        particles.reset()
        car.reset()
        spillFrom = -1.0
    }

    fun calibrate() = synchronized(lock) {
        if (calibration.phase != Calibration.Phase.SAMPLING) calibration.start()
    }

    // ------------------------------------------------------------------ the step (engine thread, under lock)

    private fun step(dt: Double) {
        val t0 = SystemClock.elapsedRealtimeNanos()
        acc += dt
        clock += dt
        val reading = motion.latest()
        val gpsSpeed = fakeSpeed ?: gps.speed
        while (acc >= STEP) {
            val raw = traced("mizu.car") { car.step(STEP, reading, gpsSpeed) }
            felt = calibration.apply(raw, STEP)
            val before = if (spillFrom < 0) water.fraction() else spillFrom
            val spills = traced("mizu.water") { water.step(STEP, felt) }
            // Rumble once at the start of each spill, on the same step the water leaves
            if (spills.isNotEmpty() && particles.sinceSpill > 0.5) rumble(120, 0.6)
            if (spills.isNotEmpty() && spillFrom < 0) {
                spillFrom = before
                diag.log("Spill started at ${kmhText(car.speed)}", Diag.Kind.WARN)
            }
            traced("mizu.particles") {
                particles.spawn(spills, water, STEP)
                particles.step(STEP, felt, water)
            }
            acc -= STEP
        }
        physMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
        updateState()

        val why = car.watch.wants
        if (why != null && calibration.phase == Calibration.Phase.IDLE) {
            val off = car.watch.offAngle.roundToInt()
            diag.log(when (why) {
                MountReason.FIRST -> "Phone still: measuring the mount"
                MountReason.NOISY -> "The mount was measured on the move: measuring again"
                MountReason.MOVED -> "Phone moved in its mount ($off° off): measuring again"
                MountReason.RESUME -> "Back from the background, phone $off° off: measuring again"
            }, if (why == MountReason.FIRST) Diag.Kind.INFO else Diag.Kind.WARN)
            calibration.start()
        }

        // Driving, for dimming the controls
        val kmh = car.speed * 3.6
        // Over the speed limit: chime now and every 1.2 s until back under (on screen only)
        val wasOver = speedWarning.over
        if (speedWarning.step(if (kmh.isFinite()) kmh.roundToInt() else -1, dt) && visible) Chime.play()
        if (speedWarning.over != wasOver)
            diag.log(if (speedWarning.over) "Over $SPEED_LIMIT km/h: chiming" else "Back under the speed limit", if (speedWarning.over) Diag.Kind.WARN else Diag.Kind.INFO)
        if (!driving && kmh >= 10) { driving = true; diag.log("Driving: controls dimmed", Diag.Kind.INFO) }
        slowFor = if (driving && !(kmh >= 3)) slowFor + dt else 0.0
        if (driving && slowFor > 5) { driving = false; diag.log("Stopped: controls back", Diag.Kind.INFO) }

        // Drive stats and the recorder
        val counting = car.hold < 0.05 && calibration.phase == Calibration.Phase.IDLE
        val wasActive = drive.active
        val ended = drive.step(dt, car.speed, felt, counting, state == State.SLOSH || state == State.SPILL)
        if (!wasActive && drive.active) {
            recorder.begin(drive.s, fillMl)
            diag.log("Drive started at ${kmhText(car.speed)}")
        }
        if (ended != null) {
            diag.log("Drive: $ended")
            recorder.finish()
        }
        recorder.tick()
        // A logged spill lasts as long as drops keep leaving, so one slosh is one entry
        if (spillFrom >= 0 && particles.sinceSpill >= SPILL_HOLD) {
            val left = water.fraction()
            diag.log("Spill ended: ${lossText(spillFrom - left)}, ${"%.1f".format(left * 100)}% left", Diag.Kind.WARN)
            drive.spill((spillFrom - left) * water.geometry.mlAt(water.fullLevel))
            spillFrom = -1.0
        }

        // Parked with no screen open for 10 minutes: let the tracking service stop
        idleFor = if (uiCount == 0 && !drive.active && !driving) idleFor + dt else 0.0
        if (idleFor > 600) {
            idleFor = 0.0
            onIdle?.let { main.post(it) }
        }
    }

    private fun updateState() {
        var s = when {
            calibration.phase == Calibration.Phase.SAMPLING -> State.CALIBRATE
            calibration.phase == Calibration.Phase.DONE -> State.CALIBRATED
            particles.sinceSpill < SPILL_HOLD -> State.SPILL
            water.gEff < 0.55 -> State.FLOAT
            water.margin < 0.75 -> State.SLOSH
            else -> State.STEADY
        }
        // Hysteresis: a state must hold for 220 ms; spilling and calibration count at once
        if (s == state) differsSince = clock
        val instant = s == State.SPILL || s == State.CALIBRATE || s == State.CALIBRATED
        if (!instant && clock - differsSince < 0.22) s = state
        if (s != state) {
            if (s == State.SPILL && visible) { Haptics.play(Haptics.Kind.SPILL); Chime.play() }
            state = s
            differsSince = clock
            diag.log("State: ${s.label}", Diag.Kind.INFO)
        }
    }

    // ------------------------------------------------------------------ feedback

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

    // ------------------------------------------------------------------ text

    fun kmhText(v: Double) = if (v.isFinite()) "${(v * 3.6).roundToInt()} km/h" else "unknown speed"

    /** A lost fraction of the cup as "lost 0.04% (0.1 ml)". */
    private fun lossText(lost: Double): String {
        val full = water.geometry.mlAt(water.fullLevel)
        val pct = lost * 100
        val ml = lost * full
        val p = if (pct < 0.005) "<0.01" else if (pct < 0.1) "%.2f".format(pct) else "%.1f".format(pct)
        val m = if (ml < 0.1) "<0.1" else if (ml < 10) "%.1f".format(ml) else ml.roundToInt().toString()
        return "lost $p% ($m ml)"
    }

    /** Live readings for the diagnostics page. */
    fun stats(): List<Pair<String, String>> = synchronized(lock) {
        listOf(
            "speed" to kmhText(car.speed),
            "water" to "%.1f%% of %d ml".format(water.fraction() * 100, fillMl),
            "state" to state.label,
            "motion" to if (motion.latest() != null) "%.0f Hz".format(motion.rate) else "none",
            "forces" to "$felt g",
            "mount" to (if (car.frame != null) "noise %.2f · %.0f° off".format(car.mountNoise, car.watch.offAngle) else "not measured") + if (car.watch.holding) " · held" else "",
            "gps" to gps.status.label + (gps.accuracy?.let { " ±${it.roundToInt()} m" } ?: ""),
            "drive" to if (drive.active) "%.1f km · peak %.2f/%.2f/%.2f g".format(drive.s.km, drive.s.brake, drive.s.accel, drive.s.side) else "none",
            "physics" to "%.2f ms".format(physMs),
            "tracking" to if (running) (if (visible) "on screen" else "in the background") else "off",
        )
    }
}
