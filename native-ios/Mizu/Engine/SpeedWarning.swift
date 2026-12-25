import Foundation

/// Over-the-limit warning: chimes as the speed reaches the limit, then
/// repeats until it drops below the clear speed. Unknown speed counts as under.
struct SpeedWarning {
    /// km/h: the chime starts here…
    static let limit = 110
    /// …and stops below this.
    static let clear = 107
    /// s between chimes.
    static let every = 1.2

    private(set) var over = false
    private var wait = 0.0

    /// `kmh` as shown on the gauge. True when a chime should play now.
    mutating func step(kmh: Int?, _ dt: Double) -> Bool {
        guard let kmh, kmh >= Self.clear else { over = false; return false }
        if !over {
            guard kmh >= Self.limit else { return false }
            over = true
            wait = 0
        }
        wait -= dt
        guard wait <= 0 else { return false }
        wait = Self.every
        return true
    }
}
