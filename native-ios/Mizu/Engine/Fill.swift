import Foundation

/// How much water the cup is filled with, ml.
enum Fill {
    static let range = 50...310
    static let step = 5
    static let standard = 250
    /// The slider's magnetic marks: every 50 ml from 100 to 300 (the 250 default is one).
    static let marks = [100, 150, 200, 250, 300]
    /// Within this many ml of a mark, a drag lands on the mark.
    static let snapWithin = 10

    static func clamped(_ ml: Int) -> Int { min(range.upperBound, max(range.lowerBound, ml)) }

    /// Where a dragged slider settles: on a mark when close to it, otherwise
    /// where the finger is (in 5 ml steps). The ends stay reachable: 310
    /// doesn't snap down to 300. Only for drags; VoiceOver moves in plain
    /// steps, or it'd stick on a mark.
    static func snapped(_ ml: Double) -> Int {
        let v = clamped(Int((ml / Double(step)).rounded()) * step)
        if v == range.lowerBound || v == range.upperBound { return v }
        return marks.first { abs(v - $0) <= snapWithin } ?? v
    }
}
