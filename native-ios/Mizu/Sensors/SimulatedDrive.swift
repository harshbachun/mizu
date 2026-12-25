#if targetEnvironment(simulator)
import Foundation

/// The iPhone simulator has no accelerometer and no car, so there Mizu gets a
/// made-up drive instead. This isn't in the app that goes on a phone.
///
/// Choose one with a launch argument, such as `-drive corner`:
/// - parked: the car stands still (the default)
/// - cruise: a winding road at 60–80 km/h
/// - corner: one long, hard right-hand corner
/// - brake: hard stops from 50 km/h that spill
/// - fast: 128 km/h, over the speed limit
final class SimulatedDrive {
    private enum Script: String { case parked, cruise, corner, brake, fast }

    private let script = Script(rawValue: UserDefaults.standard.string(forKey: "drive") ?? "") ?? .parked
    /// The phone leans back 15° in its mount.
    private let rest = Vec3(0, cos(15 * .pi / 180), sin(15 * .pi / 180)) * gravityMS
    private lazy var mount = frameFromGravity(rest)
    private var t = 0.0
    private(set) var speed: Double? = 0

    /// Parked for this long first, so the mount gets measured.
    private static let parkedFor = 4.5

    func feed(_ motion: MotionSensor, _ dt: Double) {
        let samples = max(1, Int((dt * 100).rounded()))
        for _ in 0..<samples {
            t += dt / Double(samples)
            let f = forces()
            let reading = rest + (mount.right * f.ax + mount.forward * f.ay + mount.up * f.az) * gravityMS
            motion.feed(reading, at: t)
        }
    }

    private func forces() -> Forces {
        let d = t - Self.parkedFor
        guard script != .parked, d > 0 else { speed = 0; return Forces() }
        // A little road texture
        let bump = 0.02 * sin(d * 23) * sin(d * 3.1)
        switch script {
        case .parked:
            return Forces()
        case .cruise:
            speed = min(d * 6, 19 + 3 * sin(d * 0.3))
            return Forces(ax: 0.16 * sin(d * 0.7) + 0.05 * sin(d * 1.9), ay: d < 3 ? 0.18 : 0.06 * sin(d * 0.9), az: bump)
        case .corner:
            speed = min(d * 8, 16.7)
            return Forces(ax: 0.3 * min(1, d / 1.5), ay: 0, az: bump)
        case .brake:
            let phase = d.truncatingRemainder(dividingBy: 4)
            speed = phase < 2.4 ? 14 : max(0, 14 - (phase - 2.4) * 9)
            return Forces(ax: 0, ay: phase < 2.4 ? 0.1 : -0.95 * min(1, (phase - 2.4) / 0.25), az: bump)
        case .fast:
            speed = min(d * 12, 128 / 3.6)
            return Forces(ax: 0.1 * sin(d * 0.8), ay: 0, az: bump)
        }
    }
}
#endif
