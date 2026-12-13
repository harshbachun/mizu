import type { MountFrame, Vec3 } from '../input/motion'

/** Why the mount should be measured (again). */
export type MountReason = 'first' | 'noisy' | 'moved' | 'resume'

/** m/s (2 km/h): below this GPS says the car stands. */
const STOPPED = 0.6
/** m/s² RMS: below this the phone isn't being handled or shaken. */
const STILL = 0.3
/** Degrees: a phone resting further than this from its mount has moved in it. */
const OFF_DEG = 10
/** m/s² RMS: a mount measured with more noise than this was measured on the move. */
const NOISY = 0.5
/** s of driving after which a doubtful mount is used anyway, rather than holding the water forever. */
const TRUST_AFTER = 5
/** s after a measurement starts before another may. */
const COOLDOWN = 3
/**
 * s a stopped car's phone must sit off its mount before it counts as moved.
 * Not instant: GPS lags about a second, so the last of a braking stop can
 * read as "stopped" while still pressing the water forward.
 */
const MOVED_AFTER = 0.3
/** s back from the background before deciding whether the phone moved (the filters need to catch up). */
const RESUME_SETTLE = 1

/**
 * Watches whether the measured mount still fits how the phone sits.
 *
 * The water only knows the car's forces through the mount: which way is "up"
 * for the phone in its holder. If the phone moves in the holder, or comes back
 * from the background in another position, the old mount turns a still phone
 * into a car that seems to tilt, and the cup empties at a standstill (the
 * first real drive lost 196 ml that way). So:
 * - Holding: while the mount is in doubt, the water is kept level rather
 *   than fed forces that can't be trusted.
 * - Re-measuring: once the car is stopped and the phone is still, `wants`
 *   asks for the mount to be measured again.
 *
 * With GPS saying the car moves, a phone 10° off can be a long corner or a
 * hill, so "moved" is only judged while stopped. Without GPS speed, only the
 * first, noisy and after-background cases are acted on.
 */
export class MountWatch {
  /** Degrees between where the phone rests now and the mount's up. */
  offAngle = 0
  /** Recent shake of the phone, m/s² RMS. */
  noise = 0
  /** Keep the water level: the mount can't be trusted right now. */
  holding = false
  /** Set when the mount should be measured; cleared when a measurement starts. */
  wants: MountReason | null = null

  private mean: Vec3 | null = null
  private var2 = 0
  private stillFor = 0
  private offFor = 0
  private movingFor = 0
  private resume = false
  private resumeT = 0
  private cool = 0

  /** Back from the background: the phone may have been moved meanwhile. */
  resumed() {
    this.resume = true
    this.resumeT = 0
    this.mean = null
    this.stillFor = 0
  }

  /** A measurement has started. */
  measuring() {
    this.wants = null
    this.resume = false
    this.cool = COOLDOWN
    this.stillFor = 0
    this.offFor = 0
  }

  step(dt: number, reading: Vec3 | null, frame: MountFrame | null, mountNoise: number, gpsSpeed: number | null, collecting: boolean) {
    if (this.cool > 0) this.cool -= dt
    if (!reading) {
      this.holding = !frame
      this.wants = null
      return
    }
    if (!this.mean) {
      this.mean = { ...reading }
      this.var2 = 0
    }
    const m = this.mean
    // Resting direction over ~0.3 s; shake over ~0.2 s, so "still" is noticed soon after handling stops
    const k = 1 - Math.exp(-dt / 0.3)
    const dx = reading.x - m.x, dy = reading.y - m.y, dz = reading.z - m.z
    m.x += dx * k
    m.y += dy * k
    m.z += dz * k
    this.var2 += (dx * dx + dy * dy + dz * dz - this.var2) * (1 - Math.exp(-dt / 0.2))
    this.noise = Math.sqrt(this.var2)
    if (frame) {
      const l = Math.hypot(m.x, m.y, m.z) || 1
      const c = (m.x * frame.up.x + m.y * frame.up.y + m.z * frame.up.z) / l
      this.offAngle = (Math.acos(Math.max(-1, Math.min(1, c))) * 180) / Math.PI
    }

    const stopped = gpsSpeed == null ? null : gpsSpeed < STOPPED
    this.stillFor = this.noise < STILL && stopped !== false ? this.stillFor + dt : 0
    this.movingFor = stopped === false ? this.movingFor + dt : 0
    const off = frame != null && this.offAngle > OFF_DEG
    this.offFor = off && stopped === true ? this.offFor + dt : 0
    if (this.resume) {
      this.resumeT += dt
      // Back where it was: nothing to do
      if (this.resumeT >= RESUME_SETTLE && !off) this.resume = false
      if (this.movingFor > TRUST_AFTER) this.resume = false
    }
    const noisy = frame != null && mountNoise >= NOISY

    const reason: MountReason | null = !frame
      ? 'first'
      : noisy
        ? 'noisy'
        : this.resume && this.resumeT >= RESUME_SETTLE
          ? 'resume'
          : this.offFor >= MOVED_AFTER
            ? 'moved'
            : null
    const needStill = stopped === true ? 1 : 2
    this.wants = reason && !collecting && this.cool <= 0 && this.stillFor >= needStill ? reason : null
    this.holding = !frame || collecting || this.resume || this.offFor >= MOVED_AFTER || (noisy && this.movingFor <= TRUST_AFTER)
  }
}
