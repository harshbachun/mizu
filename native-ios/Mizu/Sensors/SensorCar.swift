import Foundation
import simd

/// The real car, felt through the phone. Forces come from the accelerometer,
/// turned into the car's axes by the mount frame; speed comes from GPS. The
/// camera motion and the drawn road follow the forces, so the scene moves
/// with the real drive. Same maths as the web app's SensorCar.
///
/// The mount frame is measured while the car stands still: `beginMount()` starts
/// collecting readings and `endMount()` turns their average into the frame.
/// Until the first frame exists, the forces are zero.
final class SensorCar {
    /// Lateral g that draws the road at full bend.
    private static let fullBendG = 0.38

    private(set) var forces = Forces()
    /// m/s; nil when unknown (no GPS speed yet).
    private(set) var speed: Double?
    private(set) var pitch = 0.0
    private(set) var roll = 0.0
    private(set) var heave = 0.0
    /// −1 … 1: how hard the road bends, for drawing it.
    private(set) var curve = 0.0
    /// Metres travelled, for the road markings.
    private(set) var distance = 0.0
    private(set) var heading = 0.0
    private(set) var frame: MountFrame?
    /// How much the readings varied while the frame was measured, m/s² (RMS).
    private(set) var mountNoise = 0.0
    /// Checks the mount still fits; holds the water level while it doesn't.
    private(set) var watch = MountWatch()
    /// 0…1: how much the forces are held back (eased, so a hold doesn't hit the water like a step).
    private(set) var hold = 1.0

    private var heaveV = 0.0
    private var sum = Vec3.zero
    private var sumSq = 0.0
    private var n = 0
    private var collecting = false

    /// Back from the background: hold the water at once until the mount is checked.
    func resumed() {
        watch.resumed()
        hold = 1
    }

    /// Start measuring the mount. Keep the car still.
    func beginMount() {
        sum = .zero
        sumSq = 0
        n = 0
        collecting = true
        watch.measuring()
    }

    /// Finish measuring: the average reading becomes "up". False with too few readings.
    func endMount() -> Bool {
        collecting = false
        guard n >= 10 else { return false }
        let m = sum / Double(n)
        mountNoise = sqrt(max(0, sumSq / Double(n) - simd_dot(m, m)))
        frame = frameFromGravity(m)
        return true
    }

    /// One physics step. `reading` is the smoothed accelerometer (m/s², phone
    /// axes) or nil without a sensor; `gpsSpeed` is m/s or nil.
    @discardableResult
    func step(_ dt: Double, reading: Vec3?, gpsSpeed: Double?) -> Forces {
        func ease(_ tau: Double) -> Double { 1 - exp(-dt / tau) }
        if let reading, collecting {
            sum += reading
            sumSq += simd_dot(reading, reading)
            n += 1
        }
        watch.step(dt, reading: reading, frame: frame, mountNoise: mountNoise, gpsSpeed: gpsSpeed, collecting: collecting)
        // Hold quickly (forces that can't be trusted are emptying the cup), release gently
        let holdTo = watch.holding ? 1.0 : 0.0
        hold += (holdTo - hold) * ease(holdTo > hold ? 0.06 : 0.25)
        var f = Forces()
        if let reading, let frame {
            f = Mizu.forces(from: reading, in: frame)
            f.ax *= 1 - hold
            f.ay *= 1 - hold
            f.az *= 1 - hold
        }
        forces = f

        // GPS speed jumps once a second; ease it so the gauge and road don't step
        speed = gpsSpeed.map { gps in speed.map { $0 + (gps - $0) * ease(0.5) } ?? gps }

        // Camera and road
        let v = speed ?? 0
        pitch += (-f.ay - pitch) * ease(0.18)
        roll += (f.ax - roll) * ease(0.2)
        heaveV += (f.az * 900 - heave * 160 - heaveV * 13) * dt
        heave += heaveV * dt
        let bend = v > 2 ? min(1, max(-1, f.ax / Self.fullBendG)) : 0
        curve += (bend - curve) * ease(0.6)
        distance += v * dt
        heading += curve * v * dt * 0.012
        return f
    }

    func reset() {
        pitch = 0; roll = 0; heave = 0; heaveV = 0; curve = 0
    }
}
