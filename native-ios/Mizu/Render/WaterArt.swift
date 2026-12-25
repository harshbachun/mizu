import Foundation
import simd

/// The water, drawn from the simulation's height field: a round mesh of
/// 18 × 96 quads, shaded flat (cel-style), with three reflections and a bright
/// waterline; plus the side of the water in a see-through cup, water running
/// over the lip, and drops.
struct WaterArt {
    private static let rings = 18
    private static let spokes = 96
    private static let lipSamples = 72
    private static let around = Mesh.unitCircle(spokes)

    /// Mesh points in the cup's space, cm, and in the scene.
    private var world = [SIMD3<Float>](repeating: .zero, count: (rings + 1) * spokes)
    private var scene = [Point](repeating: .zero, count: (rings + 1) * spokes)
    /// Quads front to back: the renderer keeps the first one to reach a pixel (see SceneRenderer).
    private let order: [Int]
    /// Overall slope of the water, which the reflections allow for.
    private var tilt = SIMD2<Double>.zero
    private var lip = [Double](repeating: 0, count: lipSamples)

    init() {
        let keys = (0..<(Self.rings * Self.spokes)).map { q -> (quad: Int, depth: Float) in
            let r = (Float(q / Self.spokes) + 0.5) / Float(Self.rings)
            let a = (Float(q % Self.spokes) + 0.5) / Float(Self.spokes) * 2 * .pi
            return (q, r * sin(a))
        }
        order = keys.sorted { $0.depth < $1.depth }.map(\.quad)
    }

    /// Follow the water: call once a frame, before the rest.
    mutating func update(_ water: ShallowWater) {
        let cap = water.geometry.height + 0.3
        for ring in 0...Self.rings {
            let r = Double(ring) / Double(Self.rings)
            for spoke in 0..<Self.spokes {
                let d = Self.around[spoke]
                let c = Double(d.x), s = Double(d.y)
                let z = min(cap, water.level + water.height(r * c * 0.97, r * s * 0.97))
                let rr = water.radius(at: z) * r
                let p = SIMD3(Float(rr * c), Float(rr * s), Float(z))
                let i = ring * Self.spokes + spoke
                world[i] = p
                scene[i] = Camera.project(p.x, p.y, p.z)
            }
        }
    }

    /// The surface, flat-shaded, `alpha` see-through.
    mutating func surface(into mesh: inout Mesh, _ water: ShallowWater, alpha: Float) {
        // Light from upper left, slightly behind
        let lamp = simd_normalize(SIMD3<Float>(-0.42, 0.5, 0.76))
        // Shade only the waves: the bulk tilt is already visible in the geometry
        let r0 = water.radius(at: water.level)
        let tx = (water.height(0.9, 0) - water.height(-0.9, 0)) / 1.8 / r0
        let ty = (water.height(0, 0.9) - water.height(0, -0.9)) / 1.8 / r0
        tilt = SIMD2(tx, ty) * r0
        let flat = simd_dot(simd_normalize(SIMD3(Float(-tx), Float(-ty), 1)), lamp)

        let light = CupArt.light.alpha(alpha).packed, deep = CupArt.deep.alpha(alpha).packed
        let edge = CupArt.edge.alpha(alpha).packed, mid = CupArt.mid.alpha(alpha).packed
        let n = Self.spokes
        for q in order {
            let ring = q / n, spoke = q % n
            let a0 = q, a1 = ring * n + (spoke + 1) % n
            let b0 = a0 + n, b1 = a1 + n
            // Normal from the diagonals
            var normal = simd_cross(world[b1] - world[a0], world[b0] - world[a1])
            let l = simd_length(normal)
            if l > 0 { normal /= l }
            if normal.z < 0 { normal = -normal }
            let shade = simd_dot(normal, lamp) - flat
            let color = if shade > 0.035 { light } else if shade < -0.035 { deep } else if ring >= 15 { edge } else { mid }
            mesh.quad(scene[a0], scene[a1], scene[b1], scene[b0], color)
        }
    }

    /// The side of the water, seen through a clear wall: from the cup's floor up to the live
    /// surface edge. The shader colours it.
    func body(into mesh: inout Mesh, _ water: ShallowWater) {
        let r = Float(water.radius(at: 0))
        let edge = Self.rings * Self.spokes
        func floor(_ i: Int) -> Point { Camera.project(r * Self.around[i].x, r * Self.around[i].y, 0) }
        for i in 0..<Self.spokes {
            let j = (i + 1) % Self.spokes
            mesh.quad(floor(i), floor(j), scene[edge + j], scene[edge + i], SIMD4(repeating: 255))
        }
    }

    /// Windscreen reflections: smooth shapes on the surface, bent by the local slope.
    func reflections(into mesh: inout Mesh, _ water: ShallowWater) {
        reflection(into: &mesh, water, at: (-0.12, 0.34), size: (0.5, 0.13), CupArt.shine.alpha(0.95))
        reflection(into: &mesh, water, at: (0.05, 0.6), size: (0.3, 0.035), CupArt.light.alpha(0.9))
        reflection(into: &mesh, water, at: (0.42, -0.42), size: (0.12, 0.05), CupArt.light.alpha(0.7))
    }

    private func reflection(into mesh: inout Mesh, _ water: ShallowWater, at c: (u: Double, v: Double), size: (u: Double, v: Double), _ color: RGBA) {
        let cap = water.geometry.height + 0.3
        let e = 0.04
        func place(_ u0: Double, _ v0: Double) -> Point {
            var u = u0, v = v0
            let gu = (water.height(u + e, v) - water.height(u - e, v)) / (2 * e) - tilt.x
            let gv = (water.height(u, v + e) - water.height(u, v - e)) / (2 * e) - tilt.y
            u -= gu * 0.6 + tilt.x * 0.12
            v -= gv * 0.6 + tilt.y * 0.12
            let r = (u * u + v * v).squareRoot()
            if r > 0.96 { u *= 0.96 / r; v *= 0.96 / r }
            let z = min(cap, water.level + water.height(u, v))
            let rr = water.radius(at: z)
            return Camera.project(Float(u * rr), Float(v * rr), Float(z))
        }
        // The outline goes round from one end to the other, so its two halves pair up into a strip:
        // unlike a fan from the middle, that never overlaps itself when a wave bends the shape
        let n = 28
        let paint = color.packed
        func pair(_ i: Int) -> (far: Point, near: Point) {
            let t = Double(i) / Double(n) * .pi
            let x = c.u + size.u * cos(t), h = size.v * sin(t)
            // Slightly crescent-shaped: flatten the lower edge
            return (place(x, c.v + h), place(x, c.v - h * 0.55))
        }
        var a = pair(0)
        for i in 1...n {
            let b = pair(i)
            mesh.quad(a.far, b.far, b.near, a.near, paint)
            a = b
        }
    }

    /// The bright line where the water meets the wall: round the back, or all the way when the cup is clear.
    func waterline(into mesh: inout Mesh, clear: Bool) {
        let color = CupArt.shine.alpha(0.9).packed
        let edge = Array(scene[(Self.rings * Self.spokes)...])
        if clear {
            mesh.stroke(edge, 1.6, color, closed: true)
        } else {
            // From just past the right side, round the back, to just past the left
            let n = Self.spokes
            mesh.stroke((-2...(n / 2 + 2)).map { edge[($0 + n) % n] }, 1.6, color)
        }
    }

    /// Water running over the lip: runs of wet rim as smooth arcs, in three layers
    /// (more water over the lip = wider and more opaque).
    mutating func overLip(into mesh: inout Mesh, _ water: ShallowWater, rim: (center: Point, rx: Float, ry: Float)) {
        let n = Self.lipSamples
        var any = false
        for s in 0..<n {
            let a = Double(s) / Double(n) * 2 * .pi
            lip[s] = water.level + water.height(cos(a) * 0.97, sin(a) * 0.97) - water.geometry.height
            if lip[s] > 0 { any = true }
        }
        guard any else { return }
        for (over, width, alpha) in [(0.0, Float(4), Float(0.4)), (0.1, 6, 0.4), (0.2, 8, 0.85)] {
            let color = CupArt.light.alpha(alpha).packed
            // Start the walk on a dry sample so runs never wrap; all wet means a full ring
            guard let start = lip.firstIndex(where: { $0 <= over }) else {
                mesh.stroke(Mesh.ellipsePoints(rim.center, rim.rx, rim.ry, count: 128), width, color, closed: true)
                continue
            }
            var from: Int?
            for k in 1...n {
                let wet = lip[(start + k) % n] > over && k < n
                if wet, from == nil { from = start + k }
                if !wet, let first = from {
                    from = nil
                    // Half a sample more at either end; angles on screen run the other way
                    let a = (Float(first) - 0.5) / Float(n) * 2 * .pi, b = (Float(start + k) - 0.5) / Float(n) * 2 * .pi
                    mesh.stroke(Mesh.ellipsePoints(rim.center, rim.rx, rim.ry, from: -b, to: -a, count: 2 + (start + k - first) * 2), width, color, round: true)
                }
            }
        }
    }

    /// Drops behind the cup or in front of it.
    static func drops(into mesh: inout Mesh, _ drops: [Drop], behind: Bool) {
        let k = Camera.sinTilt
        // Splats lie on the dash, under anything in the air: draw them first
        for d in drops where d.mode == .splat && (d.y > 0) == behind {
            let p = Camera.project(Float(d.x), Float(d.y), Float(d.z))
            let r = max(1.1, Float(d.size) * Camera.scale)
            let alpha = Float(min(1, d.life * 1.6) * 0.75)
            mesh.dot(p, r, r * k, CupArt.edge.alpha(alpha).packed)
            mesh.dot(p - Point(r, r * k) * 0.25, r * 0.35, r * k * 0.3, CupArt.light.alpha(alpha).packed)
        }
        // Flying drops and runners, stretched along their movement on screen
        let ink = CupArt.ink.packed, mid = CupArt.mid.packed, shine = CupArt.shine.packed
        for d in drops where d.mode != .splat && (d.y > 0) == behind {
            if d.mode == .runner, behind { continue }
            let p = Camera.project(Float(d.x), Float(d.y), Float(d.z))
            let r = max(1.1, Float(d.size) * Camera.scale)
            var axis = Point(0, 1), stretch: Float = 1.3
            if d.mode == .air {
                let v = Point(Float(d.vx), -Float(d.vz) * Camera.cosTilt - Float(d.vy) * k) * Camera.scale
                let speed = simd_length(v)
                stretch = min(2.4, 1 + speed / 900)
                axis = speed > 0 ? v / speed : Point(1, 0)
            }
            // Outline r/5 wide, half of it outside the shape
            mesh.dot(p, r * stretch + r / 10, r * 1.1, axis: axis, ink)
            mesh.dot(p, r * stretch - r / 10, r * 0.9, axis: axis, mid)
            let across = Point(-axis.y, axis.x)
            mesh.dot(p - axis * (r * 0.2) - across * (r * 0.35), r * 0.32, r * 0.32, shine)
        }
    }

    /// The red edge of the screen as water spills, `strength` 0…1.
    static func vignette(into mesh: inout Mesh, sceneHeight h: Float, strength: Float) {
        guard strength > 0.01 else { return }
        let color = RGBA(0xE0603F, 0.55 * strength).packed, none = RGBA(0xE0603F, 0).packed
        let c = Point(sceneMid, h * 0.55)
        let r = max(sceneWidth * 0.6, h * 0.4) * 1.25
        let circle = Mesh.unitCircle(64)
        for i in circle.indices {
            let a = circle[i], b = circle[(i + 1) % circle.count]
            mesh.quad(c + a * r * 0.55, c + b * r * 0.55, c + b * r, c + a * r, none, color)
            mesh.quad(c + a * r, c + b * r, c + b * r * 3, c + a * r * 3, color)
        }
    }
}
