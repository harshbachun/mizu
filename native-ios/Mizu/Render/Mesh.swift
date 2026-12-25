import Foundation
import simd

/// A point in the scene: 393 across, y down.
typealias Point = SIMD2<Float>

/// What the vertex shader reads (see Shaders.metal).
struct Vertex {
    var position: Point
    var color: SIMD4<UInt8>
}

/// Triangles, built up from simple shapes. Everything Mizu draws is one of
/// these: the GPU's multisampling smooths the edges, so no image, path or
/// layer is ever rasterised on the CPU.
struct Mesh {
    private(set) var vertices: [Vertex] = []

    var count: Int { vertices.count }

    mutating func removeAll() { vertices.removeAll(keepingCapacity: true) }
    mutating func reserve(_ n: Int) { vertices.reserveCapacity(n) }

    /// Points around the unit circle, a full turn from the right, clockwise on screen.
    private static let circle16 = unitCircle(16)
    static func unitCircle(_ n: Int) -> [Point] {
        (0..<n).map { let a = Float($0) / Float(n) * 2 * .pi; return Point(cos(a), sin(a)) }
    }

    // MARK: Triangles and quads

    mutating func triangle(_ a: Point, _ b: Point, _ c: Point, _ color: SIMD4<UInt8>) {
        vertices.append(Vertex(position: a, color: color))
        vertices.append(Vertex(position: b, color: color))
        vertices.append(Vertex(position: c, color: color))
    }

    mutating func triangle(_ a: Point, _ b: Point, _ c: Point, _ ca: SIMD4<UInt8>, _ cb: SIMD4<UInt8>, _ cc: SIMD4<UInt8>) {
        vertices.append(Vertex(position: a, color: ca))
        vertices.append(Vertex(position: b, color: cb))
        vertices.append(Vertex(position: c, color: cc))
    }

    /// Corners in order around the shape.
    mutating func quad(_ a: Point, _ b: Point, _ c: Point, _ d: Point, _ color: SIMD4<UInt8>) {
        triangle(a, b, c, color)
        triangle(a, c, d, color)
    }

    /// As above, one colour along the edge a–b and another along c–d.
    mutating func quad(_ a: Point, _ b: Point, _ c: Point, _ d: Point, _ ab: SIMD4<UInt8>, _ cd: SIMD4<UInt8>) {
        triangle(a, b, c, ab, ab, cd)
        triangle(a, c, d, ab, cd, cd)
    }

    mutating func rect(_ x0: Float, _ y0: Float, _ x1: Float, _ y1: Float, _ color: SIMD4<UInt8>) {
        quad(Point(x0, y0), Point(x1, y0), Point(x1, y1), Point(x0, y1), color)
    }

    // MARK: Filled shapes

    /// A convex polygon.
    mutating func polygon(_ p: [Point], _ color: SIMD4<UInt8>) {
        guard p.count > 2 else { return }
        for i in 1..<(p.count - 1) { triangle(p[0], p[i], p[i + 1], color) }
    }

    /// A convex polygon filled with a gradient: cut into one piece per span
    /// between stops, so each piece's corners carry its exact colours.
    mutating func polygon(_ p: [Point], _ g: Gradient) {
        let along: (Point) -> Float = { g.axis == .x ? $0.x : $0.y }
        let length = g.to - g.from
        for i in 0...g.stops.count {
            let first = g.stops[max(0, i - 1)], last = g.stops[min(g.stops.count - 1, i)]
            let lo = i == 0 ? -Float.infinity : g.from + first.at * length
            let hi = i == g.stops.count ? Float.infinity : g.from + last.at * length
            guard hi > lo else { continue }
            var piece = p
            if lo.isFinite { piece = Self.clip(piece) { along($0) - lo } }
            if hi.isFinite { piece = Self.clip(piece) { hi - along($0) } }
            guard piece.count > 2 else { continue }
            let colors = piece.map { point -> SIMD4<UInt8> in
                if !lo.isFinite || !hi.isFinite { return (lo.isFinite ? first : last).color.packed }
                return first.color.mixed(last.color, min(1, max(0, (along(point) - lo) / (hi - lo)))).packed
            }
            for k in 1..<(piece.count - 1) {
                triangle(piece[0], piece[k], piece[k + 1], colors[0], colors[k], colors[k + 1])
            }
        }
    }

    /// The part of a convex polygon where `side` is positive.
    private static func clip(_ p: [Point], _ side: (Point) -> Float) -> [Point] {
        var out: [Point] = []
        for i in p.indices {
            let a = p[i], b = p[(i + 1) % p.count]
            let da = side(a), db = side(b)
            if da >= 0 { out.append(a) }
            if (da >= 0) != (db >= 0) { out.append(a + (b - a) * (da / (da - db))) }
        }
        return out
    }

    /// Where two convex polygons overlap.
    static func overlap(_ p: [Point], _ window: [Point]) -> [Point] {
        var area: Float = 0
        for i in window.indices {
            let a = window[i], b = window[(i + 1) % window.count]
            area += a.x * b.y - b.x * a.y
        }
        let sign: Float = area >= 0 ? 1 : -1
        var out = p
        for i in window.indices {
            let a = window[i], e = window[(i + 1) % window.count] - a
            guard simd_length_squared(e) > 1e-8 else { continue }
            out = clip(out) { sign * (e.x * ($0.y - a.y) - e.y * ($0.x - a.x)) }
        }
        return out
    }

    static func contains(_ polygon: [Point], _ p: Point) -> Bool {
        var inside = false
        var j = polygon.count - 1
        for i in polygon.indices {
            let a = polygon[i], b = polygon[j]
            if (a.y > p.y) != (b.y > p.y), p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x { inside.toggle() }
            j = i
        }
        return inside
    }

    static func ellipsePoints(_ center: Point, _ rx: Float, _ ry: Float, from: Float = 0, to: Float = 2 * .pi, count: Int) -> [Point] {
        let closed = to - from >= 2 * .pi - 1e-4
        return (0..<count).map {
            let a = from + (to - from) * Float($0) / Float(closed ? count : count - 1)
            return center + Point(rx * cos(a), ry * sin(a))
        }
    }

    /// A small ellipse, optionally turned: `axis` is the direction of its x radius (unit length).
    mutating func dot(_ center: Point, _ rx: Float, _ ry: Float, axis: Point = Point(1, 0), _ color: SIMD4<UInt8>) {
        let ex = axis * rx, ey = Point(-axis.y, axis.x) * ry
        let unit = Self.circle16
        func at(_ i: Int) -> Point { center + ex * unit[i].x + ey * unit[i].y }
        let first = at(0)
        var previous = at(1)
        for i in 2..<unit.count {
            let next = at(i)
            triangle(first, previous, next, color)
            previous = next
        }
    }

    /// The area between two lines with the same number of points.
    mutating func strip(_ a: [Point], _ b: [Point], _ color: SIMD4<UInt8>) {
        for i in 1..<min(a.count, b.count) { quad(a[i - 1], a[i], b[i], b[i - 1], color) }
    }

    mutating func strip(_ a: [Point], _ b: [Point], _ g: Gradient) {
        for i in 1..<min(a.count, b.count) { polygon([a[i - 1], a[i], b[i], b[i - 1]], g) }
    }

    // MARK: Lines

    /// A line through `points`, `width` wide, joined smoothly at each point.
    mutating func stroke(_ points: [Point], _ width: Float, _ color: SIMD4<UInt8>, closed: Bool = false, round: Bool = false) {
        let p = points.enumerated().filter { $0.offset == 0 || simd_distance_squared($0.element, points[$0.offset - 1]) > 1e-8 }.map(\.element)
        let n = p.count
        guard n > 1 else { return }
        let half = width / 2
        func normal(_ a: Point, _ b: Point) -> Point {
            let d = simd_normalize(b - a)
            return Point(-d.y, d.x)
        }
        func offset(_ i: Int) -> Point {
            let before = i > 0 ? normal(p[i - 1], p[i]) : closed ? normal(p[n - 1], p[0]) : normal(p[0], p[1])
            let after = i < n - 1 ? normal(p[i], p[i + 1]) : closed ? normal(p[n - 1], p[0]) : before
            let m = before + after
            let l = simd_length(m)
            guard l > 0.1 else { return before * half }
            // Longer at a corner, so both sides keep their width
            return m / l * half / max(0.5, l / 2)
        }
        var previous = offset(0)
        let first = previous
        for i in 1..<n {
            let next = offset(i)
            quad(p[i - 1] + previous, p[i] + next, p[i] - next, p[i - 1] - previous, color)
            previous = next
        }
        if closed {
            quad(p[n - 1] + previous, p[0] + first, p[0] - first, p[n - 1] - previous, color)
        } else if round {
            cap(p[0], from: first, color)
            cap(p[n - 1], from: -previous, color)
        }
    }

    /// Half a disc on the end of a line, starting at `from` (half the line's width, across it).
    private mutating func cap(_ center: Point, from: Point, _ color: SIMD4<UInt8>) {
        var previous = center + from
        for i in 1...8 {
            let a = Float(i) / 8 * .pi
            let next = center + Point(from.x * cos(a) - from.y * sin(a), from.x * sin(a) + from.y * cos(a))
            triangle(center, previous, next, color)
            previous = next
        }
    }
}
