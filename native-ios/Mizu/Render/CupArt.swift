import Foundation
import simd

/// The camera: orthographic, looking down at the cup from the driver's seat.
/// The cup's own space is in cm: x right, y towards the front of the car, z up from the cup's floor.
enum Camera {
    /// Where the middle of the cup's floor is in the scene, and how big a cm is. The user's
    /// design of 19 Dec 2026 (from the web preview's design panel), as in the other apps.
    static let baseY: Float = 589
    static let scale: Float = 29.97
    static let sinTilt = sin(38 * Float.pi / 180)
    static let cosTilt = cos(38 * Float.pi / 180)

    static func project(_ x: Float, _ y: Float, _ z: Float) -> Point {
        Point(sceneMid + x * scale, baseY - z * cosTilt * scale - y * sinTilt * scale)
    }
}

/// Everything about the cup, the dash and the holder that never moves, as
/// triangles. Built again only when the screen, the appearance or the
/// see-through switch changes.
struct CupArt {
    static let ink = RGBA(0x1B2233)
    static let deep = RGBA(0x3F8FCF)
    static let mid = RGBA(0x6DB4E8)
    static let light = RGBA(0x9DD5F5)
    static let edge = RGBA(0x4F9DD8)
    static let shine = RGBA(0xE9F8FF)
    private static let cupLight = RGBA(0xFBF7EF)
    private static let cup = RGBA(0xEEE5D5)
    private static let cupShade = RGBA(0xD8CCB6)
    private static let cupShade2 = RGBA(0xC8B99F)

    /// The roof and pillars, the dash and the holder: under everything else.
    private(set) var back = Mesh()
    /// The cup itself, and the console in front of it.
    private(set) var cup = Mesh()
    /// Over the water: the see-through cup's front, and the rim.
    private(set) var front = Mesh()
    /// The cup's outline, for touches.
    let silhouette: [Point]
    /// The inside of the rim, where the water shows: centre and radii.
    let opening: (center: Point, rx: Float, ry: Float)
    /// The rim's middle line.
    let rim: (center: Point, rx: Float, ry: Float)

    private let cupShape: CupGeometry
    private let height: Float
    private let holderRadius: Float

    init(cup shape: CupGeometry, sceneHeight: Float, theme: Theme, scenery: Bool, clear: Bool) {
        cupShape = shape
        height = sceneHeight
        holderRadius = Float(shape.radius(at: consoleZ) + holderPad)
        let rTop = Float(shape.rTop), rBottom = Float(shape.rBottom), ht = Float(shape.height)
        let top = Camera.project(0, 0, ht)
        rim = (top, rTop * Camera.scale, rTop * Camera.scale * Camera.sinTilt)
        opening = (top, (rTop - 0.1) * Camera.scale, (rTop - 0.1) * Camera.scale * Camera.sinTilt)
        silhouette = Self.ring(rBottom, 0, from: .pi, to: 2 * .pi, 64) + Self.ring(rTop, ht, from: 0, to: .pi, 64)

        if scenery { Scenery().frame(into: &back, theme) }
        addDash(theme)
        addHolder()
        if clear {
            addClearBack()
            addClearFront()
            // X-ray: the console still sits in front, but you can see the water through it
            addConsole(\.front, alpha: 0.42)
        } else {
            addPaperCup()
            addConsole(\.cup, alpha: 1)
            addOpening()
        }
        addRim(clear: clear)
    }

    /// Points along a level circle in the cup's space.
    private static func ring(_ r: Float, _ z: Float, from: Float, to: Float, _ n: Int = 48) -> [Point] {
        (0...n).map {
            let a = from + (to - from) * Float($0) / Float(n)
            return Camera.project(r * cos(a), r * sin(a), z)
        }
    }

    private var dashGradient: Gradient {
        Gradient(axis: .y, from: dashTop - 30, to: height, stops: [(0, RGBA(0x1D2330)), (0.12, RGBA(0x141924)), (1, RGBA(0x0B0E15))])
    }

    private mutating func addDash(_ t: Theme) {
        /// The dash's gently arched top, `dy` lower.
        func arch(_ dy: Float) -> [Point] {
            let a = Point(-10, dashTop + 22 + dy), b = Point(sceneMid, dashTop - 34 + dy), c = Point(sceneWidth + 10, dashTop + 22 + dy)
            return (0...48).map {
                let u = Float($0) / 48
                return a * (1 - u) * (1 - u) + b * 2 * u * (1 - u) + c * u * u
            }
        }
        back.polygon(arch(0) + [Point(sceneWidth + 10, height + 20), Point(-10, height + 20)], dashGradient)
        // Sky reflected along the dash lip
        back.stroke(arch(1), 1.2, t.dashLip.packed)
        // Vent slats
        let slat = RGBA(0xFFFFFF, 0.04).packed
        for i in 0..<5 {
            let y = dashTop + 37 + Float(i) * 6
            back.stroke([Point(40, y + 3), Point(92, y)], 2, slat)
            back.stroke([Point(sceneWidth - 40, y + 3), Point(sceneWidth - 92, y)], 2, slat)
        }
    }

    private mutating func addHolder() {
        let c = Camera.project(0, 0, Float(consoleZ))
        let r = holderRadius * Camera.scale, bezel = 0.32 * Camera.scale, k = Camera.sinTilt
        func disc(_ r: Float, _ from: UInt32, _ to: UInt32, reach: Float) {
            back.polygon(Mesh.ellipsePoints(c, r, r * k, count: 128),
                         Gradient(axis: .y, from: c.y - reach, to: c.y + reach, stops: [(0, RGBA(from)), (1, RGBA(to))]))
        }
        disc(r + bezel, 0x2B3243, 0x171B26, reach: r * k + bezel)
        // Well, darkest at the far wall
        disc(r, 0x010204, 0x0B0E16, reach: r * k)
        // Light catching the back edge of the trim
        let edge = r + bezel - 0.5
        back.stroke(Mesh.ellipsePoints(c, edge, edge * k, from: 198 * .pi / 180, to: 342 * .pi / 180, count: 64), 1, RGBA(0xAABEE6, 0.22).packed)
    }

    private mutating func addPaperCup() {
        let rTop = rim.rx
        let g = cupShape, ht = Float(g.height)
        // Cel shading: light, base, two shadow steps
        cup.polygon(silhouette, Gradient(axis: .x, from: sceneMid - rTop, to: sceneMid + rTop, stops: [
            (0, Self.cup), (0.08, Self.cup), (0.08, Self.cupLight), (0.36, Self.cupLight), (0.36, Self.cup), (0.7, Self.cup),
            (0.7, Self.cupShade), (0.9, Self.cupShade), (0.9, Self.cupShade2), (1, Self.cupShade2),
        ]))
        // Paper seam
        func seam(_ z: Double) -> Point {
            let r = Float(g.radius(at: z))
            return Camera.project(r * cos(4.05), r * sin(4.05), Float(z))
        }
        cup.stroke([seam(g.height), seam(0)], 1, Self.ink.alpha(0.12).packed)
        // Cel-shaded occlusion where the cup sinks into the holder: two hard steps
        for (rise, alpha) in [(0.95, Float(0.16)), (0.45, Float(0.34))] {
            func arc(_ z: Double) -> [Point] { Self.ring(Float(g.radius(at: z)), Float(z), from: .pi, to: 2 * .pi) }
            cup.strip(arc(consoleZ - 1), arc(consoleZ + rise), Self.ink.alpha(alpha).packed)
        }
        // Cool rim light from the windscreen along the left edge
        let nudge = Point(1.6, 0)
        cup.stroke([Camera.project(-Float(g.rTop), 0, ht) + nudge, Camera.project(-Float(g.rBottom), 0, 0) + nudge], 3, RGBA(0xB2CDF5, 0.75).packed)
        cup.stroke(silhouette, 2.2, Self.ink.packed, closed: true)
    }

    /// The console in front of the holder, hiding the bottom of the cup.
    private mutating func addConsole(_ mesh: WritableKeyPath<CupArt, Mesh>, alpha: Float) {
        let z = Float(consoleZ)
        let gradient = Gradient(axis: .y, from: dashTop - 30, to: height, stops: dashGradient.stops.map { ($0.at, $0.color.alpha(alpha)) })
        // Only as wide as the holder: beside it the dash is already there, in the same colours
        let line = Self.ring(holderRadius, z, from: .pi, to: 2 * .pi)
        self[keyPath: mesh].strip(line, line.map { Point($0.x, height + 20) }, gradient)
        // Front half of the trim, drawn over the cup
        self[keyPath: mesh].strip(line, Self.ring(holderRadius + 0.32, z, from: .pi, to: 2 * .pi), RGBA(0x1E2330, alpha).packed)
        self[keyPath: mesh].stroke(Self.ring(holderRadius + 0.3, z, from: 1.06 * .pi, to: 1.94 * .pi), 1.5, RGBA(0xBECDEB, 0.2 * alpha).packed)
    }

    /// The cup's inner wall, seen through the opening (the water goes over it).
    private mutating func addOpening() {
        cup.polygon(Mesh.ellipsePoints(opening.center, opening.rx, opening.ry, count: 128),
                    Gradient(axis: .y, from: opening.center.y - opening.ry, to: opening.center.y + opening.ry,
                             stops: [(0, RGBA(0xE6DCC9)), (0.5, RGBA(0xCFC1A8)), (1, RGBA(0xB9AA8F))]))
    }

    /// Clear cup, back half: faint tinted plastic and the base's edges.
    private mutating func addClearBack() {
        cup.polygon(silhouette, RGBA(0xCDE1FF, 0.07).packed)
        cup.stroke(Array(Self.ring(Float(cupShape.rBottom), 0, from: 0, to: 2 * .pi, 96).dropLast()), 1.2, RGBA(0xD7E8FF, 0.28).packed, closed: true)
    }

    /// Clear cup, front half: reflections of the windscreen on the curved wall, and the outline.
    private mutating func addClearFront() {
        let rTop = Float(cupShape.rTop), rBottom = Float(cupShape.rBottom), ht = Float(cupShape.height)
        for (turn, width, alpha) in [(Float(1.22), Float(7), Float(0.32)), (1.32, 2.5, 0.42), (1.8, 3, 0.16)] {
            let a = turn * .pi
            let top = Camera.project(rTop * cos(a), rTop * sin(a), ht)
            let bottom = Camera.project(rBottom * cos(a), rBottom * sin(a), 0)
            // A line with round ends, cut off where it leaves the cup
            let along = simd_normalize(bottom - top) * (width / 2)
            let across = Point(-along.y, along.x)
            func end(_ c: Point, _ sign: Float) -> [Point] {
                (0...12).map { let b = Float($0) / 12 * .pi; return c + (across * cos(b) - along * sin(b)) * sign }
            }
            front.polygon(Mesh.overlap(end(top, 1) + end(bottom, -1), silhouette),
                          Gradient(axis: .y, from: top.y, to: bottom.y, stops: [(0, RGBA(0xEBF5FF, alpha)), (1, RGBA(0xEBF5FF, alpha * 0.25))]))
        }
        front.stroke(silhouette, 1.4, RGBA(0xDCECFF, 0.6).packed, closed: true)
    }

    private mutating func addRim(clear: Bool) {
        let ring = Mesh.ellipsePoints(rim.center, rim.rx, rim.ry, count: 160)
        if clear {
            // Thin moulded plastic lip
            front.stroke(ring, 4, Self.ink.alpha(0.55).packed, closed: true)
            front.stroke(ring, 2, RGBA(0xE8F3FF, 0.85).packed, closed: true)
        } else {
            front.stroke(ring, 7, Self.ink.packed, closed: true)
            front.stroke(ring, 4, Self.cupLight.packed, closed: true)
            // Rolled lip highlight on the near edge
            let near = Mesh.ellipsePoints(rim.center + Point(0, 0.8), rim.rx, rim.ry, from: 27 * .pi / 180, to: 153 * .pi / 180, count: 80)
            front.stroke(near, 1.4, Self.cupShade.packed)
        }
    }
}
