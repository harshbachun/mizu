import Foundation

/// Height of the console surface around the cup holder, cm above the cup floor.
let consoleZ = 2.0
let holderPad = 0.45

struct Drop {
    enum Mode { case air, runner, splat }
    var x = 0.0, y = 0.0, z = 0.0
    var vx = 0.0, vy = 0.0, vz = 0.0
    var size = 0.0
    var mode = Mode.air
    var life = 1.0
}

/// Droplets thrown over the rim, drips running down the wall, and splashes on the console.
final class Particles {
    static let max = 500

    private(set) var drops: [Drop] = []
    /// Seconds since water last left the cup.
    private(set) var sinceSpill = Double.infinity
    /// Drops lost since reset.
    private(set) var lost = 0
    private let random: () -> Double

    init(random: @escaping () -> Double = { Double.random(in: 0..<1) }) {
        self.random = random
        drops.reserveCapacity(Self.max)
    }

    func reset() {
        drops.removeAll(keepingCapacity: true)
        sinceSpill = .infinity
        lost = 0
    }

    func spawn(_ events: [SpillEvent], water: ShallowWater, dt: Double) {
        guard !events.isEmpty else { return }
        sinceSpill = 0
        let g = water.geometry
        for e in events {
            let expected = e.amount * dt * 200
            var n = Int(expected) + (random() < expected.truncatingRemainder(dividingBy: 1) ? 1 : 0)
            while n > 0, drops.count < Self.max {
                n -= 1
                lost += 1
                let phi = e.angle + (random() - 0.5) * 0.12
                let cx = cos(phi), cy = sin(phi)
                let runner = random() < 0.3
                let out = 12 + random() * 30 + e.amount * 40
                let r = g.rTop + (runner ? 0.08 : 0.2)
                var d = Drop()
                d.x = cx * r
                d.y = cy * r
                d.z = g.height + (runner ? -0.1 : 0.1)
                d.vx = cx * out + (random() - 0.5) * 10
                d.vy = cy * out + (random() - 0.5) * 10
                d.vz = runner ? -4 : 8 + random() * 26
                d.size = 0.1 + random() * 0.16 + min(0.12, e.amount * 0.3)
                d.mode = runner ? .runner : .air
                drops.append(d)
            }
        }
    }

    func step(_ dt: Double, _ f: Forces, water: ShallowWater) {
        sinceSpill += dt
        guard !drops.isEmpty else { return }
        let holder = water.radius(at: consoleZ) + holderPad
        // Slowed slightly so the eye can follow a drop
        let k = 0.6 * gravityCM
        let a = (x: -f.ax * k, y: -f.ay * k, z: -(1 + f.az) * k)
        // Compact in place: this runs 120 times a second
        var n = 0
        for i in drops.indices {
            var d = drops[i]
            if keep(&d, dt, f, water, holder: holder, a) { drops[n] = d; n += 1 }
        }
        drops.removeLast(drops.count - n)
    }

    private func keep(_ d: inout Drop, _ dt: Double, _ f: Forces, _ water: ShallowWater,
                      holder: Double, _ a: (x: Double, y: Double, z: Double)) -> Bool {
        switch d.mode {
        case .splat:
            d.life -= dt / 4
            return d.life > 0
        case .runner:
            d.z -= (6 + 10 * Swift.max(0, 1 + f.az)) * dt
            let phi = atan2(d.y, d.x) - f.ax * 0.6 * dt
            let r = water.radius(at: d.z) + 0.06
            d.x = cos(phi) * r
            d.y = sin(phi) * r
            return d.z > consoleZ
        case .air:
            break
        }
        d.vx += a.x * dt
        d.vy += a.y * dt
        d.vz += a.z * dt
        d.x += d.vx * dt
        d.y += d.vy * dt
        d.z += d.vz * dt
        let h = water.geometry.height
        let rxy = hypot(d.x, d.y)
        // Fell back in through the opening: it rejoins the water
        if d.z < h, rxy < water.radius(at: d.z) - 0.05 { return false }
        // Hit the outside of the wall: runs down it
        if d.z < h, d.z > consoleZ, rxy < water.radius(at: d.z) + 0.05 {
            d.mode = .runner
            return true
        }
        if d.z <= consoleZ {
            if rxy <= holder { return false }
            d.z = consoleZ
            d.mode = .splat
            d.size *= 2 + random()
            return true
        }
        return d.z > -20 && rxy < 40
    }
}
