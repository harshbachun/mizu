import Foundation
import simd

/// Every screen draws the same 393-pt-wide scene; its height follows the screen.
let sceneWidth: Float = 393
/// The middle of the scene.
let sceneMid: Float = sceneWidth / 2
/// Top of the car's dash.
let dashTop: Float = 334

/// The mountain road through the windscreen. Everything in `build` is outside the car.
struct Scenery {
    private struct Star { let x, y, r, alpha: Float }

    /// Fixed star field, seeded as in the other apps.
    private let stars: [Star] = {
        var s = 7
        func random() -> Float {
            s = (s * 16807) % 2_147_483_647
            return Float(Double(s) / 2_147_483_647)
        }
        return (0..<46).map { _ in
            Star(x: random() * (sceneWidth + 160) - 80, y: random() * 220, r: 0.4 + random() * 0.9, alpha: 0.25 + random() * 0.6)
        }
    }()

    /// Where the road meets the sky, moved by the car's pitch and bounce.
    func horizon(_ car: SensorCar, motion: Double) -> Float {
        236 + Float((-car.pitch * 46 + car.heave * 0.6) * motion)
    }

    /// The view outside leans with the car, radians.
    func lean(_ car: SensorCar, motion: Double) -> Float { Float(-car.roll * 0.07 * motion) }

    func build(into mesh: inout Mesh, _ car: SensorCar, _ t: Theme, motion: Double) {
        let hy = horizon(car, motion: motion)
        let left: Float = -120, right = sceneWidth + 120

        // Sky
        mesh.polygon([Point(left, hy - 420), Point(right, hy - 420), Point(right, hy + 10), Point(left, hy + 10)],
                     Gradient(axis: .y, from: hy - 250, to: hy + 4, stops: t.sky))

        let drift = Float((car.heading * 6).truncatingRemainder(dividingBy: 1e6))
        if t.stars > 0 {
            let span = sceneWidth + 160
            for s in stars {
                let alpha = s.alpha * max(0, 1 - s.y / 200) * t.stars
                guard alpha > 0.004 else { continue }
                let x = ((s.x - drift * 0.2).truncatingRemainder(dividingBy: span) + span).truncatingRemainder(dividingBy: span) - 80
                mesh.dot(Point(x, hy - 250 + s.y), s.r, s.r, RGBA(0xE8EEFF, alpha).packed)
            }
        }

        // Mountains, two layers of parallax
        ridge(into: &mesh, hy, base: 34, height: 30, frequency: 0.011, seed: 1.3, offset: drift * 0.35, t.mountainFar)
        ridge(into: &mesh, hy, base: 10, height: 22, frequency: 0.02, seed: 4.1, offset: drift * 0.9, t.mountainNear)

        // Ground
        mesh.quad(Point(left, hy), Point(right, hy), Point(right, dashTop + 40), Point(left, dashTop + 40), t.groundTop.packed, t.groundBottom.packed)

        road(into: &mesh, car, t, hy)
    }

    private func ridge(into mesh: inout Mesh, _ hy: Float, base: Float, height: Float, frequency f: Float, seed: Float, offset: Float, _ color: RGBA) {
        func top(_ x: Float) -> Point {
            let u = x + offset
            let r = sin(u * f + seed) * 0.5 + sin(u * f * 2.3 + seed * 1.7) * 0.28 + sin(u * f * 5.1 + seed * 0.3) * 0.12
            return Point(x, hy - base - height * (0.6 + r))
        }
        let c = color.packed
        var x: Float = -120
        var a = top(x)
        while x < sceneWidth + 120 {
            x += 4
            let b = top(x)
            mesh.quad(a, b, Point(b.x, hy + 2), Point(a.x, hy + 2), c)
            a = b
        }
    }

    /// The road, its lines and the guard rail. Everything is placed by `p`, 0 at the horizon to 1 at
    /// the dash: a point `s` metres ahead is at p = 5 / s.
    private func road(into mesh: inout Mesh, _ car: SensorCar, _ t: Theme, _ hy: Float) {
        let bottom = dashTop + 30
        let depth = bottom - hy
        let curve = Float(car.curve)
        func y(_ p: Float) -> Float { hy + p * depth }
        func mid(_ p: Float) -> Float { sceneMid + curve * 150 * (1 - p) * (1 - p) - curve * 10 }
        func half(_ p: Float) -> Float { 3 + 230 * p }
        func fade(_ p: Float) -> Float { min(1, p * 5) }

        // Rows closer together towards the horizon, where the road bends most on screen
        let rows = (0...36).map { i -> Float in
            let u = Float(i) / 36
            return 0.007 + 0.993 * u * (0.35 + 0.65 * u)
        }
        let asphalt = t.road.packed
        for i in 1..<rows.count {
            let a = rows[i - 1], b = rows[i]
            mesh.quad(Point(mid(a) - half(a), y(a)), Point(mid(a) + half(a), y(a)),
                      Point(mid(b) + half(b), y(b)), Point(mid(b) - half(b), y(b)), asphalt)
        }

        glow(into: &mesh, t.glow, hy, Point(sceneMid, bottom + 10))

        // Edge lines
        for i in 1..<rows.count {
            let a = rows[i - 1], b = rows[i]
            let ca = t.edge.alpha(0.55 * fade(a)).packed, cb = t.edge.alpha(0.55 * fade(b)).packed
            func line(_ side: Float) {
                func inner(_ p: Float) -> Point { Point(mid(p) + side * (half(p) - 4 * p - (0.6 + 2.2 * p)), y(p)) }
                func outer(_ p: Float) -> Point { Point(mid(p) + side * (half(p) - 4 * p), y(p)) }
                mesh.quad(inner(a), outer(a), outer(b), inner(b), ca, cb)
            }
            line(-1)
            line(1)
        }

        // Centre dashes: 8 m apart, 3.36 m long
        let far = 160.0
        var s = 8 * ((5 + car.distance) / 8).rounded(.down) - car.distance
        while s < far {
            let near = Float(5 / max(5, s)), end = Float(5 / max(5, s + 3.36))
            let out = Float(min(1, (far - s) / 60))
            s += 8
            guard near > end else { continue }
            let pieces = 1 + Int((near - end) * 12)
            for k in 0..<pieces {
                let a = near + (end - near) * Float(k) / Float(pieces)
                let b = near + (end - near) * Float(k + 1) / Float(pieces)
                func w(_ p: Float) -> Float { (0.8 + 4.5 * p) / 2 }
                mesh.quad(Point(mid(a) - w(a), y(a)), Point(mid(a) + w(a), y(a)), Point(mid(b) + w(b), y(b)), Point(mid(b) - w(b), y(b)),
                          t.dash.alpha(0.85 * fade(a) * out).packed, t.dash.alpha(0.85 * fade(b) * out).packed)
            }
        }

        // Guard rail: a post every 3.5 m, and the rail along them
        s = 3.5 * ((5 + car.distance) / 3.5).rounded(.up) - car.distance
        while s < 100 {
            let p = Float(5 / s)
            let x = mid(p) + half(p) * 1.14
            mesh.rect(x, y(p) - (3 + 26 * p), x + 0.8 + 2 * p, y(p), t.rail.alpha(0.5 * fade(p) * Float(min(1, (100 - s) / 50))).packed)
            s += 3.5
        }
        mesh.stroke(rows.map { Point(mid($0) + half($0) * 1.14, y($0) - (3 + 22 * $0)) }, 1.2, t.rail.alpha(0.45).packed)
    }

    /// The headlight pool: brightest at `center`, gone 240 pt out, and only below the horizon.
    private func glow(into mesh: inout Mesh, _ color: RGBA, _ hy: Float, _ center: Point) {
        guard color.v.w > 0 else { return }
        let inner: Float = 10, outer: Float = 240
        let n = 48
        func ray(_ i: Int) -> (inner: Point, outer: Point, end: SIMD4<UInt8>) {
            let a = Float(i) / Float(n) * 2 * .pi
            let d = Point(cos(a), sin(a))
            let reach = d.y < -1e-3 ? min(outer, (hy - center.y) / d.y) : d.y > 1e-3 ? min(outer, 30 / d.y) : outer
            let r = max(inner, reach)
            return (center + d * inner, center + d * r, color.alpha(color.v.w * (1 - (r - inner) / (outer - inner))).packed)
        }
        let full = color.packed
        var a = ray(0)
        for i in 1...n {
            let b = ray(i)
            mesh.triangle(center, a.inner, b.inner, full)
            mesh.triangle(a.inner, b.inner, b.outer, full, full, b.end)
            mesh.triangle(a.inner, b.outer, a.outer, full, b.end, a.end)
            a = b
        }
    }

    /// Roof and A-pillars: part of the car, so they don't lean with the view.
    func frame(into mesh: inout Mesh, _ t: Theme) {
        mesh.quad(Point(0, -10), Point(sceneWidth, -10), Point(sceneWidth, 0), Point(0, 0), t.roof.packed)
        mesh.quad(Point(0, 0), Point(sceneWidth, 0), Point(sceneWidth, 70), Point(0, 70), t.roof.packed, t.roof.alpha(0).packed)
        let w = sceneWidth
        mesh.polygon([Point(0, -10), Point(59.6, -10), Point(58, 0), Point(10, dashTop - 30), Point(0, dashTop - 20)], t.pillar.packed)
        mesh.polygon([Point(w, -10), Point(w - 59.6, -10), Point(w - 58, 0), Point(w - 10, dashTop - 30), Point(w, dashTop - 20)], t.pillar.packed)
    }
}
