import type { Forces } from '../sim/types'

/** A vector in the phone's own axes: x to the right of the screen, y to its top, z out of the screen. */
export interface Vec3 { x: number; y: number; z: number }

/** The car's axes, written in the phone's axes. Unit vectors. */
export interface MountFrame { right: Vec3; forward: Vec3; up: Vec3 }

export const G = 9.80665

const dot = (a: Vec3, b: Vec3) => a.x * b.x + a.y * b.y + a.z * b.z
const scale = (a: Vec3, k: number): Vec3 => ({ x: a.x * k, y: a.y * k, z: a.z * k })
const sub = (a: Vec3, b: Vec3): Vec3 => ({ x: a.x - b.x, y: a.y - b.y, z: a.z - b.z })
const cross = (a: Vec3, b: Vec3): Vec3 => ({ x: a.y * b.z - a.z * b.y, y: a.z * b.x - a.x * b.z, z: a.x * b.y - a.y * b.x })
const len = (a: Vec3) => Math.hypot(a.x, a.y, a.z)
const unit = (a: Vec3) => scale(a, 1 / (len(a) || 1))

/**
 * The car's axes from what the phone feels while the car stands still.
 *
 * At rest the accelerometer reads gravity's reaction, so its direction is
 * "up". Which way is "forward" the phone can't feel, so it assumes how the
 * phone is mounted:
 * - standing in a mount with the screen towards the driver: forward is out
 *   of the back of the phone (−z), tilted level;
 * - lying flat, or nearly: forward is the top of the phone (+y).
 * Right then follows from forward and up.
 */
export function frameFromGravity(rest: Vec3): MountFrame {
  const up = unit(rest)
  const level = (v: Vec3) => sub(v, scale(up, dot(v, up)))
  const back = level({ x: 0, y: 0, z: -1 })
  // Below ~0.35 the screen faces the roof: the phone lies flat or close to it
  const forward = unit(len(back) > 0.35 ? back : level({ x: 0, y: 1, z: 0 }))
  return { right: cross(forward, up), forward, up }
}

/**
 * Forces on the cup, in g, from one accelerometer reading (m/s², including
 * gravity) in the phone's axes. At rest in the calibrated mount this is 0, 0, 0.
 */
export function toForces(s: Vec3, f: MountFrame): Forces {
  return { ax: dot(s, f.right) / G, ay: dot(s, f.forward) / G, az: dot(s, f.up) / G - 1 }
}

/**
 * The phone's accelerometer, smoothed. Car motion that matters to a cup of
 * water (braking, cornering, crests) is slow: well under 2 Hz. The water's
 * own slosh rings at 3.4 Hz with little damping, so anything shaking the
 * phone near that frequency (a hand, engine and road buzz) would keep feeding
 * it. Two low-pass stages with 80 ms time constants (about 2 Hz each) pass the
 * driving and starve the ring: in a simulated hand-held test the worst slosh
 * fell from 7.8 mm to 1.7 mm, while a 0.4 g stop and a 0.3 g weave changed by
 * under 3%. A single 5 Hz stage let the hand through.
 */
export class MotionSensor {
  /** Smoothed reading, m/s², phone axes; null until the first event. */
  value: Vec3 | null = null
  /** Events per second, measured. */
  rate = 0
  private lastT = 0
  private count = 0
  private rateSince = 0
  private listeners: ((ok: boolean) => void)[] = []
  private reported = false

  /** The first smoothing stage; `value` is the second. */
  private stage1: Vec3 | null = null

  constructor(private tau = 0.08) {}

  /** Start listening. Reports once whether readings arrive within 2 s. */
  start(onStatus?: (ok: boolean) => void) {
    if (onStatus) this.listeners.push(onStatus)
    window.addEventListener('devicemotion', (e) => {
      const a = e.accelerationIncludingGravity
      if (!a || a.x == null || a.y == null || a.z == null) return
      this.feed({ x: a.x, y: a.y, z: a.z }, e.timeStamp / 1000)
    })
    setTimeout(() => this.report(this.value !== null), 2000)
  }

  /** One reading in m/s² at time t (s). Public so tests can drive it. */
  feed(s: Vec3, t: number) {
    if (!this.value || !this.stage1) {
      this.stage1 = { ...s }
      this.value = { ...s }
      this.rateSince = t
    } else {
      const k = 1 - Math.exp(-Math.max(0, t - this.lastT) / this.tau)
      const a = this.stage1, v = this.value
      a.x += (s.x - a.x) * k
      a.y += (s.y - a.y) * k
      a.z += (s.z - a.z) * k
      v.x += (a.x - v.x) * k
      v.y += (a.y - v.y) * k
      v.z += (a.z - v.z) * k
    }
    this.lastT = t
    this.count++
    if (t - this.rateSince >= 1) {
      this.rate = this.count / (t - this.rateSince)
      this.count = 0
      this.rateSince = t
    }
    if (!this.reported) this.report(true)
  }

  private report(ok: boolean) {
    if (this.reported) return
    this.reported = true
    this.listeners.forEach((fn) => fn(ok))
  }
}
