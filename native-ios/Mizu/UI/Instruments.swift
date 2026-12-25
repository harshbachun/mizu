import SwiftUI
import UIKit

/// The parts of the instruments that move every frame. They are plain Core
/// Animation layers told directly where to be, so a moving needle costs
/// neither a SwiftUI update nor any drawing.
final class SpeedDial: UIView {
    /// Full scale, km/h.
    private static let full = 180.0
    private let track = CAShapeLayer()
    private let ticks = CAShapeLayer()
    private let arc = CAShapeLayer()
    private var shown = 0.0

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        for (shape, width) in [(track, 4.4), (ticks, 1.2), (arc, 4.4)] {
            shape.fillColor = nil
            shape.lineWidth = width
            shape.lineCap = .round
            layer.addSublayer(shape)
        }
        arc.strokeEnd = 0
        arc.isHidden = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError("not from a storyboard") }

    override func layoutSubviews() {
        super.layoutSubviews()
        for shape in [track, ticks, arc] { shape.contentsScale = traitCollection.displayScale }
        let c = CGPoint(x: bounds.midX, y: bounds.midY)
        let unit = bounds.width / 100
        // 240° round from lower left to lower right, a tick every 30 km/h
        let from = 150 * CGFloat.pi / 180, sweep = 240 * CGFloat.pi / 180
        let round = UIBezierPath(arcCenter: c, radius: 40 * unit, startAngle: from, endAngle: from + sweep, clockwise: true).cgPath
        track.path = round
        arc.path = round
        let marks = UIBezierPath()
        for i in 0...6 {
            let a = from + sweep * CGFloat(i) / 6
            marks.move(to: CGPoint(x: c.x + 30.5 * unit * cos(a), y: c.y + 30.5 * unit * sin(a)))
            marks.addLine(to: CGPoint(x: c.x + 34 * unit * cos(a), y: c.y + 34 * unit * sin(a)))
        }
        ticks.path = marks.cgPath
    }

    func color(_ ink: UIColor, _ accent: UIColor) {
        track.strokeColor = ink.withAlphaComponent(0.16).cgColor
        ticks.strokeColor = ink.withAlphaComponent(0.45).cgColor
        arc.strokeColor = accent.cgColor
    }

    /// m/s, or nil when unknown.
    func show(_ speed: Double?) {
        let part = min(1, max(0, (speed ?? 0) * 3.6 / Self.full))
        guard abs(part - shown) > 0.0005 else { return }
        shown = part
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        arc.isHidden = part < 0.003
        arc.strokeEnd = part
        CATransaction.commit()
    }
}

/// The g-meter: a dot where the water is being pushed, with a fading trail,
/// and a bar for the ups and downs.
final class ForceMeter: UIView {
    private static let radius = 25.0
    /// g at the edge of the ring.
    private static let full = 0.6
    private static let trail = 18

    private let rings = CAShapeLayer()
    private let bar = CAShapeLayer()
    private let level = CALayer()
    private let dots = (0..<trail).map { _ in CALayer() }
    private var history = [CGPoint](repeating: .zero, count: trail)
    private var head = 0
    private var sinceSample = 0.0
    private var lift = 0.0
    /// The trail hasn't caught up with its dot yet.
    private(set) var settling = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        rings.fillColor = nil
        rings.lineWidth = 1
        bar.lineWidth = 4
        bar.lineCap = .round
        level.cornerRadius = 2
        layer.addSublayer(rings)
        layer.addSublayer(bar)
        layer.addSublayer(level)
        for (i, dot) in dots.enumerated() {
            // The newest is the dot itself; the rest fade away behind it
            let newest = i == dots.count - 1
            let size = newest ? 8.0 : 5.0
            dot.bounds = CGRect(x: 0, y: 0, width: size, height: size)
            dot.cornerRadius = size / 2
            dot.opacity = newest ? 1 : Float(i) / Float(dots.count) * 0.4
            layer.addSublayer(dot)
        }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError("not from a storyboard") }

    private var middle: CGPoint { CGPoint(x: 30, y: bounds.midY) }

    override func layoutSubviews() {
        super.layoutSubviews()
        for shape in [rings, bar] { shape.contentsScale = traitCollection.displayScale }
        let c = middle, r = Self.radius
        let p = UIBezierPath(arcCenter: c, radius: r, startAngle: 0, endAngle: 2 * .pi, clockwise: true)
        p.move(to: CGPoint(x: c.x + r / 2, y: c.y))
        p.addArc(withCenter: c, radius: r / 2, startAngle: 0, endAngle: 2 * .pi, clockwise: true)
        p.move(to: CGPoint(x: c.x - r, y: c.y)); p.addLine(to: CGPoint(x: c.x + r, y: c.y))
        p.move(to: CGPoint(x: c.x, y: c.y - r)); p.addLine(to: CGPoint(x: c.x, y: c.y + r))
        rings.path = p.cgPath
        let line = UIBezierPath()
        line.move(to: CGPoint(x: 78, y: c.y - 24)); line.addLine(to: CGPoint(x: 78, y: c.y + 24))
        bar.path = line.cgPath
        place()
    }

    func color(_ ink: UIColor, _ accent: UIColor) {
        rings.strokeColor = ink.withAlphaComponent(0.2).cgColor
        bar.strokeColor = ink.withAlphaComponent(0.16).cgColor
        level.backgroundColor = accent.cgColor
        for dot in dots { dot.backgroundColor = accent.cgColor }
    }

    func show(_ f: Forces, _ dt: Double) {
        // The dot shows where the water is pushed: opposite to the car's acceleration
        var p = CGPoint(x: -f.ax / Self.full * Self.radius, y: f.ay / Self.full * Self.radius)
        let far = hypot(p.x, p.y)
        if far > Self.radius { p.x *= Self.radius / far; p.y *= Self.radius / far }
        // A trail of the last fifth of a second, however fast the screen is
        sinceSample += dt
        if sinceSample >= 1.0 / 90 {
            sinceSample = 0
            head = (head + 1) % history.count
        }
        history[head] = p
        let spread = history.contains { abs($0.x - p.x) > 0.1 || abs($0.y - p.y) > 0.1 }
        let changed = settling || spread || abs(f.az - lift) > 0.004
        settling = spread
        guard changed else { return }
        lift = f.az
        place()
    }

    private func place() {
        let c = middle, n = history.count
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        for (i, dot) in dots.enumerated() {
            let p = history[(head + 1 + i) % n]
            dot.position = CGPoint(x: c.x + p.x, y: c.y + p.y)
        }
        // 0 g at the bottom, 1 g in the middle, 2 g at the top
        let up = min(1, max(-1, lift)) * 24
        level.frame = CGRect(x: 76, y: c.y - max(0, up) - 2, width: 4, height: abs(up) + 4)
        CATransaction.commit()
    }
}

struct SpeedDialView: UIViewRepresentable {
    let board: Dashboard
    let ink: Color
    let accent: Color

    func makeUIView(context: Context) -> SpeedDial {
        let v = SpeedDial()
        board.dial = v
        return v
    }

    func updateUIView(_ v: SpeedDial, context: Context) { v.color(UIColor(ink), UIColor(accent)) }
}

struct ForceMeterView: UIViewRepresentable {
    let board: Dashboard
    let ink: Color
    let accent: Color

    func makeUIView(context: Context) -> ForceMeter {
        let v = ForceMeter()
        board.meter = v
        return v
    }

    func updateUIView(_ v: ForceMeter, context: Context) { v.color(UIColor(ink), UIColor(accent)) }
}
