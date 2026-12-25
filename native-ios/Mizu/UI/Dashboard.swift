import SwiftUI

/// What the controls show, and what they do. The stage updates it once a
/// frame; each value only changes when the text or shape it stands for does,
/// so SwiftUI has nothing to redraw between.
@Observable
final class Dashboard {
    /// Speed on the gauge; nil when unknown.
    private(set) var kmh: Int?
    /// Water left, percent, springing towards the real value.
    private(set) var water = 100
    private(set) var canRefill = false
    /// What a gram weighs right now, in tenths of g: 10 is normal.
    private(set) var gravity = 10
    /// The car is moving: the controls dim and ignore taps.
    private(set) var driving = false
    /// 0…1 while calibrating.
    private(set) var calibrating: Double?
    private(set) var clear: Bool
    private(set) var fillMl: Int
    private(set) var showsFill = false
    var showsSettings = false
    var asksToCalibrate = false

    @ObservationIgnored let engine = Engine.shared
    /// Moving instruments, updated straight from the frame loop rather than through SwiftUI.
    @ObservationIgnored weak var dial: SpeedDial?
    @ObservationIgnored weak var meter: ForceMeter?
    @ObservationIgnored private var waterValue = 100.0
    @ObservationIgnored private var waterVelocity = 0.0
    @ObservationIgnored private var waterTarget = 100.0
    @ObservationIgnored private var loggedFill: Int

    init() {
        clear = Preference.isOn(Preference.clear)
        fillMl = Engine.shared.fillMl
        loggedFill = Engine.shared.fillMl
        #if targetEnvironment(simulator)
        // For screenshots: `-panel YES`, `-settings YES`
        showsFill = Preference.isOn("panel")
        showsSettings = Preference.isOn("settings")
        #endif
    }

    /// The water readout is still moving by itself.
    var animating: Bool { abs(waterVelocity) > 0.05 || abs(waterTarget - waterValue) > 0.05 }

    /// Once a frame.
    func update(_ dt: Double, reduceMotion: Bool) {
        let speed = engine.car.speed
        set(\.kmh, speed.map { Int(($0 * 3.6).rounded()) })
        set(\.gravity, Int(((1 + engine.felt.az) * 10).rounded()))
        set(\.canRefill, engine.water.fraction < 0.995)
        set(\.calibrating, engine.calibration.phase == .sampling ? engine.calibration.progress : nil)

        // Spring the readout towards the real value instead of jumping
        waterTarget = engine.water.fraction * 100
        if reduceMotion {
            waterValue = waterTarget
            waterVelocity = 0
        } else {
            let w = 2 * Double.pi / 0.4, step = min(0.05, dt)
            waterVelocity += (w * w * (waterTarget - waterValue) - 2 * w * waterVelocity) * step
            waterValue += waterVelocity * step
        }
        set(\.water, min(100, max(0, Int(waterValue.rounded()))))

        if engine.driving != driving {
            driving = engine.driving
            // Drop whatever was open: the driver should be driving
            if driving {
                closeFill()
                asksToCalibrate = false
            }
        }
        dial?.show(speed)
        meter?.show(engine.felt, dt)
    }

    private func set<T: Equatable>(_ path: ReferenceWritableKeyPath<Dashboard, T>, _ value: T) {
        if self[keyPath: path] != value { self[keyPath: path] = value }
    }

    // MARK: Actions

    func toggleClear() {
        guard !driving else { return }
        clear.toggle()
        UserDefaults.standard.set(clear, forKey: Preference.clear)
        engine.haptics.play(.tap)
        engine.diag.log("See-through \(clear ? "on" : "off")")
    }

    func toggleFill() {
        guard !driving else { return }
        engine.haptics.play(.tap)
        if showsFill { closeFill() } else { showsFill = true }
    }

    func closeFill() {
        guard showsFill else { return }
        showsFill = false
        logFill()
    }

    func openSettings() {
        guard !driving else { return }
        closeFill()
        showsSettings = true
    }

    func refill() {
        guard !driving else { return }
        engine.haptics.play(.tap)
        engine.refill()
    }

    func setFill(_ ml: Int) {
        let next = Fill.clamped(ml)
        guard next != fillMl else { return }
        if let feel = Haptics.forFill(from: fillMl, to: next) { engine.haptics.play(feel) }
        fillMl = next
        engine.setFill(next)
    }

    func logFill() {
        guard fillMl != loggedFill else { return }
        loggedFill = fillMl
        engine.diag.log(String(format: "Water set to %d ml (%.2f cm deep)", fillMl, engine.water.geometry.level(for: Double(fillMl))))
    }

    /// "81% of the brim · 1.9 cm to the rim"
    var fillCaption: String {
        let g = engine.water.geometry
        let brim = Double(fillMl) / g.ml(at: g.height) * 100
        return String(format: "%.0f%% of the brim · %.1f cm to the rim", brim, g.height - g.level(for: Double(fillMl)))
    }

    func askToCalibrate() {
        guard !driving, engine.calibration.phase != .sampling else { return }
        asksToCalibrate = true
    }
}
