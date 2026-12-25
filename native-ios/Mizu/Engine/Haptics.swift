import UIKit

/// What each moment feels like. The Taptic Engine plays all of them; iOS
/// leaves them out by itself where the phone or its settings don't allow them.
final class Haptics {
    enum Kind {
        /// The slider passing a 10 ml step, landing on a 50 ml mark, reaching either end.
        case tick, mark, end
        /// A button press.
        case tap
        /// Water left the cup.
        case spill
        /// Calibration done.
        case calibrated
    }

    private let light = UIImpactFeedbackGenerator(style: .light)
    private let rigid = UIImpactFeedbackGenerator(style: .rigid)
    private let heavy = UIImpactFeedbackGenerator(style: .heavy)
    private let notice = UINotificationFeedbackGenerator()

    func play(_ kind: Kind) {
        switch kind {
        case .tick: light.impactOccurred(intensity: 0.5)
        case .mark: rigid.impactOccurred(intensity: 0.8)
        case .end: heavy.impactOccurred()
        case .tap: light.impactOccurred()
        case .spill: notice.notificationOccurred(.warning)
        case .calibrated: notice.notificationOccurred(.success)
        }
    }

    /// What dragging the water slider from one amount to the next should feel like, if anything.
    static func forFill(from: Int, to: Int) -> Kind? {
        if to == Fill.range.lowerBound || to == Fill.range.upperBound { return .end }
        if Fill.marks.contains(to) { return .mark }
        let crossedTen = to > from ? from / 10 != to / 10 : (from + 9) / 10 != (to + 9) / 10
        return crossedTen ? .tick : nil
    }
}
