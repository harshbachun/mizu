import Foundation

/// One drive, summed up.
struct DriveSummary: Codable, Hashable {
    var seconds = 0.0
    var km = 0.0
    /// Peak forces felt by the cup, g: braking, accelerating, sideways.
    var brake = 0.0
    var accel = 0.0
    var side = 0.0
    /// Seconds the water was sloshing or spilling.
    var sloshing = 0.0
    var spills = 0
    var ml = 0.0
}

extension DriveSummary: CustomStringConvertible {
    var description: String {
        let dur = seconds < 60 ? "\(Int(seconds.rounded())) s" : "\(Int((seconds / 60).rounded())) min"
        let slosh = sloshing < 60
            ? "\(Int(sloshing.rounded())) s"
            : "\(Int(sloshing / 60)) min \(Int(sloshing.truncatingRemainder(dividingBy: 60).rounded())) s"
        let lost = spills == 0 ? "no spills" : "\(spills) spill\(spills > 1 ? "s" : ""), \(Format.ml(ml)) lost"
        return String(format: "%.1f km in %@ · peak brake %.2f g, accel %.2f g, side %.2f g · sloshing %@ · %@",
                      km, dur, brake, accel, side, slosh, lost)
    }
}

/// Watches for drives and sums each one up for the log: how far, how hard, how
/// much sloshing and spilling. Same as the web app's `vehicle/driveStats.ts`.
struct DriveStats {
    /// m/s: a drive starts above 10 km/h and ends after a minute below 2 km/h.
    private static let start = 10 / 3.6
    private static let stop = 2 / 3.6
    private static let endAfter = 60.0

    private(set) var active = false
    private(set) var summary = DriveSummary()
    private var stoppedFor = 0.0

    /// One frame. `speed` is m/s or nil; `counting` is false while the forces
    /// can't be trusted (mount being measured or held). Returns the drive when it ends.
    mutating func step(_ dt: Double, speed: Double?, _ f: Forces, counting: Bool, sloshing: Bool) -> DriveSummary? {
        if !active {
            guard let speed, speed >= Self.start else { return nil }
            active = true
            summary = DriveSummary()
            stoppedFor = 0
        }
        summary.seconds += dt
        if let speed { summary.km += speed * dt / 1000 }
        if counting {
            summary.brake = max(summary.brake, -f.ay)
            summary.accel = max(summary.accel, f.ay)
            summary.side = max(summary.side, abs(f.ax))
        }
        if sloshing { summary.sloshing += dt }
        if let speed, speed < Self.stop { stoppedFor += dt } else { stoppedFor = 0 }
        guard stoppedFor >= Self.endAfter else { return nil }
        active = false
        summary.seconds -= stoppedFor
        return summary
    }

    /// A spill episode ended, losing this much.
    mutating func spill(ml: Double) {
        guard active else { return }
        summary.spills += 1
        summary.ml += ml
    }
}
