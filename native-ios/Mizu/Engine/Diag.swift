import Foundation
import os
import QuartzCore

/// Diagnostics: a timestamped event log and frame-time stats. The log is shown
/// in Settings (live log, and each saved drive's own log), and mirrored to the
/// system log (Console.app, category "engine").
final class Diag {
    enum Kind: String { case event, info, warn, error }

    struct Entry: Identifiable {
        let id: Int
        let time: Double
        let kind: Kind
        let message: String

        var line: String {
            String(format: "%8.2f  ", time) + kind.rawValue.padding(toLength: 5, withPad: " ", startingAt: 0) + "  " + message
        }
    }

    private(set) var entries: [Entry] = []
    /// Told about every entry (the drive recorder keeps them with the drive).
    var onEntry: ((Kind, String) -> Void)?

    private let logger = Logger(subsystem: Bundle.main.bundleIdentifier ?? "Mizu", category: "engine")
    private let start = CACurrentMediaTime()
    private var nextID = 0
    /// Frame times, ms, last 120 frames.
    private var frames = [Double](repeating: 0, count: 120)
    private var frameCount = 0
    private var slowSince = 0
    private var lastSlowLog = 0.0

    func log(_ message: String, _ kind: Kind = .event) {
        if entries.count >= 300 { entries.removeFirst() }
        entries.append(Entry(id: nextID, time: CACurrentMediaTime() - start, kind: kind, message: message))
        nextID += 1
        switch kind {
        case .error: logger.error("\(message, privacy: .public)")
        case .warn: logger.warning("\(message, privacy: .public)")
        case .event, .info: logger.info("\(message, privacy: .public)")
        }
        onEntry?(kind, message)
    }

    /// One drawn frame's interval, ms.
    func frame(_ ms: Double) {
        frames[frameCount % frames.count] = ms
        frameCount += 1
        // Slow frames: log at most one line a second, counting the rest
        guard ms > 40, frameCount > 30 else { return }
        let t = CACurrentMediaTime() - start
        if t - lastSlowLog > 1 {
            log("Slow frame \(Int(ms)) ms" + (slowSince > 0 ? " (+\(slowSince) more since last)" : ""), .warn)
            lastSlowLog = t
            slowSince = 0
        } else {
            slowSince += 1
        }
    }

    /// Mean and 95th percentile frame time, ms; nil before the first frame.
    var frameStats: (mean: Double, p95: Double)? {
        let n = min(frameCount, frames.count)
        guard n > 0 else { return nil }
        let sorted = frames[0..<n].sorted()
        return (sorted.reduce(0, +) / Double(n), sorted[min(n - 1, Int(Double(n) * 0.95))])
    }
}
