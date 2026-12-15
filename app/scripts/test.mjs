// Headless tests for Mizu's simulation code. No extra dependencies: Vite's own
// module loader runs the TypeScript directly in Node.
//   npm test            run everything
//   npm test -- water   only tests whose name contains "water"
import { createServer } from 'vite'

const filter = process.argv.slice(2).join(' ').toLowerCase()
const server = await createServer({ server: { middlewareMode: true }, appType: 'custom', logLevel: 'error' })
const load = (p) => server.ssrLoadModule(p)

const tests = []
const test = (name, fn) => tests.push({ name, fn })
const ok = (cond, msg) => {
  if (!cond) throw new Error(msg)
}
const near = (a, b, tol, msg) => ok(Math.abs(a - b) <= tol, `${msg}: got ${a.toFixed(4)}, want ${b} ± ${tol}`)

const { ShallowWater } = await load('/src/sim/shallowWater.ts')
const { SpringSurfaceWater } = await load('/src/sim/springSurface.ts')
const { Vehicle } = await load('/src/vehicle/vehicle.ts')
const { Particles, Z_CONSOLE } = await load('/src/sim/particles.ts')
const { Calibration } = await load('/src/sim/calibration.ts')
const { frameFromGravity, toForces, MotionSensor, G } = await load('/src/input/motion.ts')
const { SensorCar } = await load('/src/vehicle/sensorCar.ts')
const { DriveStats, driveText } = await load('/src/vehicle/driveStats.ts')
const { snapFill, FILL_MARKS } = await load('/src/ui/fill.ts')
const { SpeedWarning, SPEED_LIMIT, SPEED_CLEAR, CHIME_EVERY } = await load('/src/ui/chime.ts')

const DT = 1 / 120
/** Smooth 0→1 over T seconds, like a real car's lag, so tests don't hit the water with a step. */
const ramp = (t, T = 1) => (t >= T ? 1 : 0.5 - 0.5 * Math.cos((Math.PI * t) / T))
const ZERO = { ax: 0, ay: 0, az: 0 }
const IDLE = { throttle: 0, brake: 0, steer: 0 }
const MODELS = { v1: SpringSurfaceWater, v2: ShallowWater }

/** Sum of displacement over the cup's own cells (v2 only). */
const etaSum = (w) => {
  let s = 0
  for (const i of w.inner) s += w.eta[i]
  return s
}
/** Mode-1 content: first moment of the surface along u. */
const dipole = (w) => {
  let s = 0
  for (const i of w.inner) s += w.eta[i] * w.cu[i]
  return s / w.inner.length
}
const finite = (w) => {
  for (let k = 0; k <= 16; k++) {
    const a = (k / 16) * Math.PI * 2
    for (const r of [0, 0.5, 0.97, 1.05]) if (!Number.isFinite(w.height(r * Math.cos(a), r * Math.sin(a)))) return false
  }
  return Number.isFinite(w.level) && Number.isFinite(w.margin)
}
function drive(script, seconds, M = ShallowWater) {
  const v = new Vehicle(), w = new M(), p = new Particles()
  let spills = 0, minMargin = Infinity
  for (let i = 0; i < seconds / DT; i++) {
    const f = v.step(DT, script(i * DT, v))
    const e = w.step(DT, f)
    if (e.length) spills++
    p.spawn(e, w, DT)
    p.step(DT, f, w)
    minMargin = Math.min(minMargin, w.margin)
  }
  return { v, w, p, spills, minMargin, lost: 1 - w.fraction() }
}

// ---------------------------------------------------------------- water, both models
for (const [id, M] of Object.entries(MODELS)) {
  test(`water ${id}: at rest stays flat and full`, () => {
    const w = new M()
    for (let i = 0; i < 600; i++) w.step(DT, ZERO)
    near(w.height(0.5, 0.5), 0, 1e-3, 'surface')
    near(w.fraction(), 1, 1e-9, 'fraction')
    ok(w.margin > 1.4, `margin ${w.margin}`)
  })
  test(`water ${id}: steady corner tilts to −a/g`, () => {
    const w = new M()
    let r = 0, l = 0, n = 0
    for (let i = 0; i < 1800; i++) {
      w.step(DT, { ax: 0.3 * ramp(i * DT, 1.5), ay: 0, az: 0 })
      if (i >= 1200) (r += w.height(0.95, 0)), (l += w.height(-0.95, 0)), n++
    }
    const R = w.radiusAt(w.level)
    near(r / n, -0.3 * R * 0.95, 0.12, 'right wall')
    near(l / n, 0.3 * R * 0.95, 0.12, 'left wall')
  })
  test(`water ${id}: braking piles water at the front`, () => {
    const w = new M()
    for (let i = 0; i < 600; i++) w.step(DT, { ax: 0, ay: -0.3, az: 0 })
    ok(w.height(0, 0.95) > 0.8, `front ${w.height(0, 0.95)}`)
    ok(w.height(0, -0.95) < -0.8, `back ${w.height(0, -0.95)}`)
  })
  test(`water ${id}: stays finite under violent input`, () => {
    const w = new M()
    for (let i = 0; i < 2400; i++) {
      const t = i * DT
      w.step(DT, { ax: Math.sin(t * 21.5) * 0.9, ay: Math.cos(t * 7) * 0.7, az: i % 300 < 40 ? -0.97 : i % 300 < 60 ? 1.3 : 0 })
      if (i % 50 === 0) ok(finite(w), `non-finite at step ${i}`)
    }
    ok(w.level >= 1.2 - 1e-9, 'level floor')
    ok(w.fraction() <= 1 + 1e-9, 'fraction above 1')
  })
  test(`water ${id}: reset restores a full calm cup`, () => {
    const w = new M()
    for (let i = 0; i < 400; i++) w.step(DT, { ax: 0.9, ay: -0.6, az: -0.5 })
    w.reset()
    near(w.fraction(), 1, 1e-9, 'fraction')
    near(w.height(0.9, 0), 0, 1e-9, 'surface')
  })
  test(`water ${id}: settle calms but keeps volume`, () => {
    const w = new M()
    for (let i = 0; i < 600; i++) w.step(DT, { ax: Math.sin(i / 6) * 0.9, ay: 0.5, az: 0 })
    const f = w.fraction()
    w.settle()
    near(w.height(0.9, 0.2), 0, 1e-9, 'surface')
    near(w.fraction(), f, 1e-12, 'fraction')
  })
}

// ---------------------------------------------------------------- water, v2 physics
test('water v2: mass is conserved while nothing spills', () => {
  const w = new ShallowWater()
  for (let i = 0; i < 1800; i++) {
    const k = ramp(i * DT)
    w.step(DT, { ax: Math.sin(i / 15) * 0.15 * k, ay: Math.cos(i / 23) * 0.12 * k, az: Math.sin(i / 4) * 0.05 * k })
    ok(w.margin > 0, `spilled at step ${i}`)
  }
  near(etaSum(w), 0, 1e-3, 'sum of eta')
  near(w.level, w.fullLevel, 1e-9, 'level')
})
test('water v2: first slosh mode rings at the deep-water frequency', () => {
  const w = new ShallowWater()
  for (let i = 0; i < 240; i++) w.step(DT, { ax: 0.05, ay: 0, az: 0 })
  const ys = []
  for (let i = 0; i < 600; i++) {
    w.step(DT, ZERO)
    ys.push(dipole(w))
  }
  const up = []
  for (let i = 1; i < ys.length; i++) if (ys[i - 1] < 0 && ys[i] >= 0) up.push(i)
  const hz = (up.length - 1) / ((up.at(-1) - up[0]) * DT)
  const R = w.radiusAt(w.level), k = 1.841 / R
  const want = Math.sqrt(981 * k * Math.tanh(k * w.level)) / (2 * Math.PI)
  near(hz, want, 0.08, 'Hz')
})
test('water v2: damping ratio is real-water small (0.006–0.02)', () => {
  const w = new ShallowWater()
  for (let i = 0; i < 240; i++) w.step(DT, { ax: 0.05, ay: 0, az: 0 })
  const ys = []
  for (let i = 0; i < 1200; i++) {
    w.step(DT, ZERO)
    ys.push(dipole(w))
  }
  const pk = []
  for (let i = 1; i < ys.length - 1; i++) if (ys[i] > ys[i - 1] && ys[i] >= ys[i + 1] && ys[i] > 0) pk.push(ys[i])
  const n = 10
  const zeta = Math.log(pk[0] / pk[n]) / n / (2 * Math.PI)
  ok(zeta > 0.006 && zeta < 0.02, `zeta ${zeta.toFixed(4)}`)
})
test('water v2: spilled volume equals the level drop', () => {
  const w = new ShallowWater()
  const v0 = w.fraction()
  for (let i = 0; i < 1200; i++) w.step(DT, { ax: Math.sin(i * DT * 21.5) * 0.8, ay: 0, az: 0 })
  ok(w.fraction() < v0 - 0.01, 'expected some spill')
  near(etaSum(w), 0, 1e-2, 'eta mean stays zero after spills')
})
test('water v2: spill events only while over the rim, never silent loss', () => {
  const w = new ShallowWater()
  for (let i = 0; i < 2400; i++) {
    const before = w.level
    const k = ramp(i * DT, 0.5)
    const e = w.step(DT, { ax: Math.sin(i * DT * 21.5) * 0.6 * k, ay: Math.sin(i * DT * 9) * 0.5 * k, az: 0 })
    if (w.level < before - 1e-12) ok(e.length > 0, `level fell ${(before - w.level).toExponential(2)} cm at step ${i} with no spill event`)
    if (e.length) ok(w.margin < 0, `spill reported with margin ${w.margin.toFixed(3)} at step ${i}`)
  }
})
test('water v2: surface never stands far above the rim', () => {
  const w = new ShallowWater()
  let maxZ = 0
  for (let i = 0; i < 2400; i++) {
    const t = i * DT
    w.step(DT, { ax: Math.sin(t * 21.5) * 0.9, ay: Math.cos(t * 7) * 0.7, az: i % 300 < 40 ? -0.97 : 0 })
    for (let k = 0; k < 24; k++) {
      const a = (k / 24) * Math.PI * 2
      maxZ = Math.max(maxZ, w.level + w.height(0.97 * Math.cos(a), 0.97 * Math.sin(a)))
    }
  }
  ok(maxZ < w.geometry.height + 0.6, `max surface ${maxZ.toFixed(2)} cm`)
})
test('water v2: water does not pass through the cup floor', () => {
  const w = new ShallowWater()
  let minZ = Infinity
  for (let i = 0; i < 2400; i++) {
    const t = i * DT
    w.step(DT, { ax: Math.sign(Math.sin(t * 3)) * 0.9, ay: 0, az: 0 })
    for (const u of [-0.97, 0, 0.97]) minZ = Math.min(minZ, w.level + w.height(u, 0))
  }
  ok(minZ >= -1e-6, `min surface ${minZ.toFixed(3)} cm`)
})
test('water v2: floor clamp never creates water', () => {
  const w = new ShallowWater()
  let maxFrac = 0
  for (let i = 0; i < 3600; i++) {
    const t = i * DT
    w.step(DT, { ax: Math.sign(Math.sin(t * 2)) * 1.2, ay: Math.sign(Math.cos(t * 2.7)) * 1.0, az: -0.9 })
    if (i > 10) maxFrac = Math.max(maxFrac, w.fraction())
    ok(w.fraction() <= maxFrac + 1e-9 || i <= 10, `fraction rose at step ${i}`)
  }
})
test('water v2: spill events point the way the water was thrown', () => {
  const w = new ShallowWater()
  const angles = []
  for (let i = 0; i < 240; i++) {
    const e = w.step(DT, { ax: 0, ay: i < 120 ? -0.75 : 0, az: 0 })
    for (const s of e) angles.push(s.angle)
  }
  ok(angles.length > 0, 'expected a spill')
  // Braking throws water forwards: +w, angle ≈ π/2
  const front = angles.filter((a) => Math.sin(a) > 0.5).length
  ok(front / angles.length > 0.8, `only ${front}/${angles.length} spills at the front`)
})

// ---------------------------------------------------------------- driving scenarios
test('drive: gentle driving never spills', () => {
  const r = drive((t) => ({ throttle: t < 3 ? 0.4 : 0, brake: t > 5 && t < 8 ? 0.35 : 0, steer: Math.sin(t / 1.5) * 0.4 }), 10)
  ok(r.spills === 0, `${r.spills} spill steps`)
})
test('drive: emergency stop from 60 km/h spills a little', () => {
  const r = drive((t) => ({ throttle: 0, brake: t < 6 ? 1 : 0, steer: 0 }), 8)
  ok(r.spills > 0, 'a hard stop should slop over the front')
  ok(r.lost < 0.05, `lost ${(r.lost * 100).toFixed(2)}%`)
})
test('drive: water + particles stay finite over two minutes of chaos', () => {
  const r = drive((t, v) => {
    if (Math.floor(t * 3) % 7 === 0 && Math.random() < 0.02) v.crest()
    if (Math.floor(t * 3) % 11 === 0 && Math.random() < 0.02) v.dip()
    return { throttle: Math.max(0, Math.sin(t * 0.7)), brake: Math.max(0, -Math.sin(t * 0.7)), steer: Math.sin(t * 1.9) }
  }, 120)
  ok(finite(r.w), 'water not finite')
  ok(r.p.drops.length <= 500, `${r.p.drops.length} drops`)
  for (const d of r.p.drops) ok([d.x, d.y, d.z, d.vx, d.vy, d.vz].every(Number.isFinite), 'drop not finite')
})

test('drive: the water-cup technique works (easing off before the stop sloshes far less)', () => {
  // Stop from 60 km/h. Abrupt: steady brake until stopped. Feathered: ease off as speed falls.
  const run = (feather) => {
    const v = new Vehicle(), w = new ShallowWater()
    v.speed = 60 / 3.6
    let stopped = false, after = 0
    for (let i = 0; i < 16 / DT; i++) {
      const brake = feather ? Math.min(0.6, Math.max(0.08, v.speed / 8)) : 0.6
      w.step(DT, v.step(DT, { throttle: 0, brake: v.speed > 0 ? brake : 0, steer: 0 }))
      if (v.speed === 0) stopped = true
      if (stopped) after = Math.max(after, Math.abs(w.height(0, 0.95)))
    }
    ok(stopped, 'car never stopped')
    return after
  }
  const abrupt = run(false), feathered = run(true)
  ok(feathered < abrupt / 4, `feathered ${feathered.toFixed(2)} cm vs abrupt ${abrupt.toFixed(2)} cm`)
})
for (const [id, M] of Object.entries(MODELS))
  test(`water ${id}: water only leaves on steps that report a spill`, () => {
    const w = new M()
    let spilled = false
    for (let i = 0; i < 1800; i++) {
      const before = w.level
      const k = ramp(i * DT, 0.5)
      const e = w.step(DT, { ax: Math.sin(i * DT * 21.5) * 0.6 * k, ay: Math.sin(i * DT * 9) * 0.5 * k, az: 0 })
      if (e.length) spilled = true
      if (w.level < before - 1e-12) ok(e.length > 0, `level fell at step ${i} with no spill event`)
    }
    ok(spilled, 'expected this input to spill')
  })

for (const [id, M] of Object.entries(MODELS))
  test(`water ${id}: 5 minutes of random driving stays finite, bounded and settles`, () => {
    let seed = 7
    const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647
    const v = new Vehicle(), w = new M(), p = new Particles()
    const input = { throttle: 0, brake: 0, steer: 0 }
    for (let i = 0; i < 5 * 60 * 120; i++) {
      if (i % 90 === 0) {
        input.throttle = rnd() < 0.5 ? rnd() : 0
        input.brake = input.throttle ? 0 : rnd() < 0.4 ? rnd() : 0
        input.steer = rnd() < 0.5 ? rnd() * 2 - 1 : 0
        if (rnd() < 0.03) v.crest()
        else if (rnd() < 0.03) v.dip()
      }
      const f = v.step(DT, input)
      const e = w.step(DT, f)
      p.spawn(e, w, DT)
      p.step(DT, f, w)
      ok(Number.isFinite(w.level) && Number.isFinite(w.margin), `non-finite state at step ${i}`)
      ok(p.drops.length <= 500, 'drop cap exceeded')
    }
    ok(w.level > 1.2 && w.level <= 7.45 + 1e-9, `level ${w.level}`)
    // Park: the surface must come back to rest and the drops must clear
    for (let i = 0; i < 60 * 120; i++) {
      const f = v.step(DT, { throttle: 0, brake: 1, steer: 0 })
      w.step(DT, f)
      p.step(DT, f, w)
    }
    let rest = 0
    for (let k = 0; k < 64; k++) {
      const a = (k / 64) * Math.PI * 2
      rest = Math.max(rest, Math.abs(w.height(Math.cos(a) * 0.9, Math.sin(a) * 0.9)))
    }
    ok(rest < 0.02, `still moving ${rest.toFixed(3)} cm after 60 s parked`)
    ok(p.drops.length === 0, `${p.drops.length} drops left`)
  })

// ---------------------------------------------------------------- vehicle
test('vehicle: speed stays within 0..180 km/h', () => {
  const v = new Vehicle()
  let lo = Infinity, hi = -Infinity
  for (let i = 0; i < 120 / DT; i++) {
    v.step(DT, { throttle: i < 60 / DT ? 1 : 0, brake: i >= 60 / DT ? 1 : 0, steer: 0 })
    lo = Math.min(lo, v.speed)
    hi = Math.max(hi, v.speed)
  }
  ok(lo >= 0 && hi <= 50.0001, `speed range ${lo}..${hi}`)
  near(v.speed, 0, 1e-9, 'stopped')
})
test('vehicle: stopped car feels no braking force', () => {
  const v = new Vehicle()
  let f
  for (let i = 0; i < 12 / DT; i++) f = v.step(DT, { throttle: 0, brake: 1, steer: 0 })
  near(v.speed, 0, 1e-9, 'speed')
  near(f.ay, 0, 0.02, 'ay while parked')
})
test('vehicle: no steering force when stopped', () => {
  const v = new Vehicle()
  v.speed = 0
  let f
  for (let i = 0; i < 240; i++) f = v.step(DT, { throttle: 0, brake: 0, steer: 1 })
  near(f.ax, 0, 1e-4, "ax")
})
test('vehicle: crest goes light then heavy, dip the other way', () => {
  for (const [name, sign] of [['crest', 1], ['dip', -1]]) {
    const v = new Vehicle()
    v.speed = 0 // no road noise or bumps
    v[name]()
    const az = []
    for (let i = 0; i < 120; i++) az.push(v.step(DT, IDLE).az)
    const first = az.slice(0, 20).reduce((a, b) => a + b) * sign
    ok(first > 0, `${name}: first lobe sign`)
    ok(Math.min(...az) > -0.97 && Math.max(...az) < 1.5, `${name}: az range`)
  }
})
test('vehicle: reset returns to the start state', () => {
  const v = new Vehicle()
  for (let i = 0; i < 600; i++) v.step(DT, { throttle: 1, brake: 0, steer: 1 })
  v.crest()
  v.reset()
  near(v.speed, 17, 1e-9, 'speed')
  const f = v.step(DT, IDLE)
  ok(Math.abs(f.ax) < 1e-9 && Math.abs(f.ay) < 0.01, 'forces after reset')
})

// ---------------------------------------------------------------- particles
test('particles: no drops without spills, all drops eventually leave', () => {
  const w = new ShallowWater(), p = new Particles()
  p.spawn([], w, DT)
  ok(p.drops.length === 0, 'spawned from nothing')
  p.spawn([{ angle: Math.PI / 2, amount: 0.4 }], w, 0.1)
  ok(p.drops.length > 0, 'expected drops')
  for (let i = 0; i < 8 / DT; i++) p.step(DT, ZERO, w)
  ok(p.drops.length === 0, `${p.drops.length} drops left after 8 s`)
})
test('particles: a drop falling back into the cup does not stick to the outside wall', () => {
  const w = new ShallowWater(), p = new Particles()
  // A drop straight above the middle of the cup, falling
  p.drops.push({ x: 0, y: 0, z: w.geometry.height + 2, vx: 0, vy: 0, vz: 0, size: 0.2, mode: 0, life: 1 })
  for (let i = 0; i < 120; i++) {
    p.step(DT, ZERO, w)
    ok(p.drops.every((d) => d.mode !== 1), `step ${i}: drop became a runner on the outside wall`)
  }
  ok(p.drops.length === 0, 'the drop should rejoin the water')
})
test('particles: splats land on the console, outside the holder', () => {
  const w = new ShallowWater(), p = new Particles()
  p.spawn([{ angle: 0, amount: 0.6 }], w, 0.2)
  for (let i = 0; i < 240; i++) p.step(DT, ZERO, w)
  for (const d of p.drops.filter((d) => d.mode === 2)) {
    near(d.z, Z_CONSOLE, 1e-9, 'splat height')
    ok(Math.hypot(d.x, d.y) > w.radiusAt(Z_CONSOLE), 'splat inside the holder')
  }
})

// ---------------------------------------------------------------- calibration
test('calibration: averages the resting force and removes it', () => {
  const c = new Calibration(1)
  const phases = []
  c.onPhase((ph) => phases.push(ph))
  c.start()
  for (let i = 0; i < 4 / DT; i++) c.apply({ ax: 0.1, ay: -0.05, az: 0.02 }, DT)
  const f = c.apply({ ax: 0.1, ay: -0.05, az: 0.02 }, DT)
  near(f.ax, 0, 1e-4, "ax")
  near(f.ay, 0, 1e-4, "ay")
  ok(phases.join() === 'sampling,done,idle', phases.join())
})

test('calibration: the new offset blends in instead of jumping', () => {
  const c = new Calibration(1)
  c.start()
  const raw = { ax: 0.3, ay: 0, az: 0 }
  let prev = c.apply(raw, DT).ax, maxJump = 0
  for (let i = 0; i < 3 / DT; i++) {
    const f = c.apply(raw, DT).ax
    maxJump = Math.max(maxJump, Math.abs(f - prev))
    prev = f
  }
  ok(maxJump < 0.01, `felt force jumped ${maxJump.toFixed(3)} g in one step`)
  near(prev, 0, 1e-3, 'settled')
})
test('calibration: blending in does not spill a full cup', () => {
  const c = new Calibration(1), w = new ShallowWater()
  let spills = 0
  // Calibrate while the car "rests" with a 0.35 g tilt, after the water has settled to it
  for (let i = 0; i < 6 / DT; i++) w.step(DT, c.apply({ ax: 0.35 * ramp(i * DT, 1.5), ay: 0, az: 0 }, DT))
  c.start()
  for (let i = 0; i < 6 / DT; i++) if (w.step(DT, c.apply({ ax: 0.35, ay: 0, az: 0 }, DT)).length) spills++
  ok(spills === 0, `${spills} spill steps`)
})

// ---------------------------------------------------------------- performance
test('perf: v2 water step stays under 0.5 ms', () => {
  const w = new ShallowWater()
  for (let i = 0; i < 240; i++) w.step(DT, { ax: 0.3, ay: 0.2, az: 0 })
  const t = performance.now()
  for (let i = 0; i < 1200; i++) w.step(DT, { ax: Math.sin(i / 30) * 0.4, ay: 0.2, az: 0 })
  const ms = (performance.now() - t) / 1200
  console.log(`      v2 step ${ms.toFixed(3)} ms`)
  ok(ms < 0.5, `${ms.toFixed(3)} ms`)
})

// ---------------------------------------------------------------- real sensors
// Phone axes: x right of the screen, y towards its top, z out of the screen.
const v3 = (x, y, z) => ({ x, y, z })
const rot = (deg) => (Math.PI * deg) / 180

test('sensors: upright mount, screen to the driver: rest reads zero', () => {
  const f = frameFromGravity(v3(0, G, 0))
  const r = toForces(v3(0, G, 0), f)
  near(r.ax, 0, 1e-9, 'ax'); near(r.ay, 0, 1e-9, 'ay'); near(r.az, 0, 1e-9, 'az')
  near(f.forward.z, -1, 1e-9, 'forward is out of the back of the phone')
  near(f.right.x, 1, 1e-9, 'right is the screen\'s right')
})

test('sensors: upright mount: braking, a right-hand corner and a bump', () => {
  const f = frameFromGravity(v3(0, G, 0))
  // Braking at 0.4 g: the felt force points towards the driver, out of the screen (+z)
  near(toForces(v3(0, G, 0.4 * G), f).ay, -0.4, 1e-9, 'braking ay')
  // Right-hand corner at 0.3 g: the car accelerates to the right, felt along +x
  near(toForces(v3(0.3 * G, G, 0), f).ax, 0.3, 1e-9, 'corner ax')
  // A bump pushing up at 0.5 g
  near(toForces(v3(0, 1.5 * G, 0), f).az, 0.5, 1e-9, 'bump az')
})

test('sensors: a mount tilted back 25° still reads level at rest and true forces in motion', () => {
  const a = rot(25)
  // Tilted back: the screen faces up a little, so gravity's reaction has some +z
  const rest = v3(0, G * Math.cos(a), G * Math.sin(a))
  const f = frameFromGravity(rest)
  const r = toForces(rest, f)
  near(r.ax, 0, 1e-9, 'ax'); near(r.ay, 0, 1e-9, 'ay'); near(r.az, 0, 1e-9, 'az')
  // Accelerating at 0.3 g: the felt force points towards the front of the car (level, −z tilted)
  const fwd = f.forward
  const s = v3(rest.x + 0.3 * G * fwd.x, rest.y + 0.3 * G * fwd.y, rest.z + 0.3 * G * fwd.z)
  near(toForces(s, f).ay, 0.3, 1e-9, 'ay')
  near(fwd.y * rest.y + fwd.z * rest.z, 0, 1e-9, 'forward is level')
})

test('sensors: a phone lying flat takes its top as forward', () => {
  const f = frameFromGravity(v3(0, 0, G))
  near(f.forward.y, 1, 1e-9, 'forward is the top of the phone')
  near(f.right.x, 1, 1e-9, 'right is the screen\'s right')
  near(toForces(v3(0, 0.25 * G, G), f).ay, 0.25, 1e-9, 'accelerating')
})

test('sensors: the low-pass keeps a corner and drops buzz near the slosh frequency', () => {
  const m = new MotionSensor()
  // 60 Hz readings: a steady 0.3 g corner plus a 30 Hz buzz of ±0.2 g
  let worst = 0
  for (let i = 0; i < 600; i++) {
    const t = i / 60
    // plus a 3.4 Hz hand shake of ±0.05 g, right at the water's own ring
    m.feed(v3(0.3 * G + 0.2 * G * Math.sin(2 * Math.PI * 30 * t + 0.3) + 0.05 * G * Math.sin(2 * Math.PI * 3.4 * t), G, 0), t)
    if (t > 1) worst = Math.max(worst, Math.abs(m.value.x / G - 0.3))
  }
  ok(worst < 0.016, `shake left after the filter ${worst.toFixed(4)} g, want < 0.016 (a third of 0.05)`)
  near(m.rate, 60, 1, 'measured rate')
})

test('sensors: SensorCar measures the mount, then follows the car', () => {
  const c = new SensorCar()
  const rest = v3(0, G * Math.cos(rot(15)), G * Math.sin(rot(15)))
  // No frame yet: no forces
  near(c.step(DT, rest, null).ax, 0, 1e-12, 'before calibration')
  c.beginMount()
  for (let i = 0; i < 180; i++) c.step(DT, rest, null)
  ok(c.endMount(), 'mount measured')
  ok(c.mountNoise < 0.01, `noise ${c.mountNoise}`)
  const r = c.step(DT, rest, 20)
  near(r.ax, 0, 1e-9, 'rest ax'); near(r.ay, 0, 1e-9, 'rest ay'); near(r.az, 0, 1e-9, 'rest az')
  near(c.speed, 20, 1e-9, 'first GPS speed is taken as is')
  const noGps = new SensorCar()
  noGps.step(DT, rest, null)
  ok(Number.isNaN(noGps.speed), 'no GPS: speed unknown')
})

test('sensors: SensorCar flags a mount measured while moving', () => {
  const c = new SensorCar()
  c.beginMount()
  for (let i = 0; i < 180; i++) c.step(DT, v3(0.4 * G * Math.sin(i / 6), G, 0.3 * G * Math.cos(i / 9)), null)
  c.endMount()
  ok(c.mountNoise > 0.5, `noise ${c.mountNoise.toFixed(2)} should flag movement`)
})

test('sensors: a real braking stop through SensorCar sloshes forwards and settles', () => {
  const c = new SensorCar()
  const rest = v3(0, G, 0)
  c.beginMount()
  for (let i = 0; i < 60; i++) c.step(DT, rest, 0)
  c.endMount()
  const w = new ShallowWater()
  let minMargin = Infinity
  // Brake at up to 0.35 g for 3 s, easing in and out like a real stop
  for (let i = 0; i < 6 * 120; i++) {
    const t = i * DT
    const b = t < 3 ? 0.35 * ramp(t, 0.8) * (1 - ramp(Math.max(0, t - 2.2), 0.8)) : 0
    const f = c.step(DT, v3(0, G, b * G), null)
    w.step(DT, f)
    minMargin = Math.min(minMargin, w.margin)
  }
  ok(minMargin < w.margin - 0.1, 'the surface moved')
  near(w.fraction(), 1, 1e-9, 'a gentle stop keeps every drop')
})

// The mount watch. Phone in a mount leaning back by `deg`, at rest (m/s², phone axes)
const leaning = (deg) => v3(0, G * Math.cos(rot(deg)), G * Math.sin(rot(deg)))
function mounted(deg = 15) {
  const c = new SensorCar()
  for (let i = 0; i < 240; i++) c.step(DT, leaning(deg), 0) // still, stopped: asks for the first mount
  ok(c.watch.wants === 'first', `first mount wanted, got ${c.watch.wants}`)
  c.beginMount()
  for (let i = 0; i < 180; i++) c.step(DT, leaning(deg), 0)
  ok(c.endMount(), 'mount measured')
  for (let i = 0; i < 180; i++) c.step(DT, leaning(deg), 0)
  ok(!c.watch.holding && c.hold < 0.05, 'released after the measurement')
  return c
}

test('mount watch: waits for a still phone before the first measurement', () => {
  const c = new SensorCar()
  // Being handled: a 0.6 g wobble for 3 s, GPS unknown
  for (let i = 0; i < 360; i++) {
    c.step(DT, v3(0.6 * G * Math.sin(i / 7), G * Math.cos(rot(15)), G * Math.sin(rot(15)) + 0.4 * G * Math.cos(i / 11)), null)
    ok(c.watch.wants == null, `no measurement while handled (t=${(i * DT).toFixed(2)} s)`)
  }
  ok(c.watch.holding, 'water held while there is no mount')
  let t = 0
  while (c.watch.wants == null && t < 5) { c.step(DT, leaning(15), null); t += DT }
  ok(c.watch.wants === 'first' && t > 2 && t < 4, `measured once still for 2 s (after ${t.toFixed(2)} s)`)
})

test('mount watch: phone moved at a stop holds the water, then measures again', () => {
  const c = mounted(15)
  const w = new ShallowWater()
  let wanted = null, t = 0
  // Knocked back to 40° while the car stands: an old mount reads that as a 0.4 g slope
  for (; t < 5 && !wanted; t += DT) {
    const f = c.step(DT, leaning(40), 0)
    w.step(DT, f)
    wanted = c.watch.wants
  }
  ok(wanted === 'moved', `asked to measure again, got ${wanted} after ${t.toFixed(2)} s`)
  // The knock itself sloshes some out before the hold (a braking stop looks the same for 0.3 s)
  ok(w.fraction() > 0.94, `most water stayed in: ${(w.fraction() * 100).toFixed(1)}%`)
  // Without the watch the old mount would read a 0.42 g slope for as long as the phone sits there
  near(toForces(leaning(40), c.frame).ay, -Math.sin(rot(25)), 0.01, 'old mount: phantom slope')
  const kept = w.fraction()
  near(c.watch.offAngle, 25, 1, 'angle off the mount')
  c.beginMount()
  for (let i = 0; i < 180; i++) w.step(DT, c.step(DT, leaning(40), 0))
  c.endMount()
  for (let i = 0; i < 180; i++) w.step(DT, c.step(DT, leaning(40), 0))
  ok(c.watch.offAngle < 1 && !c.watch.holding, 'new mount fits; water released')
  const rest = c.step(DT, leaning(40), 0)
  ok(Math.hypot(rest.ax, rest.ay, rest.az) < 0.01, 'new mount: the phone at rest reads level again')
  near(w.fraction(), kept, 1e-6, 'nothing more lost while re-measuring')
})

test('mount watch: back from the background in another position (the 196 ml spill)', () => {
  const c = mounted(15)
  const w = new ShallowWater()
  c.resumed()
  let wanted = null
  for (let t = 0; t < 4 && !wanted; t += DT) {
    w.step(DT, c.step(DT, leaning(50), null))
    wanted = c.watch.wants
  }
  ok(wanted === 'resume', `asked to measure again, got ${wanted}`)
  ok(w.fraction() > 0.995, `the water stayed in: ${(w.fraction() * 100).toFixed(2)}%`)
  // Same position as before: released after a second, nothing to measure
  const d = mounted(15)
  d.resumed()
  for (let i = 0; i < 300; i++) d.step(DT, leaning(15), null)
  ok(!d.watch.holding && d.watch.wants == null, 'unmoved phone: released, no measurement')
})

test('mount watch: a long corner at speed is not taken for a moved phone', () => {
  for (const gps of [20, null]) {
    const c = mounted(15)
    const f0 = c.frame
    for (let i = 0; i < 1200; i++) {
      // 0.3 g to the right for 10 s: the reading leans 17° off the mount
      const r = leaning(15)
      const s = c.step(DT, v3(r.x + 0.3 * G * f0.right.x, r.y + 0.3 * G * f0.right.y, r.z + 0.3 * G * f0.right.z), gps)
      ok(!c.watch.holding && c.watch.wants == null, `GPS ${gps}: no hold or measurement in a corner (t=${(i * DT).toFixed(2)})`)
      if (i === 1199) near(s.ax, 0.3, 0.01, 'corner force reaches the water')
    }
  }
})

test('mount watch: a mount measured on the move is measured again, or trusted once driving', () => {
  const c = new SensorCar()
  c.beginMount()
  for (let i = 0; i < 180; i++) c.step(DT, v3(0.4 * G * Math.sin(i / 6), G, 0.3 * G * Math.cos(i / 9)), null)
  c.endMount()
  ok(c.mountNoise > 0.5, 'noisy mount')
  for (let i = 0; i < 300; i++) c.step(DT, v3(0, G, 0), 0)
  ok(c.watch.holding && c.watch.wants === 'noisy', `held, and measured again when still (wants ${c.watch.wants})`)
  for (let i = 0; i < 660; i++) c.step(DT, v3(0, G, 0.05 * G * Math.sin(i / 5)), 15)
  ok(!c.watch.holding, 'trusted after 5 s of driving')
})

test('drive stats: starts above 10 km/h, records peaks, ends after a minute stopped', () => {
  const d = new DriveStats()
  ok(d.step(0.1, 2, ZERO, true, false) == null && !d.active, 'not started at walking pace')
  let ended = null
  for (let i = 0; i < 6000 && !ended; i++) {
    const t = i * 0.1
    const v = t < 300 ? 15 : 0
    const f = t > 100 && t < 102 ? { ax: 0.25, ay: 0, az: 0 } : t > 298 && t < 300 ? { ax: 0, ay: -0.42, az: 0 } : ZERO
    if (t > 200 && t < 202) d.spill(3)
    ended = d.step(0.1, v, f, !(t > 150 && t < 151), t > 100 && t < 104)
    if (t > 150 && t < 151) d.step(0, v, { ax: 0.9, ay: 0.9, az: 0 }, false, false) // held: not counted
  }
  ok(ended, 'drive ended')
  near(ended.km, 4.5, 0.01, 'distance')
  near(ended.seconds, 300, 0.2, 'duration without the final minute')
  near(ended.brake, 0.42, 1e-9, 'peak brake'); near(ended.side, 0.25, 1e-9, 'peak side'); near(ended.accel, 0, 1e-9, 'peak accel')
  near(ended.sloshing, 4, 0.2, 'sloshing time')
  ok(ended.spills > 0 && ended.ml > 0, 'spills counted')
  ok(driveText(ended).startsWith('4.5 km in 5 min'), driveText(ended))
})

test('fill slider: drags snap onto the 50 ml marks, the ends stay reachable', () => {
  for (const m of FILL_MARKS) for (const d of [-10, -5, 0, 5, 10]) if (m + d < 310) ok(snapFill(m + d) === m, `${m + d} → ${snapFill(m + d)}, want ${m}`)
  for (const v of [50, 55, 60, 85, 115, 135, 165, 235, 265, 285]) ok(snapFill(v) === v, `${v} stays, got ${snapFill(v)}`)
  ok(snapFill(310) === 310, '310 reachable')
  ok(snapFill(305) === 300 && snapFill(312) === 310 && snapFill(20) === 50, 'clamped and rounded')
  ok(snapFill(102.4) === 100 && snapFill(82.6) === 85, 'rounds to 5 ml before snapping')
})

test('speed chime: rings at the limit, repeats, stops only below the clear speed', () => {
  const w = new SpeedWarning(), dt = 1 / 60
  const run = (kmh, secs) => { let n = 0; for (let i = 0; i < Math.round(secs / dt); i++) if (w.step(kmh, dt)) n++; return n }
  ok(run(SPEED_LIMIT - 1, 5) === 0, 'quiet under the limit')
  ok(w.step(SPEED_LIMIT, dt) === true, 'rings the moment it reaches the limit')
  const n = run(SPEED_LIMIT + 10, 6)
  ok(n === Math.floor(6 / CHIME_EVERY) || n === Math.floor(6 / CHIME_EVERY) - 1, `repeats every ${CHIME_EVERY} s: ${n} in 6 s`)
  ok(run(SPEED_CLEAR, 3) >= 2 && w.over, 'still warning between the clear speed and the limit')
  ok(run(SPEED_CLEAR - 1, 3) === 0 && !w.over, 'stops below the clear speed')
  ok(run(SPEED_LIMIT - 1, 3) === 0, 'and needs the limit again to restart')
  ok(run(NaN, 1) === 0 && !w.over, 'unknown speed is quiet')
})

// ---------------------------------------------------------------- run
let pass = 0, fail = 0
for (const t of tests) {
  if (filter && !t.name.toLowerCase().includes(filter)) continue
  try {
    await t.fn()
    pass++
    console.log(`  ✓ ${t.name}`)
  } catch (e) {
    fail++
    console.log(`  ✗ ${t.name}\n      ${e.message}`)
  }
}
console.log(`\n${pass} passed, ${fail} failed`)
await server.close()
process.exit(fail ? 1 : 0)
