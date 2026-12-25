import CoreMotion
import simd

/// A vector in the phone's own axes: x to the right of the screen, y to its top, z out of the screen.
typealias Vec3 = SIMD3<Double>

/// The car's axes, written in the phone's axes. Unit vectors.
struct MountFrame {
    let right: Vec3
    let forward: Vec3
    let up: Vec3
}

/// Gravity in m/s².
let gravityMS = 9.80665

/// The car's axes from what the phone feels while the car stands still.
///
/// At rest the accelerometer reads gravity's reaction, so its direction is
/// "up". Which way is "forward" the phone can't feel, so it assumes how the
/// phone is mounted:
/// - standing in a mount with the screen towards the driver: forward is out
///   of the back of the phone (−z), tilted level;
/// - lying flat, or nearly: forward is the top of the phone (+y).
///
/// Right then follows from forward and up.
func frameFromGravity(_ rest: Vec3) -> MountFrame {
    func unit(_ v: Vec3) -> Vec3 { let l = simd_length(v); return l == 0 ? v : v / l }
    let up = unit(rest)
    func level(_ v: Vec3) -> Vec3 { v - up * simd_dot(v, up) }
    let back = level(Vec3(0, 0, -1))
    // Below ~0.35 the screen faces the roof: the phone lies flat or close to it
    let forward = unit(simd_length(back) > 0.35 ? back : level(Vec3(0, 1, 0)))
    return MountFrame(right: simd_cross(forward, up), forward: forward, up: up)
}

/// Forces on the cup, in g, from one accelerometer reading (m/s², including
/// gravity) in the phone's axes. At rest in the calibrated mount this is 0, 0, 0.
func forces(from s: Vec3, in f: MountFrame) -> Forces {
    Forces(ax: simd_dot(s, f.right) / gravityMS, ay: simd_dot(s, f.forward) / gravityMS, az: simd_dot(s, f.up) / gravityMS - 1)
}

/// Two low-pass stages with 80 ms time constants (about 2 Hz each). Car motion
/// that matters to a cup of water is well under 2 Hz; the water's own slosh
/// rings at 3.4 Hz with little damping, so a hand or engine shaking the phone
/// near that frequency would keep feeding it. Same filter as the web app.
struct MotionFilter {
    /// Smoothed reading, m/s², phone axes; nil until the first reading.
    private(set) var value: Vec3?
    /// Readings per second, measured.
    private(set) var rate = 0.0
    private let tau = 0.08
    private var s1 = Vec3.zero
    private var last = 0.0
    private var count = 0
    private var rateSince = 0.0

    /// One reading in m/s² at time t (s).
    mutating func feed(_ v: Vec3, at t: Double) {
        if let old = value {
            let k = 1 - exp(-max(0, t - last) / tau)
            s1 += (v - s1) * k
            value = old + (s1 - old) * k
        } else {
            s1 = v
            value = v
            rateSince = t
        }
        last = t
        count += 1
        if t - rateSince >= 1 {
            rate = Double(count) / (t - rateSince)
            count = 0
            rateSince = t
        }
    }
}

/// The phone's accelerometer (gravity included), through `MotionFilter`.
/// It needs no permission.
final class MotionSensor {
    private let manager = CMMotionManager()
    private var filter = MotionFilter()
    private var seen = false
    var onFirstReading: (() -> Void)?

    var rate: Double { filter.rate }
    var latest: Vec3? { filter.value }

    /// Ask for 100 readings a second. False without an accelerometer.
    func start() -> Bool {
        #if targetEnvironment(simulator)
        return true // no accelerometer: SimulatedDrive feeds it
        #else
        guard manager.isAccelerometerAvailable else { return false }
        manager.accelerometerUpdateInterval = 0.01
        manager.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            guard let data else { return }
            // iOS reports in g with gravity pulling (−1 on the axis pointing up); Mizu's maths,
            // like Android's sensor, uses m/s² with gravity's reaction pointing up
            let a = data.acceleration
            let v = Vec3(a.x, a.y, a.z) * -gravityMS
            let t = data.timestamp
            MainActor.assumeIsolated { self?.feed(v, at: t) }
        }
        return true
        #endif
    }

    func stop() { manager.stopAccelerometerUpdates() }

    func feed(_ v: Vec3, at t: Double) {
        filter.feed(v, at: t)
        if !seen { seen = true; onFirstReading?() }
    }
}
