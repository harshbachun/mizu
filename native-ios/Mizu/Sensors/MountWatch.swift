import Foundation
import simd

/// Why the mount should be measured (again).
enum MountReason { case first, noisy, moved, resume }

/// m/s² RMS: a mount measured with more noise than this was measured on the move.
let mountNoisy = 0.5

/// Watches whether the measured mount still fits how the phone sits. Same
/// logic as the web app's `vehicle/mountWatch.ts` and Android's `MountWatch.kt`.
///
/// If the phone moves in its holder, or comes back from the background in
/// another position, the old mount turns a still phone into a car that seems
/// to tilt, and the cup empties at a standstill. So while the mount is in
/// doubt the water is held level, and once the car is stopped and the phone
/// is still, `wants` asks for the mount to be measured again. "Moved" is only
/// judged while GPS says the car stands: on the move, 10° off can be a long
/// corner or a hill.
struct MountWatch {
    /// m/s (2 km/h): below this GPS says the car stands.
    private static let stopped = 0.6
    /// m/s² RMS: below this the phone isn't being handled or shaken.
    private static let still = 0.3
    /// Degrees: a phone resting further than this from its mount has moved in it.
    private static let offDegrees = 10.0
    /// s of driving after which a doubtful mount is used anyway, rather than holding the water forever.
    private static let trustAfter = 5.0
    /// s after a measurement starts before another may.
    private static let cooldown = 3.0
    /// s a stopped car's phone must sit off its mount before it counts as moved.
    /// Not instant: GPS lags about a second, so the last of a braking stop can
    /// read as "stopped" while still pressing the water forward.
    private static let movedAfter = 0.3
    /// s back from the background before deciding whether the phone moved (the filters need to catch up).
    private static let resumeSettle = 1.0

    /// Degrees between where the phone rests now and the mount's up.
    private(set) var offAngle = 0.0
    /// Recent shake of the phone, m/s² RMS.
    private(set) var noise = 0.0
    /// Keep the water level: the mount can't be trusted right now.
    private(set) var holding = false
    /// Set when the mount should be measured; cleared when a measurement starts.
    private(set) var wants: MountReason?

    private var mean: Vec3?
    private var variance = 0.0
    private var stillFor = 0.0
    private var offFor = 0.0
    private var movingFor = 0.0
    private var resuming = false
    private var resumeT = 0.0
    private var cool = 0.0

    /// Back from the background: the phone may have been moved meanwhile.
    mutating func resumed() {
        resuming = true
        resumeT = 0
        mean = nil
        stillFor = 0
    }

    /// A measurement has started.
    mutating func measuring() {
        wants = nil
        resuming = false
        cool = Self.cooldown
        stillFor = 0
        offFor = 0
    }

    mutating func step(_ dt: Double, reading: Vec3?, frame: MountFrame?, mountNoise: Double, gpsSpeed: Double?, collecting: Bool) {
        if cool > 0 { cool -= dt }
        guard let reading else {
            holding = frame == nil
            wants = nil
            return
        }
        if mean == nil { variance = 0 }
        var m = mean ?? reading
        // Resting direction over ~0.3 s; shake over ~0.2 s, so "still" is noticed soon after handling stops
        let d = reading - m
        m += d * (1 - exp(-dt / 0.3))
        mean = m
        variance += (simd_length_squared(d) - variance) * (1 - exp(-dt / 0.2))
        noise = sqrt(variance)
        if let frame {
            let l = simd_length(m)
            let c = simd_dot(m, frame.up) / (l > 0 ? l : 1)
            offAngle = acos(min(1, max(-1, c))) * 180 / .pi
        }

        let stopped = gpsSpeed.map { $0 < Self.stopped }
        stillFor = noise < Self.still && stopped != false ? stillFor + dt : 0
        movingFor = stopped == false ? movingFor + dt : 0
        let off = frame != nil && offAngle > Self.offDegrees
        offFor = off && stopped == true ? offFor + dt : 0
        if resuming {
            resumeT += dt
            // Back where it was: nothing to do
            if resumeT >= Self.resumeSettle && !off { resuming = false }
            if movingFor > Self.trustAfter { resuming = false }
        }
        let noisy = frame != nil && mountNoise >= mountNoisy

        let reason: MountReason? =
            if frame == nil { .first }
            else if noisy { .noisy }
            else if resuming && resumeT >= Self.resumeSettle { .resume }
            else if offFor >= Self.movedAfter { .moved }
            else { nil }
        let needStill = stopped == true ? 1.0 : 2.0
        wants = !collecting && cool <= 0 && stillFor >= needStill ? reason : nil
        holding = frame == nil || collecting || resuming || offFor >= Self.movedAfter || (noisy && movingFor <= Self.trustAfter)
    }
}
