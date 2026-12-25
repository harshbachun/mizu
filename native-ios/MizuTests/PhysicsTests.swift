import Foundation
import Testing
@testable import Mizu

private let dt = 1.0 / 120
private let G = gravityMS

private func rad(_ degrees: Double) -> Double { degrees * .pi / 180 }
private func ramp(_ t: Double, _ length: Double) -> Double { t <= 0 ? 0 : t >= length ? 1 : 0.5 - 0.5 * cos(.pi * t / length) }

/// The same numbers every run.
private func seeded(_ seed: UInt64) -> () -> Double {
    var s = seed &* 0x9E37_79B9_7F4A_7C15
    return {
        s = s &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
        return Double(s >> 11) / Double(1 << 53)
    }
}

private func isClose(_ a: Double, _ b: Double, _ within: Double = 1e-9) -> Bool { abs(a - b) <= within }

/// The same cases as the Android app's PhysicsTest.kt and the web app's tests.
@Suite struct Water {
    @Test func `at rest stays flat and full`() {
        let w = ShallowWater(random: seeded(1))
        for _ in 0..<600 { w.step(dt, Forces()) }
        #expect(isClose(w.fraction, 1))
        #expect(isClose(w.height(0.5, 0.5), 0, 1e-6))
    }

    @Test func `sloshes at real water's frequency, about 3.4 Hz`() {
        let w = ShallowWater(random: seeded(2))
        // Push sideways for 0.1 s, then let it ring and count zero crossings at the right wall
        var previous = 0.0, crossings = 0, last = 0.0
        var first: Double?
        for i in 0..<(4 * 120) {
            w.step(dt, Forces(ax: i < 12 ? 0.15 : 0))
            let h = w.height(0.9, 0), t = Double(i) * dt
            if t > 0.5, previous < 0, h >= 0 {
                if first == nil { first = t } else { crossings += 1; last = t }
            }
            previous = h
        }
        let hz = Double(crossings) / (last - (first ?? 0))
        #expect(hz > 3.2 && hz < 3.7)
    }

    @Test func `damping ratio is as small as real water's`() {
        let w = ShallowWater(random: seeded(3))
        var peaks: [Double] = []
        var a = 0.0, b = 0.0
        for i in 0..<(8 * 120) {
            w.step(dt, Forces(ax: i < 12 ? 0.12 : 0))
            let h = w.height(0.9, 0)
            if i > 60, b > a, b > h, b > 0 { peaks.append(b) }
            a = b
            b = h
        }
        let n = min(12, peaks.count - 1)
        let zeta = log(peaks[0] / peaks[n]) / Double(n) / (2 * .pi)
        #expect(zeta > 0.006 && zeta < 0.02)
    }

    @Test func `a hard stop at 0.9 g spills, and drops are thrown`() {
        let w = ShallowWater(random: seeded(4))
        let p = Particles(random: seeded(5))
        for i in 0..<(3 * 120) {
            let f = Forces(ay: -0.9 * ramp(Double(i) * dt, 0.3))
            p.spawn(w.step(dt, f), water: w, dt: dt)
            p.step(dt, f, water: w)
        }
        #expect(w.fraction < 0.99)
        #expect(p.lost > 0)
        #expect(w.level >= 1.2)
    }

    @Test func `250 ml sits 1.9 cm below the rim`() {
        let g = ShallowWater().geometry
        let z = g.level(for: 250)
        #expect(isClose(z, 7.115, 0.005))
        #expect(isClose(g.ml(at: z), 250, 1e-6))
        #expect(isClose(g.ml(at: 7.45), 265.1, 0.1))
    }
}

@Suite struct Sensors {
    @Test func `upright mount, screen to the driver, reads zero at rest`() {
        let f = frameFromGravity(Vec3(0, G, 0))
        let r = forces(from: Vec3(0, G, 0), in: f)
        #expect(isClose(r.ax, 0) && isClose(r.ay, 0) && isClose(r.az, 0))
        #expect(isClose(f.forward.z, -1))
        #expect(isClose(f.right.x, 1))
    }

    @Test func `upright mount - braking, a right-hand corner and a bump`() {
        let f = frameFromGravity(Vec3(0, G, 0))
        #expect(isClose(forces(from: Vec3(0, G, 0.4 * G), in: f).ay, -0.4))
        #expect(isClose(forces(from: Vec3(0.3 * G, G, 0), in: f).ax, 0.3))
        #expect(isClose(forces(from: Vec3(0, 1.5 * G, 0), in: f).az, 0.5))
    }

    @Test func `a mount tilted back 25 degrees reads level at rest and true forces in motion`() {
        let rest = Vec3(0, G * cos(rad(25)), G * sin(rad(25)))
        let f = frameFromGravity(rest)
        let r = forces(from: rest, in: f)
        #expect(isClose(r.ax, 0) && isClose(r.ay, 0) && isClose(r.az, 0))
        #expect(isClose(forces(from: rest + f.forward * 0.3 * G, in: f).ay, 0.3))
    }

    @Test func `a phone lying flat takes its top as forward`() {
        let f = frameFromGravity(Vec3(0, 0, G))
        #expect(isClose(f.forward.y, 1))
        #expect(isClose(f.right.x, 1))
        #expect(isClose(forces(from: Vec3(0, 0.25 * G, G), in: f).ay, 0.25))
    }

    @Test func `the low-pass keeps a corner and cuts shake near the slosh frequency`() throws {
        var m = MotionFilter()
        var worst = 0.0
        for i in 0..<600 {
            let t = Double(i) / 60
            let x = 0.3 * G + 0.2 * G * sin(2 * .pi * 30 * t + 0.3) + 0.05 * G * sin(2 * .pi * 3.4 * t)
            m.feed(Vec3(x, G, 0), at: t)
            if t > 1 { worst = max(worst, abs(try #require(m.value).x / G - 0.3)) }
        }
        #expect(worst < 0.016)
        #expect(isClose(m.rate, 60, 1))
    }

    @Test func `the car measures the mount, then follows the forces`() {
        let c = SensorCar()
        let rest = leaning(15)
        #expect(c.step(dt, reading: rest, gpsSpeed: nil).ax == 0)
        c.beginMount()
        for _ in 0..<180 { c.step(dt, reading: rest, gpsSpeed: nil) }
        #expect(c.endMount())
        #expect(c.mountNoise < 0.01)
        let r = c.step(dt, reading: rest, gpsSpeed: 20)
        #expect(isClose(r.ax, 0) && isClose(r.ay, 0) && isClose(r.az, 0))
        #expect(c.speed == 20)
        let blind = SensorCar()
        blind.step(dt, reading: rest, gpsSpeed: nil)
        #expect(blind.speed == nil)
    }

    @Test func `a mount measured while moving is flagged`() {
        let c = SensorCar()
        c.beginMount()
        for i in 0..<180 { c.step(dt, reading: shaken(i), gpsSpeed: nil) }
        _ = c.endMount()
        #expect(c.mountNoise > 0.5)
    }

    @Test func `a gentle stop sloshes forwards without spilling`() {
        let c = SensorCar()
        c.beginMount()
        for _ in 0..<60 { c.step(dt, reading: Vec3(0, G, 0), gpsSpeed: 0) }
        _ = c.endMount()
        let w = ShallowWater(random: seeded(6))
        w.setFill(level: w.geometry.level(for: 250))
        var lowest = Double.infinity, atRest = Double.nan
        for i in 0..<(6 * 120) {
            let t = Double(i) * dt
            let braking = t < 3 ? 0.35 * ramp(t, 0.8) * (1 - ramp(max(0, t - 2.2), 0.8)) : 0
            w.step(dt, c.step(dt, reading: Vec3(0, G, braking * G), gpsSpeed: nil))
            if i == 0 { atRest = w.margin }
            lowest = min(lowest, w.margin)
        }
        #expect(lowest < atRest - 0.1)
        #expect(isClose(w.fraction, 1))
    }
}

private func leaning(_ degrees: Double) -> Vec3 { Vec3(0, G * cos(rad(degrees)), G * sin(rad(degrees))) }

/// A phone being handled.
private func shaken(_ i: Int) -> Vec3 { Vec3(0.4 * G * sin(Double(i) / 6), G, 0.3 * G * cos(Double(i) / 9)) }

@Suite struct MountWatching {
    private func mounted() -> SensorCar {
        let c = SensorCar()
        for _ in 0..<240 { c.step(dt, reading: leaning(15), gpsSpeed: 0) }
        #expect(c.watch.wants == .first)
        c.beginMount()
        for _ in 0..<180 { c.step(dt, reading: leaning(15), gpsSpeed: 0) }
        #expect(c.endMount())
        for _ in 0..<180 { c.step(dt, reading: leaning(15), gpsSpeed: 0) }
        #expect(!c.watch.holding && c.hold < 0.05)
        return c
    }

    @Test func `waits for a still phone before the first measurement`() {
        let c = SensorCar()
        for i in 0..<360 {
            let t = Double(i)
            c.step(dt, reading: Vec3(0.6 * G * sin(t / 7), G * cos(rad(15)), G * sin(rad(15)) + 0.4 * G * cos(t / 11)), gpsSpeed: nil)
            #expect(c.watch.wants == nil)
        }
        #expect(c.watch.holding)
        var t = 0.0
        while c.watch.wants == nil, t < 5 { c.step(dt, reading: leaning(15), gpsSpeed: nil); t += dt }
        #expect(c.watch.wants == .first)
        #expect(t > 2 && t < 4)
    }

    @Test func `a phone moved at a stop holds the water, then is measured again`() {
        let c = mounted()
        let w = ShallowWater(random: seeded(7))
        var wanted: MountReason?
        var t = 0.0
        while t < 5, wanted == nil { w.step(dt, c.step(dt, reading: leaning(40), gpsSpeed: 0)); wanted = c.watch.wants; t += dt }
        #expect(wanted == .moved)
        #expect(w.fraction > 0.94)
        #expect(isClose(c.watch.offAngle, 25, 1))
        let kept = w.fraction
        c.beginMount()
        for _ in 0..<180 { w.step(dt, c.step(dt, reading: leaning(40), gpsSpeed: 0)) }
        _ = c.endMount()
        for _ in 0..<180 { w.step(dt, c.step(dt, reading: leaning(40), gpsSpeed: 0)) }
        #expect(c.watch.offAngle < 1 && !c.watch.holding)
        let rest = c.step(dt, reading: leaning(40), gpsSpeed: 0)
        #expect(abs(rest.ax) + abs(rest.ay) + abs(rest.az) < 0.01)
        #expect(isClose(w.fraction, kept, 1e-6))
    }

    @Test func `back from the background in another position keeps the water`() {
        let c = mounted()
        let w = ShallowWater(random: seeded(8))
        c.resumed()
        var wanted: MountReason?
        var t = 0.0
        while t < 4, wanted == nil { w.step(dt, c.step(dt, reading: leaning(50), gpsSpeed: nil)); wanted = c.watch.wants; t += dt }
        #expect(wanted == .resume)
        #expect(w.fraction > 0.995)
        let unmoved = mounted()
        unmoved.resumed()
        for _ in 0..<300 { unmoved.step(dt, reading: leaning(15), gpsSpeed: nil) }
        #expect(!unmoved.watch.holding && unmoved.watch.wants == nil)
    }

    @Test(arguments: [20.0, nil]) func `a long corner at speed is not taken for a moved phone`(gps: Double?) throws {
        let c = mounted()
        let right = try #require(c.frame).right
        var last = Forces()
        var held = false
        for _ in 0..<1200 {
            last = c.step(dt, reading: leaning(15) + right * 0.3 * G, gpsSpeed: gps)
            held = held || c.watch.holding || c.watch.wants != nil
        }
        #expect(!held)
        #expect(isClose(last.ax, 0.3, 0.01))
    }

    @Test func `a noisy mount is measured again, or trusted once driving`() {
        let c = SensorCar()
        c.beginMount()
        for i in 0..<180 { c.step(dt, reading: shaken(i), gpsSpeed: nil) }
        _ = c.endMount()
        for _ in 0..<300 { c.step(dt, reading: Vec3(0, G, 0), gpsSpeed: 0) }
        #expect(c.watch.holding)
        #expect(c.watch.wants == .noisy)
        for i in 0..<660 { c.step(dt, reading: Vec3(0, G, 0.05 * G * sin(Double(i) / 5)), gpsSpeed: 15) }
        #expect(!c.watch.holding)
    }
}

@Suite struct Drives {
    @Test func `stats start above 10 km/h, record peaks, end after a minute stopped`() throws {
        var d = DriveStats()
        #expect(d.step(0.1, speed: 2, Forces(), counting: true, sloshing: false) == nil)
        var ended: DriveSummary?
        var i = 0
        while i < 6000, ended == nil {
            let t = Double(i) * 0.1
            let f = if t > 100, t < 102 { Forces(ax: 0.25) } else if t > 298, t < 300 { Forces(ay: -0.42) } else { Forces() }
            if t > 200, t < 202 { d.spill(ml: 3) }
            ended = d.step(0.1, speed: t < 300 ? 15 : 0, f, counting: true, sloshing: t > 100 && t < 104)
            i += 1
        }
        let e = try #require(ended)
        #expect(isClose(e.km, 4.5, 0.01))
        #expect(isClose(e.seconds, 300, 0.2))
        #expect(isClose(e.brake, 0.42))
        #expect(isClose(e.side, 0.25))
        #expect(isClose(e.sloshing, 4, 0.2))
        #expect("\(e)".hasPrefix("4.5 km in 5 min"))
    }

    @Test func `the recorder keeps a drive and its log, and deletes both`() throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let r = DriveRecorder(folder: folder)
        r.add(.info, "before the drive")
        var s = DriveSummary()
        r.begin(s, fillMl: 200)
        r.add(.event, "in the drive")
        r.saveNow(s)
        #expect(r.list().first?.finished == false)
        s.km = 12.5
        r.add(.warn, "near the end")
        r.finish(s)
        r.add(.info, "after the drive")
        let saved = try #require(r.list().first)
        #expect(saved.finished && saved.summary.km == 12.5 && saved.fillMl == 200)
        let lines = r.log(of: saved.id).split(separator: "\n")
        #expect(lines.count == 3)
        #expect(lines.first?.hasSuffix("before the drive") == true && lines.last?.hasSuffix("near the end") == true)
        r.delete(saved.id)
        #expect(r.list().isEmpty && r.log(of: saved.id).isEmpty)
    }
}

@Suite struct Controlling {
    @Test func `slider drags snap onto the 50 ml marks, the ends stay reachable`() {
        for m in Fill.marks {
            for d in [-10, -5, 0, 5, 10] where m + d < 310 { #expect(Fill.snapped(Double(m + d)) == m) }
        }
        for v in [50, 55, 60, 85, 115, 135, 165, 235, 265, 285] { #expect(Fill.snapped(Double(v)) == v) }
        for (from, to) in [(310.0, 310), (305, 300), (312, 310), (20, 50), (102.4, 100), (82.6, 85)] { #expect(Fill.snapped(from) == to) }
    }

    @Test func `speed chime rings at the limit, repeats, stops only below the clear speed`() {
        var w = SpeedWarning()
        let frame = 1.0 / 60
        func rings(_ kmh: Int?, _ seconds: Double) -> Int { (0..<Int((seconds / frame).rounded())).count { _ in w.step(kmh: kmh, frame) } }
        #expect(rings(SpeedWarning.limit - 1, 5) == 0)
        let atLimit = w.step(kmh: SpeedWarning.limit, frame)
        #expect(atLimit)
        #expect((4...5).contains(rings(120, 6)))
        #expect(rings(SpeedWarning.clear, 3) >= 2 && w.over)
        #expect(rings(SpeedWarning.clear - 1, 3) == 0 && !w.over)
        #expect(rings(nil, 1) == 0)
    }

    @Test func `the chime is two notes, never clipped, about 0.8 s`() {
        let samples = Chime.samples()
        #expect((30_000...40_000).contains(samples.count))
        let peak = samples.map { abs(Int($0)) }.max() ?? 0
        #expect((8_000...20_000).contains(peak))
    }

    @Test func `every frame moves the water the same amount`() {
        for (frame, steps) in [(1.0 / 120, 1.0), (1.0 / 60, 2), (0.00834, 1), (0.0166, 2), (1.0 / 30, 4)] {
            #expect(isClose(Engine.wholeSteps(frame), steps / 120, 1e-9))
        }
        // In between, time still adds up
        #expect(isClose(Engine.wholeSteps(0.0125), 0.0125))
    }
}
