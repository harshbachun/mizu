import Foundation

/// The 1.5 s "keep still" phase. The mount frame measured over the same time
/// (see `SensorCar`) is what makes rest read zero, so there is no separate
/// force offset to capture, as in the Android app.
final class Calibration {
    enum Phase { case idle, sampling, done }

    private(set) var phase = Phase.idle
    /// 0…1 while sampling.
    private(set) var progress = 0.0
    var onPhase: ((Phase) -> Void)?

    private let duration = 1.5
    private var t = 0.0
    private var doneFor = 0.0

    func start() {
        t = 0
        progress = 0
        set(.sampling)
    }

    /// Once per physics step.
    func step(_ dt: Double) {
        switch phase {
        case .sampling:
            t += dt
            progress = min(1, t / duration)
            if t >= duration {
                doneFor = 1.4
                set(.done)
            }
        case .done:
            doneFor -= dt
            if doneFor <= 0 { set(.idle) }
        case .idle:
            break
        }
    }

    private func set(_ p: Phase) {
        phase = p
        onPhase?(p)
    }
}
