import Foundation

/// Accelerations felt by the car body, in g.
struct Forces: Equatable {
    /// Lateral. + = car accelerating to the right (right-hand corner).
    var ax = 0.0
    /// Longitudinal. + = car accelerating forwards.
    var ay = 0.0
    /// Vertical, excluding gravity. + = car accelerating upwards.
    var az = 0.0
}

/// A truncated cone, in centimetres.
struct CupGeometry {
    let rTop: Double
    let rBottom: Double
    let height: Double

    private var k: Double { (rTop - rBottom) / height }

    func radius(at z: Double) -> Double { rBottom + (rTop - rBottom) * z / height }

    /// Water up to depth z, ml (cm³).
    func ml(at z: Double) -> Double {
        abs(k) < 1e-9
            ? .pi * rBottom * rBottom * z
            : .pi * (pow(rBottom + k * z, 3) - pow(rBottom, 3)) / (3 * k)
    }

    /// The depth that holds this much water, cm (inverse of `ml(at:)`).
    func level(for ml: Double) -> Double {
        abs(k) < 1e-9
            ? ml / (.pi * rBottom * rBottom)
            : (cbrt(pow(rBottom, 3) + 3 * k * ml / .pi) - rBottom) / k
    }
}

/// Water above the rim at one point on the wall this step.
struct SpillEvent {
    /// Angle around the cup in radians. 0 = right, π/2 = towards the front of the car.
    var angle: Double
    /// Height of water above the rim, cm.
    var amount: Double
}

/// Gravity in cm/s².
let gravityCM = 981.0
