import type { DriverInput } from '../input/keyboard'
import type { Forces } from '../sim/types'
import type { Car } from './types'

interface Lobe { a: number; d: number; ay?: number }
interface Pulse { t: number; lobes: Lobe[] }

/** Rising over a crest: compression as the road climbs, then the car goes light over the top. */
const CREST: Lobe[] = [
  { a: 0.55, d: 0.2, ay: -0.08 },
  { a: -0.62, d: 0.34, ay: 0.1 },
]
/** Dropping into a dip: the car falls light, then bottoms out under compression. */
const DIP: Lobe[] = [
  { a: -0.55, d: 0.24, ay: 0.08 },
  { a: 0.85, d: 0.2, ay: -0.1 },
]

const THROTTLE_G = 0.3
const BRAKE_G = 0.42
const CORNER_G = 0.38
const LONG_TAU = 0.34
const LAT_TAU = 0.28
const MAX_SPEED = 50 // m/s

const clamp = (x: number, a: number, b: number) => Math.min(b, Math.max(a, x))
const ease = (dt: number, tau: number) => 1 - Math.exp(-dt / tau)

/**
 * Vehicle-agnostic force model. Driver input sets target accelerations; the
 * body reaches them with a short lag (tyres and suspension), so abrupt input
 * still produces a sharp but finite jerk. Vertical forces come from R/F
 * events plus road texture and occasional bumps.
 */
export class Vehicle implements Car {
  readonly forces: Forces = { ax: 0, ay: 0, az: 0 }
  speed = 17 // m/s

  // Visual state for the renderer
  pitch = 0
  roll = 0
  heave = 0
  curve = 0
  distance = 0
  heading = 0

  private heaveV = 0
  private pulses: Pulse[] = []
  private noise = 0
  private noiseTarget = 0
  private noiseClock = 0
  private nextBump = 3

  crest() { this.pulses.push({ t: 0, lobes: CREST }) }
  dip() { this.pulses.push({ t: 0, lobes: DIP }) }

  reset() {
    this.forces.ax = this.forces.ay = this.forces.az = 0
    this.speed = 17
    this.pitch = this.roll = this.heave = this.heaveV = this.curve = 0
    this.pulses = []
    this.noise = this.noiseTarget = 0
    this.nextBump = 3
  }

  step(dt: number, input: DriverInput) {
    const f = this.forces

    // Longitudinal
    // Analog: half a trigger asks for half the force
    let ayT = 0
    if (input.brake > 0.02) ayT = this.speed > 0.3 ? -BRAKE_G * input.brake : 0
    else if (input.throttle > 0.02) ayT = this.speed < MAX_SPEED ? THROTTLE_G * input.throttle : 0

    // Lateral: cornering grip needs speed
    const axT = input.steer * CORNER_G * clamp(this.speed / 12, 0, 1)

    // Vertical events
    let az = 0
    let ayPulse = 0
    // In place: no new array every physics step
    let live = 0
    for (const p of this.pulses) {
      p.t += dt
      let t = p.t
      for (const l of p.lobes) {
        if (t < l.d) {
          const s = Math.sin((Math.PI * t) / l.d)
          az += l.a * s
          ayPulse += (l.ay ?? 0) * s
          this.pulses[live++] = p
          break
        }
        t -= l.d
      }
    }
    this.pulses.length = live

    // Road texture, scaled with speed
    const roughness = 0.045 * clamp(this.speed / 25, 0, 1.6)
    this.noiseClock -= dt
    if (this.noiseClock <= 0) {
      this.noiseClock = 1 / 28
      this.noiseTarget = (Math.random() * 2 - 1) * roughness
    }
    this.noise += (this.noiseTarget - this.noise) * ease(dt, 0.025)

    // Occasional expansion joints / potholes
    this.nextBump -= dt
    if (this.nextBump <= 0) {
      this.nextBump = 2.5 + Math.random() * 4.5
      if (this.speed > 5) {
        const k = clamp(this.speed / 20, 0, 1.5)
        this.pulses.push({ t: 0, lobes: [{ a: 0.2 * k, d: 0.07 }, { a: -0.14 * k, d: 0.1 }] })
      }
    }

    f.ay += (ayT - f.ay) * ease(dt, LONG_TAU)
    f.ax += (axT - f.ax) * ease(dt, LAT_TAU)
    f.az = az + this.noise
    const ayFelt = f.ay + ayPulse

    this.speed = clamp(this.speed + f.ay * 9.81 * dt - 0.12 * dt, 0, MAX_SPEED)
    if (this.speed === 0 && f.ay < 0) f.ay *= 1 - ease(dt, 0.08)

    // Body motion for the camera
    this.pitch += (-ayFelt - this.pitch) * ease(dt, 0.18)
    this.roll += (f.ax - this.roll) * ease(dt, 0.2)
    this.heaveV += (f.az * 900 - this.heave * 160 - this.heaveV * 13) * dt
    this.heave += this.heaveV * dt
    this.curve += (axT / CORNER_G - this.curve) * ease(dt, 0.6)
    this.distance += this.speed * dt
    this.heading += this.curve * this.speed * dt * 0.012

    return { ax: f.ax, ay: ayFelt, az: f.az } as Forces
  }
}
