import Foundation
import QuartzCore
import Testing
@testable import Mizu

@Suite struct Rendering {
    /// Every part of a frame, in both looks, is made of points that are really there.
    @Test(arguments: [true, false], [true, false]) func `a frame is whole`(clear: Bool, scenery: Bool) throws {
        let renderer = try #require(SceneRenderer())
        let (car, water, particles) = roughDrive()
        let look = SceneRenderer.Look(night: !clear, scenery: scenery, clear: clear)
        renderer.prepare(look, cup: water.geometry)
        let m = renderer.build(look, car: car, water: water, particles: particles)
        #expect(m.mesh.vertices.allSatisfy { $0.position.x.isFinite && $0.position.y.isFinite })
        #expect(m.surface.count == 18 * 96 * 6)
        #expect(m.body.isEmpty == !clear)
        #expect(m.scenery.isEmpty == !scenery)
        #expect(!m.onWater.isEmpty)
        #expect(m.vignette.upperBound == m.mesh.count)
        let art = try #require(renderer.art)
        for part in [art.back, art.cup, art.front] {
            #expect(part.vertices.allSatisfy { $0.position.x.isFinite && $0.position.y.isFinite })
        }
    }

    @Test func `taps land on the cup, not beside it`() throws {
        let renderer = try #require(SceneRenderer())
        renderer.prepare(SceneRenderer.Look(), cup: ShallowWater().geometry)
        #expect(renderer.isOnCup(CGPoint(x: 196, y: 450)))
        #expect(renderer.isOnCup(CGPoint(x: 196, y: 330)))
        #expect(!renderer.isOnCup(CGPoint(x: 40, y: 450)))
        #expect(!renderer.isOnCup(CGPoint(x: 196, y: 200)))
    }

    /// What the processor does for one frame, in the worst case (a rough drive, drops in the air).
    /// A 120 Hz frame has 8.3 ms; this runs on the build Mac, so the limit is only a safety net.
    @Test func `a frame takes a small part of its time`() throws {
        let renderer = try #require(SceneRenderer())
        let (car, water, particles) = roughDrive()
        let look = SceneRenderer.Look(clear: true)
        renderer.prepare(look, cup: water.geometry)
        let frames = 600
        let t0 = CACurrentMediaTime()
        for i in 0..<frames {
            let f = Forces(ax: 0.3 * sin(Double(i) / 20), ay: 0.2 * cos(Double(i) / 31))
            for _ in 0..<2 {
                particles.spawn(water.step(Engine.step, f), water: water, dt: Engine.step)
                particles.step(Engine.step, f, water: water)
            }
        }
        let t1 = CACurrentMediaTime()
        var corners = 0
        for _ in 0..<frames { corners = max(corners, renderer.build(look, car: car, water: water, particles: particles).mesh.count) }
        let t2 = CACurrentMediaTime()
        let physics = (t1 - t0) / Double(frames) * 1000, geometry = (t2 - t1) / Double(frames) * 1000
        print(String(format: "FRAME COST physics %.3f ms (two steps), geometry %.3f ms, %d corners", physics, geometry, corners))
        #expect(physics + geometry < 8)
    }

    private func roughDrive() -> (SensorCar, ShallowWater, Particles) {
        let car = SensorCar(), water = ShallowWater(random: { 0.4 }), particles = Particles(random: { 0.6 })
        let rest = Vec3(0, gravityMS, 0)
        car.beginMount()
        for _ in 0..<60 { car.step(Engine.step, reading: rest, gpsSpeed: 0) }
        _ = car.endMount()
        for i in 0..<240 {
            let f = car.step(Engine.step, reading: rest + Vec3(2.5, 0, i < 160 ? 0 : 9), gpsSpeed: 15)
            particles.spawn(water.step(Engine.step, f), water: water, dt: Engine.step)
            particles.step(Engine.step, f, water: water)
        }
        return (car, water, particles)
    }
}
