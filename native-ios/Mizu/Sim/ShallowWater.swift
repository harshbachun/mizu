import Foundation

/// The water: a height field on a 40 × 40 grid over the cup's opening, moved by
/// "virtual pipes" between cells. The same model as the web app's v2
/// (`app/src/sim/shallowWater.ts`) and the Android app's `ShallowWater.kt`,
/// ported line for line, with the same constants.
///
/// Calibrated to real water in a 7.6 cm paper cup:
///  - Slosh 3.43 Hz: deep-water first mode, ω² = g·k·tanh(k·h), k = 1.841/R.
///  - Damping ratio ≈ 0.01 for small sloshes, ≈ 0.013 for big ones.
///  - Spill: sharp-crested weir, q = ⅔·Cd·√(2g)·H^1.5 with Cd ≈ 0.6, so k ≈ 0.4.
final class ShallowWater {
    let geometry = CupGeometry(rTop: 4.0, rBottom: 2.9, height: 9.0)

    /// The fill the cup starts at and refills to, cm above the floor.
    private(set) var fullLevel = 7.45
    /// Mean surface height above the cup floor, cm.
    private(set) var level = 7.45
    /// Gravity the water currently feels, in g.
    private(set) var gEff = 1.0
    /// Distance from the highest point of the surface to the rim, cm (negative while spilling).
    private(set) var margin = 0.0

    /// Surface displacement per cell, cm. Mean over the cup is kept at 0.
    private var eta = [Float](repeating: 0, count: Grid.n * Grid.n)
    /// Face velocities, cm/s. ux[i] = face between i and i+1; uy[i] = i and i+N.
    private var ux = [Float](repeating: 0, count: Grid.n * Grid.n)
    private var uy = [Float](repeating: 0, count: Grid.n * Grid.n)
    private var qx = [Float](repeating: 0, count: Grid.n * Grid.n)
    private var qy = [Float](repeating: 0, count: Grid.n * Grid.n)
    private var prevAz = 0.0
    /// Highest surface displacement after the last step, cm (sets the substep count).
    private var maxEta = 0.0
    /// Overflow per angle bin this step.
    private var spillBins = [Double](repeating: 0, count: Grid.spillSamples)
    private var events: [SpillEvent] = []
    private let random: () -> Double
    private let grid = Grid.shared

    init(random: @escaping () -> Double = { Double.random(in: 0..<1) }) {
        self.random = random
        events.reserveCapacity(Grid.spillSamples)
    }

    // Tuning, as in the web app's TUNE defaults
    /// Linear velocity damping, 1/s (boundary-layer friction). ζ ≈ damp / (2·ω).
    private static let damping = 0.4
    /// Quadratic drag, 1/cm. Large sloshes lose energy faster, like breaking.
    private static let drag = 0.015
    /// How much the local depth changes the wave speed (0 = linear, 1 = full shallow water).
    private static let nonlinear = 0.45
    /// Weir discharge coefficient for water going over the rim.
    private static let spillK = 0.4
    /// Courant number per substep.
    private static let cfl = 0.45

    func radius(at z: Double) -> Double { geometry.radius(at: z) }

    /// Change how much water is in the cup now, cm above the floor; this becomes the new full. Waves carry on.
    func setFill(level: Double) {
        fullLevel = level
        self.level = level
    }

    /// Remaining water as a fraction of a full cup.
    var fraction: Double { geometry.ml(at: level) / geometry.ml(at: fullLevel) }

    func reset() {
        level = fullLevel
        settle()
        prevAz = 0
    }

    /// Calm the surface without changing how much water is left.
    func settle() {
        maxEta = 0
        for i in eta.indices { eta[i] = 0; ux[i] = 0; uy[i] = 0 }
    }

    /// Surface displacement from `level` at (u, w), cm. u across (−1 left … 1 right), w along the car (−1 driver … 1 front).
    func height(_ u: Double, _ w: Double) -> Double {
        let n = Grid.n
        let hi = Double(n) - 1.001
        let fx = min(hi, max(0, (u + Grid.ext) / Grid.dx - 0.5))
        let fy = min(hi, max(0, (w + Grid.ext) / Grid.dx - 0.5))
        let i = Int(fx), j = Int(fy)
        let tx = fx - Double(i), ty = fy - Double(j)
        let a = j * n + i
        let top = Double(eta[a]) + Double(eta[a + 1] - eta[a]) * tx
        let bot = Double(eta[a + n]) + Double(eta[a + n + 1] - eta[a + n]) * tx
        return top + (bot - top) * ty
    }

    /// Drop a gaussian bump onto the surface, then re-centre it so no water is created.
    func disturb(u: Double, w: Double, amp: Double, radius: Double) {
        let r2 = radius * radius
        for i in grid.inner {
            let du = grid.cu[i] - u, dw = grid.cw[i] - w
            let d2 = du * du + dw * dw
            if d2 < 9 * r2 { eta[i] += Float(amp * exp(-d2 / r2)) }
        }
        recentre()
    }

    /// Keep mean(eta) at 0: `level` alone says how much water is in the cup.
    private func recentre() {
        var mean = 0.0
        for i in grid.inner { mean += Double(eta[i]) }
        let m = Float(mean / Double(grid.inner.count))
        for i in grid.inner { eta[i] -= m }
    }

    /// One physics step. Returns the water that went over the rim.
    @discardableResult
    func step(_ dt: Double, _ f: Forces) -> [SpillEvent] {
        let gEff = max(0.03, 1 + f.az)
        self.gEff = gEff
        let r = radius(at: level)
        let dxp = Grid.dx * r // cell size, cm
        let gp = gEff * gravityCM
        let k1 = 1.841 / r // first sloshing mode of a cylinder
        let he = tanh(k1 * level) / k1

        // Substeps from the fastest wave actually present: the deepest column seen last
        // step (plus 10%). Calm water needs fewer substeps than a violent slosh.
        let dMax = min(he * 3, max(he, he + Self.nonlinear * maxEta))
        let c = sqrt(gp * dMax) * 1.1
        let subs = min(16, max(1, Int((dt / (Self.cfl * dxp / c)).rounded(.up))))
        flow(substeps: subs, h: dt / Double(subs), he: he, gp: gp, dxp: dxp, f: f)

        // Vertical shocks scatter ripples
        let jz = (f.az - prevAz) / dt
        prevAz = f.az
        let jzAbs = abs(jz)
        if jzAbs > 2.5, random() < jzAbs * dt * 0.9 {
            let rr = sqrt(random()) * 0.7
            let t = random() * .pi * 2
            disturb(u: rr * cos(t), w: rr * sin(t), amp: (jz < 0 ? 1 : -1) * min(0.22, jzAbs * 0.012), radius: 0.16)
        }
        if random() < abs(f.az) * dt * 5 {
            let rr = sqrt(random()) * 0.85
            let t = random() * .pi * 2
            disturb(u: rr * cos(t), w: rr * sin(t), amp: (random() - 0.5) * 0.05, radius: 0.1)
        }

        spill(dt: dt, gp: gp, dxp: dxp)
        return events
    }

    /// The hot loop (about 16 000 cell updates a step, 120 steps a second): single precision,
    /// every constant worked out once, and direct pointers so there are no bounds checks.
    private func flow(substeps: Int, h: Double, he: Double, gp: Double, dxp: Double, f: Forces) {
        let n = Grid.n
        let push = Float(h * gp / dxp)
        let bx = Float(h * f.ax * gravityCM)
        let by = Float(h * f.ay * gravityCM)
        let damp = Float(1 + h * Self.damping)
        let drag = Float(h * Self.drag)
        let heF = Float(he)
        let nl = Float(Self.nonlinear)
        let lo = Float(he * 0.25)
        let hi = Float(he * 3)
        let k = Float(h / dxp)
        eta.withUnsafeMutableBufferPointer { e in
        ux.withUnsafeMutableBufferPointer { ux in
        uy.withUnsafeMutableBufferPointer { uy in
        qx.withUnsafeMutableBufferPointer { qx in
        qy.withUnsafeMutableBufferPointer { qy in
            for _ in 0..<substeps {
                // Momentum: pressure gradient plus the car's pseudo-force, with friction
                for a in grid.xf {
                    let ea = e[a], eb = e[a + 1]
                    var v = ux[a] - push * (eb - ea) - bx
                    v /= damp + drag * abs(v)
                    ux[a] = v
                    qx[a] = v * min(hi, max(lo, heF + nl * (v > 0 ? ea : eb)))
                }
                for a in grid.yf {
                    let ea = e[a], eb = e[a + n]
                    var v = uy[a] - push * (eb - ea) - by
                    v /= damp + drag * abs(v)
                    uy[a] = v
                    qy[a] = v * min(hi, max(lo, heF + nl * (v > 0 ? ea : eb)))
                }
                // Continuity: closed walls have q = 0 (those faces are never written)
                for i in grid.inner { e[i] -= k * (qx[i] - qx[i - 1] + qy[i] - qy[i - n]) }
            }
        }}}}}
    }

    /// Water above the rim leaves the wall cells; the volume is exact.
    private func spill(dt: Double, gp: Double, dxp: Double) {
        // When the car goes light, water climbs the walls: the effective rim drops.
        let rim = geometry.height - max(0, 0.5 - gEff) * 3.5
        // Spill events come from the same cells that lose the water, binned by angle,
        // so every drop of lost water shows up as a spill (and nothing else does).
        for b in spillBins.indices { spillBins[b] = 0 }
        var removed = 0.0
        var maxZ = -Double.infinity
        for i in grid.rim {
            let z = level + Double(eta[i])
            if z > maxZ { maxZ = z }
            let o = z - rim
            if o <= 0 { continue }
            let d = o * min(1, Self.spillK * sqrt(2 * gp * o) * dt / dxp)
            eta[i] -= Float(d)
            removed += d
            let b = grid.rimBin[i]
            if o > spillBins[b] { spillBins[b] = o }
        }
        // Hard limits for violent inputs: no crest far above the rim, no trough below
        // the cup floor. Clamping moves water around but never adds or removes it.
        let top = Float(rim + 0.4 - level)
        let floorZ = Float(-level * 0.95)
        var clamped = removed > 0
        var maxE: Float = 0
        for i in grid.inner {
            if eta[i] > top { eta[i] = top; clamped = true }
            else if eta[i] < floorZ { eta[i] = floorZ; clamped = true }
            if eta[i] > maxE { maxE = eta[i] }
        }
        maxEta = Double(maxE)
        if clamped {
            // Only what went over the rim leaves the cup. Whatever the clamps added or
            // cut is spread evenly over every cell, so volume is exact.
            level = max(1.2, level - removed / Double(grid.inner.count))
            recentre()
        }
        for (i, src) in zip(grid.outside, grid.outsideSource) { eta[i] = eta[src] }

        events.removeAll(keepingCapacity: true)
        for b in spillBins.indices where spillBins[b] > 0 {
            events.append(SpillEvent(angle: (Double(b) + 0.5) / Double(Grid.spillSamples) * .pi * 2, amount: spillBins[b]))
        }
        margin = rim - maxZ
    }
}

/// The water grid's fixed layout, shared by every `ShallowWater`, built once.
private struct Grid {
    static let shared = Grid()
    static let n = 40
    static let ext = 1.1
    static let dx = 2 * ext / Double(n)
    static let spillSamples = 72

    /// Cell centres.
    var cu = [Double](repeating: 0, count: n * n)
    var cw = [Double](repeating: 0, count: n * n)
    /// Cells inside the cup, and those whose right / front neighbour is inside too.
    var inner: [Int] = []
    var xf: [Int] = []
    var yf: [Int] = []
    /// Cells along the wall, and each one's angle bin for spill events.
    var rim: [Int] = []
    var rimBin = [Int](repeating: 0, count: n * n)
    /// Every cell outside the cup copies its nearest wall cell, so sampling near the wall is smooth.
    var outside: [Int] = []
    var outsideSource: [Int] = []

    private init() {
        let n = Self.n
        var mask = [Bool](repeating: false, count: n * n)
        for j in 0..<n { for i in 0..<n {
            let idx = j * n + i
            let u = -Self.ext + (Double(i) + 0.5) * Self.dx
            let w = -Self.ext + (Double(j) + 0.5) * Self.dx
            cu[idx] = u
            cw[idx] = w
            if u * u + w * w <= 1 { mask[idx] = true; inner.append(idx) }
        }}
        for i in inner {
            if mask[i + 1] { xf.append(i) }
            if mask[i + n] { yf.append(i) }
            if !mask[i - 1] || !mask[i + 1] || !mask[i - n] || !mask[i + n] { rim.append(i) }
        }
        for r in rim {
            let a = (atan2(cw[r], cu[r]) + .pi * 2).truncatingRemainder(dividingBy: .pi * 2)
            rimBin[r] = min(Self.spillSamples - 1, Int(a / (.pi * 2) * Double(Self.spillSamples)))
        }
        for idx in 0..<(n * n) where !mask[idx] {
            var best = -1
            var bd = Double.infinity
            for r in rim {
                let du = cu[r] - cu[idx], dw = cw[r] - cw[idx]
                let d = du * du + dw * dw
                if d < bd { bd = d; best = r }
            }
            outside.append(idx)
            outsideSource.append(best)
        }
    }
}
