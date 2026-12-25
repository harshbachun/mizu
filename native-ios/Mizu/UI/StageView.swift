import SwiftUI
import UIKit

/// The scene, full screen, and the app's heartbeat: the display link moves the
/// simulation on, updates the instruments and draws, once a frame.
///
/// While nothing on screen moves (parked, water still) it draws nothing and
/// only looks for motion 30 times a second, so a parked phone stays cool.
final class StageView: UIView {
    /// Water surface points the calm check watches.
    private static let probes: [(u: Double, w: Double)] = [(0, 0), (0.6, 0), (-0.6, 0), (0, 0.6), (0, -0.6), (0.85, 0), (-0.85, 0), (0, 0.85), (0, -0.85)]
    /// Redraw at least this often, in case something changed that the probes don't see.
    private static let idleRedraw = 1.0

    private let board: Dashboard
    private let engine = Engine.shared
    private let renderer = SceneRenderer()
    private var look = SceneRenderer.Look()
    private var drawnLook: SceneRenderer.Look?
    private var link: CADisplayLink?
    private var lastFrame: CFTimeInterval?
    private var lastDrawn: CFTimeInterval = 0
    private var pace: Pace?
    /// Where things were on screen in the last drawn frame, roughly in pixels.
    private var drawn: [Double] = []
    private var touching = false
    /// A finger that went down on the cup: where and when.
    private var press: (at: CGPoint, time: TimeInterval)?

    private enum Pace {
        /// Up to 120 frames a second (60 on phones without ProMotion).
        case full
        /// 60: Low Power Mode, or a hot phone.
        case saving
        /// Nothing moves: 30 looks a second, no drawing.
        case calm

        var range: CAFrameRateRange {
            switch self {
            case .full: CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
            case .saving: CAFrameRateRange(minimum: 30, maximum: 60, preferred: 60)
            case .calm: CAFrameRateRange(minimum: 15, maximum: 30, preferred: 30)
            }
        }
    }

    override class var layerClass: AnyClass { CAMetalLayer.self }
    private var metalLayer: CAMetalLayer { layer as! CAMetalLayer } // layerClass says so

    init(board: Dashboard) {
        self.board = board
        super.init(frame: .zero)
        renderer?.configure(metalLayer)
        if renderer == nil { engine.diag.log("No GPU to draw with", .error) }
        isMultipleTouchEnabled = false
        isAccessibilityElement = true
        accessibilityLabel = "Cup of water"
        accessibilityHint = "Asks to calibrate"
        accessibilityTraits = .button

        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(leave), name: UIApplication.didEnterBackgroundNotification, object: nil)
        center.addObserver(self, selector: #selector(comeBack), name: UIApplication.willEnterForegroundNotification, object: nil)
        center.addObserver(self, selector: #selector(readPreferences), name: UserDefaults.didChangeNotification, object: nil)
        center.addObserver(self, selector: #selector(readAppearance), name: UIAccessibility.reduceMotionStatusDidChangeNotification, object: nil)
        registerForTraitChanges([UITraitUserInterfaceStyle.self]) { (view: StageView, _) in view.readAppearance() }
        look.scenery = Preference.isOn(Preference.scenery)
        readAppearance()
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError("not from a storyboard") }

    // MARK: Coming and going

    override func didMoveToWindow() {
        super.didMoveToWindow()
        link?.invalidate()
        link = nil
        guard window != nil else { return }
        let link = CADisplayLink(target: self, selector: #selector(frame(_:)))
        link.add(to: .main, forMode: .common)
        self.link = link
        pace = nil
        comeBack()
    }

    @objc private func comeBack() {
        lastFrame = nil
        drawnLook = nil
        link?.isPaused = false
        UIApplication.shared.isIdleTimerDisabled = true
        if !engine.visible { engine.appeared() }
    }

    @objc private func leave() {
        link?.isPaused = true
        press = nil
        touching = false
        if engine.visible { engine.disappeared() }
    }

    /// Sent from whichever thread changed one, so it hops to the main thread.
    @objc private nonisolated func readPreferences() {
        Task { @MainActor in look.scenery = Preference.isOn(Preference.scenery) }
    }

    @objc private func readAppearance() {
        look.night = traitCollection.userInterfaceStyle != .light
        look.motion = UIAccessibility.isReduceMotionEnabled ? 0 : 1
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 0 else { return }
        let scale = window?.screen.nativeScale ?? traitCollection.displayScale
        metalLayer.contentsScale = scale
        metalLayer.drawableSize = CGSize(width: bounds.width * scale, height: bounds.height * scale)
        look.height = Float(bounds.height / bounds.width) * sceneWidth
        drawnLook = nil
    }

    // MARK: The frame

    @objc private func frame(_ link: CADisplayLink) {
        let now = link.targetTimestamp
        let dt = lastFrame.map { now - $0 } ?? 0
        lastFrame = now
        engine.advance(dt)
        board.update(min(0.1, dt), reduceMotion: look.motion == 0)
        look.clear = board.clear

        // Settings covers the scene: keep the water going, leave the drawing
        let places = board.showsSettings ? drawn : positions()
        let moving = !board.showsSettings && isMoving(places)
        if moving || look != drawnLook || now - lastDrawn > Self.idleRedraw {
            if dt > 0, pace != .calm { engine.diag.frame(dt * 1000) }
            if renderer?.draw(to: metalLayer, look, car: engine.car, water: engine.water, particles: engine.particles) == true {
                drawn = places
                drawnLook = look
                lastDrawn = now
            }
            accessibilityValue = "\(board.water)% left"
        }
        setPace(moving ? (saving ? .saving : .full) : .calm)
    }

    private var saving: Bool {
        let info = ProcessInfo.processInfo
        return info.isLowPowerModeEnabled || info.thermalState == .serious || info.thermalState == .critical
    }

    private func setPace(_ next: Pace) {
        guard next != pace else { return }
        pace = next
        link?.preferredFrameRateRange = next.range
    }

    /// Where things will be drawn, roughly in pixels: the water's surface at a few points, the
    /// view's tilt and bounce.
    private func positions() -> [Double] {
        let water = engine.water, car = engine.car, f = engine.felt
        let perCm = Double(Camera.scale) * 3
        return Self.probes.map { (water.level + water.height($0.u, $0.w)) * perCm }
            + [car.pitch * 138, car.roll * 44, car.heave * 1.8, car.heading * 22, f.ax * 125, f.ay * 125, f.az * 72]
    }

    /// Anything moved more than a third of a pixel since the last drawn frame, or is moving by itself.
    private func isMoving(_ places: [Double]) -> Bool {
        if engine.driving || touching || board.showsFill || board.animating || !engine.particles.drops.isEmpty
            || engine.particles.sinceSpill < 0.7 || engine.calibration.phase == .sampling || (engine.car.speed ?? 0) > 0.5
            || board.meter?.settling == true || drawn.count != places.count { return true }
        return zip(places, drawn).contains { abs($0 - $1) > 0.33 }
    }

    // MARK: Touches (the controls are on top, so these are on the scene around them)

    private func isOnCup(_ p: CGPoint) -> Bool {
        let k = CGFloat(sceneWidth) / bounds.width
        return renderer?.isOnCup(CGPoint(x: p.x * k, y: p.y * k)) == true
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let touch = touches.first else { return }
        touching = true
        press = nil
        let p = touch.location(in: self)
        if board.showsFill {
            board.closeFill() // a tap outside closes the panel, and does nothing else
        } else if !engine.driving, isOnCup(p) {
            press = (p, touch.timestamp)
        }
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let touch = touches.first, let start = press?.at else { return }
        let p = touch.location(in: self)
        if hypot(p.x - start.x, p.y - start.y) >= 10 { press = nil }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        touching = false
        // A deliberate tap on the cup: starts and ends on it, under 10 pt and 600 ms
        if let press, let touch = touches.first, touch.timestamp - press.time < 0.6, isOnCup(touch.location(in: self)) {
            board.askToCalibrate()
        }
        press = nil
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        touching = false
        press = nil
    }

    override func accessibilityActivate() -> Bool {
        board.askToCalibrate()
        return true
    }
}

/// `StageView` for SwiftUI.
struct Stage: UIViewRepresentable {
    let board: Dashboard

    func makeUIView(context: Context) -> StageView { StageView(board: board) }
    func updateUIView(_ view: StageView, context: Context) {}
}
