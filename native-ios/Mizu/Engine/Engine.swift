import QuartzCore
import UIKit

/// The simulation, apart from any screen: sensors, the car, the water, drops,
/// calibration, the mount watch, drive stats and the drive recorder.
///
/// It runs on the main thread: one frame of physics takes a fraction of a
/// millisecond, so a thread of its own would only add locking. On screen the
/// display link advances it once a frame; in the background a timer does. The
/// physics itself always moves in fixed steps of 1/120 s.
final class Engine {
    static let shared = Engine()
    static let step = 1.0 / 120
    /// s a spill episode lasts after the last drop leaves.
    private static let spillHold = 0.9

    enum State: String {
        case steady = "Steady", slosh = "Sloshing", spill = "Spilling", float = "Floating"
        case calibrate = "Calibrating", calibrated = "Calibrated"
    }

    let diag = Diag()
    let water = ShallowWater()
    let particles = Particles()
    let calibration = Calibration()
    let car = SensorCar()
    let recorder = DriveRecorder()
    let motion = MotionSensor()
    let gps = GpsSpeed()
    let haptics = Haptics()
    let chime = Chime()
    private(set) var drive = DriveStats()

    /// Forces the water feels now, g.
    private(set) var felt = Forces()
    private(set) var state = State.steady
    private(set) var fillMl = Fill.standard
    private(set) var running = false
    /// Mizu is on screen.
    private(set) var visible = false
    /// The car is moving: GPS above 10 km/h; off after 5 s below 3 km/h. The screen dims its controls.
    private(set) var driving = false
    /// Physics time in the last tick, ms.
    private(set) var physicsMs = 0.0

    private var speedWarning = SpeedWarning()
    private var startedOnce = false
    /// The fraction of water before the spill going on now; nil when nothing's spilling.
    private var spillFrom: Double?
    private var accumulated = 0.0
    private var clock = 0.0
    private var differsSince = 0.0
    private var slowFor = 0.0
    private var idleFor = 0.0
    private var backgroundTimer: Timer?
    private var lastBackgroundTick = 0.0
    #if targetEnvironment(simulator)
    private let simulated = SimulatedDrive()
    #endif

    static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?" }

    private init() {
        Preference.registerDefaults()
        diag.onEntry = { [recorder] kind, message in recorder.add(kind, message) }
        fillMl = Fill.clamped(UserDefaults.standard.integer(forKey: Preference.fill))
        water.setFill(level: water.geometry.level(for: Double(fillMl)))
        calibration.onPhase = { [weak self] in self?.calibrationChanged($0) }
        motion.onFirstReading = { [diag] in diag.log("Motion sensor on", .info) }
        gps.onStatus = { [diag] s in diag.log("GPS: \(s.rawValue)", s == .denied || s == .unavailable ? .warn : .info) }
        diag.log("Started: Mizu \(Self.version), \(Self.model), iOS \(UIDevice.current.systemVersion), \(fillMl) ml", .info)
    }

    /// The model's code name, such as "iPhone17,3".
    private static var model: String {
        var info = utsname()
        uname(&info)
        return withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    }

    // MARK: Lifecycle

    /// Mizu came on screen.
    func appeared() {
        visible = true
        idleFor = 0
        backgroundTimer?.invalidate()
        backgroundTimer = nil
        start()
    }

    /// Mizu left the screen. With background tracking on (and location allowed, which is
    /// what lets iOS keep an app going) the engine carries on; otherwise it stops.
    func disappeared() {
        visible = false
        guard tracksInBackground else { return stop() }
        diag.log("In the background: tracking continues", .info)
        recorder.saveNow(drive.summary)
        lastBackgroundTick = CACurrentMediaTime()
        let timer = Timer(timeInterval: 0.025, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.backgroundTick() }
        }
        RunLoop.main.add(timer, forMode: .common)
        backgroundTimer = timer
    }

    private var tracksInBackground: Bool { Preference.isOn(Preference.track) && gps.allowed }

    private func backgroundTick() {
        let now = CACurrentMediaTime()
        advance(now - lastBackgroundTick)
        lastBackgroundTick = now
    }

    private func start() {
        guard !running else { return }
        running = true
        // After a stop the phone may sit differently: hold the water until that's checked
        if startedOnce { car.resumed() }
        startedOnce = true
        if !motion.start() { diag.log("No accelerometer: the water can't follow the car", .error) }
        gps.inBackground = Preference.isOn(Preference.track)
        gps.start()
    }

    private func stop() {
        guard running else { return }
        running = false
        backgroundTimer?.invalidate()
        backgroundTimer = nil
        motion.stop()
        gps.stop()
        if drive.active { diag.log("Drive so far: \(drive.summary)", .info) }
        recorder.saveNow(drive.summary)
        diag.log("Stopped", .info)
    }

    /// The Settings switch for background tracking changed.
    func trackingChanged(_ on: Bool) {
        gps.inBackground = on
        diag.log("Background tracking \(on ? "allowed" : "turned off") in Settings")
    }

    // MARK: Actions

    func setFill(_ ml: Int) {
        fillMl = Fill.clamped(ml)
        water.setFill(level: water.geometry.level(for: Double(fillMl)))
        // Mid-spill, keep the episode and measure it from the new fill
        if spillFrom != nil { spillFrom = water.fraction }
        UserDefaults.standard.set(fillMl, forKey: Preference.fill)
    }

    func refill() {
        diag.log("Refill (was \(Int((water.fraction * 100).rounded()))%)")
        water.reset()
        particles.reset()
        car.reset()
        spillFrom = nil
    }

    func calibrate() {
        if calibration.phase != .sampling { calibration.start() }
    }

    private func calibrationChanged(_ phase: Calibration.Phase) {
        switch phase {
        case .idle:
            diag.log("Calibration idle")
        case .sampling:
            diag.log("Calibration started")
            car.beginMount()
        case .done:
            diag.log("Calibration done")
            if car.endMount(), let up = car.frame?.up {
                let still = car.mountNoise < mountNoisy
                diag.log(String(format: "Mount measured: up = (%.2f, %.2f, %.2f) in phone axes, noise %.2f m/s²", up.x, up.y, up.z, car.mountNoise)
                    + (still ? "" : ". The phone was moving: it will be measured again when still"), still ? .event : .warn)
            } else {
                diag.log("Mount not measured: no motion readings", .error)
            }
            if visible { haptics.play(.calibrated) }
        }
    }

    // MARK: The step

    /// Move everything on by `dt` seconds.
    func advance(_ elapsed: Double) {
        guard running else { return }
        let t0 = CACurrentMediaTime()
        let dt = Self.wholeSteps(min(0.1, max(0, elapsed)))
        accumulated += dt
        clock += dt
        #if targetEnvironment(simulator)
        simulated.feed(motion, dt)
        let gpsSpeed = simulated.speed
        #else
        let gpsSpeed = gps.speed
        #endif
        let reading = motion.latest
        while accumulated >= Self.step {
            physicsStep(reading, gpsSpeed)
            accumulated -= Self.step
        }
        physicsMs = (CACurrentMediaTime() - t0) * 1000
        updateState()
        measureMountIfNeeded()
        updateDriving(dt)
        updateDrive(dt)

        // Parked in the background for 10 minutes: stop, and iOS lets the app sleep
        idleFor = visible || drive.active || driving ? 0 : idleFor + dt
        if idleFor > 600 {
            idleFor = 0
            diag.log("Parked for 10 minutes: tracking stops", .info)
            stop()
        }
    }

    /// A display's frame lasts a whole number of physics steps (one at 120 Hz, two at 60),
    /// give or take rounding. Taken as exactly that, every frame shows the same amount of
    /// movement; otherwise one frame now and then would show none and the next one twice as much.
    static func wholeSteps(_ dt: Double) -> Double {
        let n = (dt / step).rounded()
        return abs(dt - n * step) < step * 0.1 ? n * step + 1e-12 : dt
    }

    private func physicsStep(_ reading: Vec3?, _ gpsSpeed: Double?) {
        let dt = Self.step
        felt = car.step(dt, reading: reading, gpsSpeed: gpsSpeed)
        calibration.step(dt)
        let before = spillFrom ?? water.fraction
        let spills = water.step(dt, felt)
        if !spills.isEmpty, spillFrom == nil {
            spillFrom = before
            diag.log("Spill started at \(Format.kmh(car.speed))", .warn)
        }
        particles.spawn(spills, water: water, dt: dt)
        particles.step(dt, felt, water: water)
    }

    private func measureMountIfNeeded() {
        guard let why = car.watch.wants, calibration.phase == .idle else { return }
        let off = Int(car.watch.offAngle.rounded())
        switch why {
        case .first: diag.log("Phone still: measuring the mount", .info)
        case .noisy: diag.log("The mount was measured on the move: measuring again", .warn)
        case .moved: diag.log("Phone moved in its mount (\(off)° off): measuring again", .warn)
        case .resume: diag.log("Back from the background, phone \(off)° off: measuring again", .warn)
        }
        calibration.start()
    }

    private func updateDriving(_ dt: Double) {
        let kmh = car.speed.map { $0 * 3.6 }
        // Over the speed limit: chime now and every 1.2 s until back under (on screen only)
        let wasOver = speedWarning.over
        if speedWarning.step(kmh: kmh.map { Int($0.rounded()) }, dt), visible { chime.play() }
        if speedWarning.over != wasOver {
            diag.log(speedWarning.over ? "Over \(SpeedWarning.limit) km/h: chiming" : "Back under the speed limit", speedWarning.over ? .warn : .info)
        }
        if !driving, let kmh, kmh >= 10 {
            driving = true
            diag.log("Driving: controls dimmed", .info)
        }
        slowFor = driving && (kmh ?? 0) < 3 ? slowFor + dt : 0
        if driving, slowFor > 5 {
            driving = false
            diag.log("Stopped: controls back", .info)
        }
    }

    private func updateDrive(_ dt: Double) {
        let counting = car.hold < 0.05 && calibration.phase == .idle
        let wasActive = drive.active
        let ended = drive.step(dt, speed: car.speed, felt, counting: counting, sloshing: state == .slosh || state == .spill)
        if !wasActive, drive.active {
            recorder.begin(drive.summary, fillMl: fillMl)
            diag.log("Drive started at \(Format.kmh(car.speed))")
        }
        if let ended {
            diag.log("Drive: \(ended)")
            recorder.finish(ended)
        }
        recorder.tick(drive.summary)
        // A logged spill lasts as long as drops keep leaving, so one slosh is one entry
        if let from = spillFrom, particles.sinceSpill >= Self.spillHold {
            let left = water.fraction
            let full = water.geometry.ml(at: water.fullLevel)
            diag.log("Spill ended: \(Format.loss(from - left, full: full)), \(String(format: "%.1f", left * 100))% left", .warn)
            drive.spill(ml: (from - left) * full)
            spillFrom = nil
        }
    }

    private func updateState() {
        var next: State =
            if calibration.phase == .sampling { .calibrate }
            else if calibration.phase == .done { .calibrated }
            else if particles.sinceSpill < Self.spillHold { .spill }
            else if water.gEff < 0.55 { .float }
            else if water.margin < 0.75 { .slosh }
            else { .steady }
        // Hysteresis: a state must hold for 220 ms; spilling and calibration count at once
        if next == state { differsSince = clock }
        let instant = [.spill, .calibrate, .calibrated].contains(next)
        if !instant, clock - differsSince < 0.22 { next = state }
        guard next != state else { return }
        if next == .spill, visible {
            haptics.play(.spill)
            chime.play()
        }
        state = next
        differsSince = clock
        diag.log("State: \(next.rawValue)", .info)
    }

    // MARK: Text

    /// Live readings for the diagnostics page.
    var readings: [(name: String, value: String)] {
        let mount = (car.frame == nil ? "not measured" : String(format: "noise %.2f · %.0f° off", car.mountNoise, car.watch.offAngle))
            + (car.watch.holding ? " · held" : "")
        let s = drive.summary
        return [
            ("Speed", Format.kmh(car.speed)),
            ("Water", String(format: "%.1f%% of %d ml", water.fraction * 100, fillMl)),
            ("State", state.rawValue),
            ("Motion", motion.latest == nil ? "none" : String(format: "%.0f Hz", motion.rate)),
            ("Forces", String(format: "%.2f side, %.2f along, %.2f up g", felt.ax, felt.ay, felt.az)),
            ("Mount", mount),
            ("GPS", gps.status.rawValue + (gps.accuracy.map { " ±\(Int($0.rounded())) m" } ?? "")),
            ("Drive", drive.active ? String(format: "%.1f km · peak %.2f/%.2f/%.2f g", s.km, s.brake, s.accel, s.side) : "none"),
            ("Physics", String(format: "%.2f ms", physicsMs)),
            ("Frames", diag.frameStats.map { String(format: "%.1f ms, 95%% under %.1f", $0.mean, $0.p95) } ?? "none"),
        ]
    }
}
