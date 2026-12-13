import type { Forces } from '../sim/types'

/** m/s: a drive starts above 10 km/h and ends after a minute below 2 km/h. */
const START = 10 / 3.6
const STOP = 2 / 3.6
const END_AFTER = 60

export interface DriveSummary {
  seconds: number
  km: number
  /** Peak forces felt by the cup, g: braking, accelerating, sideways. */
  brake: number
  accel: number
  side: number
  /** Seconds the water was sloshing or spilling. */
  sloshing: number
  spills: number
  ml: number
}

/**
 * One drive, summed up for the log: how far, how hard, how much sloshing and
 * spilling. The log otherwise only records state changes, so a calm log can't
 * tell smooth driving from a calm model; the peaks can.
 */
export class DriveStats {
  active = false
  s: DriveSummary = DriveStats.empty()
  private stoppedFor = 0

  static empty(): DriveSummary {
    return { seconds: 0, km: 0, brake: 0, accel: 0, side: 0, sloshing: 0, spills: 0, ml: 0 }
  }

  /**
   * One frame. `speed` is m/s or NaN; `counting` is false while the forces
   * can't be trusted (mount being measured or held). Returns the drive when it ends.
   */
  step(dt: number, speed: number, f: Forces, counting: boolean, sloshing: boolean): DriveSummary | null {
    const known = !Number.isNaN(speed)
    if (!this.active) {
      if (!known || speed < START) return null
      this.active = true
      this.s = DriveStats.empty()
      this.stoppedFor = 0
    }
    const s = this.s
    s.seconds += dt
    if (known) s.km += (speed * dt) / 1000
    if (counting) {
      s.brake = Math.max(s.brake, -f.ay)
      s.accel = Math.max(s.accel, f.ay)
      s.side = Math.max(s.side, Math.abs(f.ax))
    }
    if (sloshing) s.sloshing += dt
    this.stoppedFor = known && speed < STOP ? this.stoppedFor + dt : 0
    if (this.stoppedFor < END_AFTER) return null
    this.active = false
    s.seconds -= this.stoppedFor
    return s
  }

  /** A spill episode ended, losing this much. */
  spill(ml: number) {
    if (!this.active) return
    this.s.spills++
    this.s.ml += ml
  }
}

export function driveText(s: DriveSummary) {
  const min = s.seconds / 60
  const dur = min < 1 ? `${Math.round(s.seconds)} s` : `${Math.round(min)} min`
  const slosh = s.sloshing < 60 ? `${Math.round(s.sloshing)} s` : `${Math.floor(s.sloshing / 60)} min ${Math.round(s.sloshing % 60)} s`
  const spills = s.spills === 0 ? 'no spills' : `${s.spills} spill${s.spills > 1 ? 's' : ''}, ${s.ml < 0.1 ? '<0.1' : s.ml < 10 ? s.ml.toFixed(1) : Math.round(s.ml)} ml lost`
  return `${s.km.toFixed(1)} km in ${dur} · peak brake ${s.brake.toFixed(2)} g, accel ${s.accel.toFixed(2)} g, side ${s.side.toFixed(2)} g · sloshing ${slosh} · ${spills}`
}
