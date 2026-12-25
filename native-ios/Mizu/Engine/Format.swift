import Foundation

/// The app's wording for numbers and times, the same as the Android app's.
enum Format {
    static func kmh(_ metresPerSecond: Double?) -> String {
        metresPerSecond.map { "\(Int(($0 * 3.6).rounded())) km/h" } ?? "unknown speed"
    }

    static func ml(_ ml: Double) -> String {
        if ml < 0.1 { "<0.1 ml" }
        else if ml < 10 { String(format: "%.1f ml", ml) }
        else { "\(Int(ml.rounded())) ml" }
    }

    /// A lost fraction of a cup holding `full` ml, as "lost 0.04% (0.1 ml)".
    static func loss(_ lost: Double, full: Double) -> String {
        let pct = lost * 100
        let p = if pct < 0.005 { "<0.01" } else if pct < 0.1 { String(format: "%.2f", pct) } else { String(format: "%.1f", pct) }
        return "lost \(p)% (\(ml(lost * full)))"
    }

    static func duration(_ seconds: Double) -> String {
        if seconds < 60 { return "\(Int(seconds.rounded())) s" }
        let minutes = Int((seconds / 60).rounded())
        return minutes < 60 ? "\(minutes) min" : "\(minutes / 60) h \(minutes % 60) min"
    }

    /// "Today 14:05", "Yesterday 18:20", "Sat 13 Dec, 18:20".
    static func when(_ date: Date, calendar: Calendar = .current) -> String {
        let time = date.formatted(date: .omitted, time: .shortened)
        if calendar.isDateInToday(date) { return "Today \(time)" }
        if calendar.isDateInYesterday(date) { return "Yesterday \(time)" }
        return date.formatted(.dateTime.weekday(.abbreviated).day().month(.abbreviated)) + ", " + time
    }

    /// "4.5 km · 12 min · peak 0.42 g · 2 spills (3.0 ml)"
    static func oneLine(_ s: DriveSummary) -> String {
        let peak = max(s.brake, s.accel, s.side)
        let spills = s.spills == 0 ? "no spills" : "\(s.spills) spill\(s.spills > 1 ? "s" : "") (\(ml(s.ml)))"
        return String(format: "%.1f km · %@ · peak %.2f g · %@", s.km, duration(s.seconds), peak, spills)
    }
}
