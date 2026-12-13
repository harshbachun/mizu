import type { Forces } from './types'

export type CalibrationPhase = 'idle' | 'sampling' | 'done'

/**
 * Treats the forces measured while the car sits still as "level".
 *
 * With keyboard or controller input the resting forces are already ~0, so
 * this mostly re-levels the water. Once real sensors arrive (a phone in a
 * mount is never perfectly flat), the captured offset is what keeps a
 * tilted mount from reading as a permanent corner.
 */
/** Seconds for a new offset to blend in. An instant change would hit the water like a step. */
const BLEND = 0.35

export class Calibration {
  /** Offset being applied now; eases towards `target`. */
  offset: Forces = { ax: 0, ay: 0, az: 0 }
  target: Forces = { ax: 0, ay: 0, az: 0 }
  phase: CalibrationPhase = 'idle'
  /**
   * Subtract the averaged forces afterwards. Off with real sensors: there the
   * mount frame, measured over the same 1.5 s, already makes rest read zero.
   */
  captureOffset = true
  /** 0..1 while sampling */
  progress = 0
  private sum: Forces = { ax: 0, ay: 0, az: 0 }
  private n = 0
  private t = 0
  private doneFor = 0
  private listeners: ((p: CalibrationPhase) => void)[] = []

  constructor(private duration = 1.5) {}

  onPhase(fn: (p: CalibrationPhase) => void) {
    this.listeners.push(fn)
  }

  start() {
    this.sum = { ax: 0, ay: 0, az: 0 }
    this.n = 0
    this.t = 0
    this.progress = 0
    this.set('sampling')
  }

  /** Feed raw forces each physics step; returns the calibrated forces. */
  apply(raw: Forces, dt: number): Forces {
    if (this.phase === 'sampling') {
      this.sum.ax += raw.ax
      this.sum.ay += raw.ay
      this.sum.az += raw.az
      this.n++
      this.t += dt
      this.progress = Math.min(1, this.t / this.duration)
      if (this.t >= this.duration) {
        this.target = this.captureOffset
          ? { ax: this.sum.ax / this.n, ay: this.sum.ay / this.n, az: this.sum.az / this.n }
          : { ax: 0, ay: 0, az: 0 }
        this.doneFor = 1.4
        this.set('done')
      }
    } else if (this.phase === 'done') {
      this.doneFor -= dt
      if (this.doneFor <= 0) this.set('idle')
    }
    const k = 1 - Math.exp(-dt / BLEND)
    const o = this.offset, t = this.target
    o.ax += (t.ax - o.ax) * k
    o.ay += (t.ay - o.ay) * k
    o.az += (t.az - o.az) * k
    return { ax: raw.ax - this.offset.ax, ay: raw.ay - this.offset.ay, az: raw.az - this.offset.az }
  }

  private set(p: CalibrationPhase) {
    this.phase = p
    this.listeners.forEach((fn) => fn(p))
  }
}
