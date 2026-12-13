import type { Forces } from '../sim/types'
import { frameFromGravity, toForces, type MountFrame, type Vec3 } from '../input/motion'
import { MountWatch } from './mountWatch'
import type { Car } from './types'

const clamp = (x: number, a: number, b: number) => Math.min(b, Math.max(a, x))
const ease = (dt: number, tau: number) => 1 - Math.exp(-dt / tau)
/** Lateral g that draws the road at full bend; the demo car's cornering limit. */
const FULL_BEND_G = 0.38

/**
 * The real car, felt through the phone. Forces come from the accelerometer,
 * turned into the car's axes by the mount frame; speed comes from GPS. The
 * camera motion and the drawn road follow the forces the same way the demo
 * car's do, so the scene moves with the real drive.
 *
 * The mount frame is measured while the car stands still: `beginMount()` starts
 * collecting readings and `endMount()` turns their average into the frame.
 * Until the first frame exists, the forces are zero.
 */
export class SensorCar implements Car {
  readonly forces: Forces = { ax: 0, ay: 0, az: 0 }
  speed = NaN
  pitch = 0
  roll = 0
  heave = 0
  curve = 0
  distance = 0
  heading = 0
  frame: MountFrame | null = null
  /** How much the readings varied while the frame was measured, m/s² (RMS). */
  mountNoise = 0
  /** Checks the mount still fits; holds the water level while it doesn't. */
  readonly watch = new MountWatch()
  /** 0..1: how much the forces are held back (eased, so a hold doesn't hit the water like a step). */
  hold = 1

  private heaveV = 0
  private sum: Vec3 = { x: 0, y: 0, z: 0 }
  private sumSq = 0
  private n = 0
  private collecting = false

  /** Back from the background: hold the water at once until the mount is checked. */
  resumed() {
    this.watch.resumed()
    this.hold = 1
  }

  /** Start measuring the mount. Keep the car still. */
  beginMount() {
    this.sum = { x: 0, y: 0, z: 0 }
    this.sumSq = 0
    this.n = 0
    this.collecting = true
    this.watch.measuring()
  }

  /** Finish measuring: the average reading becomes "up". False with too few readings. */
  endMount(): boolean {
    this.collecting = false
    if (this.n < 10) return false
    const m = { x: this.sum.x / this.n, y: this.sum.y / this.n, z: this.sum.z / this.n }
    const meanSq = m.x * m.x + m.y * m.y + m.z * m.z
    this.mountNoise = Math.sqrt(Math.max(0, this.sumSq / this.n - meanSq))
    this.frame = frameFromGravity(m)
    return true
  }

  /**
   * One physics step. `reading` is the smoothed accelerometer (m/s², phone
   * axes) or null without a sensor; `gpsSpeed` is m/s or null.
   */
  step(dt: number, reading: Vec3 | null, gpsSpeed: number | null): Forces {
    const f = this.forces
    if (reading && this.collecting) {
      this.sum.x += reading.x
      this.sum.y += reading.y
      this.sum.z += reading.z
      this.sumSq += reading.x * reading.x + reading.y * reading.y + reading.z * reading.z
      this.n++
    }
    this.watch.step(dt, reading, this.frame, this.mountNoise, gpsSpeed, this.collecting)
    // Hold quickly (forces that can't be trusted are emptying the cup), release gently
    const holdTo = this.watch.holding ? 1 : 0
    this.hold += (holdTo - this.hold) * ease(dt, holdTo > this.hold ? 0.06 : 0.25)
    if (reading && this.frame) {
      const g = toForces(reading, this.frame)
      const k = 1 - this.hold
      f.ax = g.ax * k
      f.ay = g.ay * k
      f.az = g.az * k
    } else {
      f.ax = f.ay = f.az = 0
    }

    // GPS speed jumps once a second; ease it so the gauge and road don't step
    if (gpsSpeed == null) this.speed = NaN
    else this.speed = Number.isNaN(this.speed) ? gpsSpeed : this.speed + (gpsSpeed - this.speed) * ease(dt, 0.5)

    // Camera and road, as the demo car does it
    const v = Number.isNaN(this.speed) ? 0 : this.speed
    this.pitch += (-f.ay - this.pitch) * ease(dt, 0.18)
    this.roll += (f.ax - this.roll) * ease(dt, 0.2)
    this.heaveV += (f.az * 900 - this.heave * 160 - this.heaveV * 13) * dt
    this.heave += this.heaveV * dt
    this.curve += (clamp(f.ax / FULL_BEND_G, -1, 1) * (v > 2 ? 1 : 0) - this.curve) * ease(dt, 0.6)
    this.distance += v * dt
    this.heading += this.curve * v * dt * 0.012
    return { ax: f.ax, ay: f.ay, az: f.az }
  }

  reset() {
    this.pitch = this.roll = this.heave = this.heaveV = this.curve = 0
  }
}
