import type { CupGeometry, Forces, SpillEvent, WaterModel } from './types'

/**
 * Simplified water model, v1.
 *
 * Bulk slosh: the surface's first sloshing mode on each horizontal axis is a
 * damped spring pulled towards the tilt set by effective gravity
 * (slope = -a / (g + az)). Its natural frequency scales with sqrt(g + az), so
 * crests make the water float and slosh harder, and dips flatten it.
 *
 * Detail: a 2D heightfield running the damped wave equation inside the cup's
 * circle, excited by jerk at the walls and by vertical shocks.
 */

const N = 40
const EXT = 1.1
const DX = (2 * EXT) / N
const SPILL_SAMPLES = 72

const OMEGA0 = 2 * Math.PI * 2.0 // first slosh mode, rad/s at 1 g
const ZETA = 0.055 // light damping: water rings for a couple of seconds
const BREAKING = 1.4 // extra damping when the slosh is large
const WAVE_SPEED = 2.6 // cup radii per second at 1 g
const WAVE_DAMP = 1.5
const WALL_FORCING = 5
const LOSS = 0.17 // cm of level lost per cm·s of overflow (summed over samples)

const cell = (i: number) => -EXT + (i + 0.5) * DX

export class SpringSurfaceWater implements WaterModel {
  readonly geometry: CupGeometry = { rTop: 4, rBottom: 2.9, height: 9 }
  fullLevel = 7.45
  level = this.fullLevel
  gEff = 1
  margin = 0

  /** Bulk displacement at the wall, cm, on each axis. */
  slopeX = 0
  slopeY = 0
  private velX = 0
  private velY = 0

  private h = new Float32Array(N * N)
  private v = new Float32Array(N * N)
  private mask = new Uint8Array(N * N)
  private cu = new Float32Array(N * N)
  private cw = new Float32Array(N * N)
  private inner: number[] = []
  private ghosts: { idx: number; nbrs: number[] }[] = []
  private prev: Forces = { ax: 0, ay: 0, az: 0 }

  constructor() {
    for (let j = 0; j < N; j++)
      for (let i = 0; i < N; i++) {
        const idx = j * N + i
        const u = cell(i), w = cell(j)
        this.cu[idx] = u
        this.cw[idx] = w
        if (u * u + w * w <= 1) {
          this.mask[idx] = 1
          this.inner.push(idx)
        }
      }
    for (let j = 1; j < N - 1; j++)
      for (let i = 1; i < N - 1; i++) {
        const idx = j * N + i
        if (this.mask[idx]) continue
        const nbrs = [idx - 1, idx + 1, idx - N, idx + N].filter((n) => this.mask[n])
        if (nbrs.length) this.ghosts.push({ idx, nbrs })
      }
  }

  radiusAt(z: number) {
    const g = this.geometry
    return g.rBottom + ((g.rTop - g.rBottom) * z) / g.height
  }

  private volume(z: number) {
    const g = this.geometry
    const k = (g.rTop - g.rBottom) / g.height
    return (Math.pow(g.rBottom + k * z, 3) - Math.pow(g.rBottom, 3)) / (3 * k)
  }

  setFill(level: number) {
    this.fullLevel = level
    this.level = level
  }

  fraction() {
    return this.volume(this.level) / this.volume(this.fullLevel)
  }

  reset() {
    this.level = this.fullLevel
    this.slopeX = this.slopeY = this.velX = this.velY = 0
    this.h.fill(0)
    this.v.fill(0)
    this.prev = { ax: 0, ay: 0, az: 0 }
  }

  settle() {
    this.slopeX = this.slopeY = this.velX = this.velY = 0
    this.h.fill(0)
    this.v.fill(0)
  }

  height(u: number, w: number) {
    return this.slopeX * u + this.slopeY * w + this.wave(u, w)
  }

  /** Drop a gaussian disturbance onto the surface. */
  disturb(u: number, w: number, amp: number, radius: number) {
    const r2 = radius * radius
    for (const idx of this.inner) {
      const du = this.cu[idx] - u, dw = this.cw[idx] - w
      const d2 = du * du + dw * dw
      if (d2 < 9 * r2) this.h[idx] += amp * Math.exp(-d2 / r2)
    }
  }

  private wave(u: number, w: number) {
    const fx = Math.min(N - 1.001, Math.max(0, (u + EXT) / DX - 0.5))
    const fy = Math.min(N - 1.001, Math.max(0, (w + EXT) / DX - 0.5))
    const i = Math.floor(fx), j = Math.floor(fy)
    const tx = fx - i, ty = fy - j
    const h = this.h, a = j * N + i
    const top = h[a] + (h[a + 1] - h[a]) * tx
    const bot = h[a + N] + (h[a + N + 1] - h[a + N]) * tx
    return top + (bot - top) * ty
  }

  step(dt: number, f: Forces): SpillEvent[] {
    const g = this.geometry
    const gEff = Math.max(0.03, 1 + f.az)
    this.gEff = gEff
    const R = this.radiusAt(this.level)

    // --- bulk slosh ---------------------------------------------------------
    const w2 = OMEGA0 * OMEGA0 * gEff
    const amp = Math.hypot(this.slopeX, this.slopeY)
    const damp = 2 * ZETA * Math.sqrt(w2) + (BREAKING * amp) / R
    const lim = 2 * R
    const eqX = Math.max(-lim, Math.min(lim, (-f.ax / gEff) * R))
    const eqY = Math.max(-lim, Math.min(lim, (-f.ay / gEff) * R))
    this.velX += (w2 * (eqX - this.slopeX) - damp * this.velX) * dt
    this.velY += (w2 * (eqY - this.slopeY) - damp * this.velY) * dt
    this.slopeX += this.velX * dt
    this.slopeY += this.velY * dt

    // --- surface waves ------------------------------------------------------
    const jx = (f.ax - this.prev.ax) / dt
    const jy = (f.ay - this.prev.ay) / dt
    const jz = (f.az - this.prev.az) / dt
    this.prev.ax = f.ax
    this.prev.ay = f.ay
    this.prev.az = f.az

    const c = WAVE_SPEED * Math.sqrt(Math.min(gEff, 2))
    const k = (c * c) / (DX * DX)
    const { h, v, mask, cu, cw } = this
    for (const idx of this.inner) {
      const hc = h[idx]
      const lap =
        (mask[idx - 1] ? h[idx - 1] : hc) +
        (mask[idx + 1] ? h[idx + 1] : hc) +
        (mask[idx - N] ? h[idx - N] : hc) +
        (mask[idx + N] ? h[idx + N] : hc) -
        4 * hc
      let a = k * lap - WAVE_DAMP * v[idx]
      const u = cu[idx], w = cw[idx], r2 = u * u + w * w
      if (r2 > 0.6) a -= (jx * u + jy * w) * WALL_FORCING * ((r2 - 0.6) / 0.4)
      v[idx] += a * dt
    }
    let mean = 0
    for (const idx of this.inner) {
      h[idx] += v[idx] * dt
      mean += h[idx]
    }
    mean /= this.inner.length
    for (const idx of this.inner) h[idx] -= mean
    for (const gh of this.ghosts) {
      let s = 0
      for (const n of gh.nbrs) s += h[n]
      h[gh.idx] = s / gh.nbrs.length
    }

    // Vertical shocks scatter ripples; light moments let the water lift
    const jzAbs = Math.abs(jz)
    if (jzAbs > 2.5 && Math.random() < jzAbs * dt * 0.9) {
      const r = Math.sqrt(Math.random()) * 0.7, t = Math.random() * Math.PI * 2
      this.disturb(r * Math.cos(t), r * Math.sin(t), Math.sign(jz) * -Math.min(0.22, jzAbs * 0.012), 0.16)
    }
    if (Math.random() < Math.abs(f.az) * dt * 5) {
      const r = Math.sqrt(Math.random()) * 0.85, t = Math.random() * Math.PI * 2
      this.disturb(r * Math.cos(t), r * Math.sin(t), (Math.random() - 0.5) * 0.05, 0.1)
    }

    // --- spill detection ----------------------------------------------------
    // When the car goes light, water climbs the walls: the effective rim drops.
    const rim = g.height - Math.max(0, 0.5 - gEff) * 3.5
    const events: SpillEvent[] = []
    let maxZ = -Infinity
    let total = 0
    for (let s = 0; s < SPILL_SAMPLES; s++) {
      const phi = (s / SPILL_SAMPLES) * Math.PI * 2
      const z = this.level + this.height(Math.cos(phi) * 0.97, Math.sin(phi) * 0.97)
      if (z > maxZ) maxZ = z
      if (z > rim) {
        const o = z - rim
        total += o
        events.push({ angle: phi, amount: o })
      }
    }
    this.margin = rim - maxZ
    if (total > 0) {
      this.level = Math.max(1.2, this.level - total * LOSS * dt)
      // Water that leaves takes momentum with it
      const kk = Math.min(0.5, total * 0.3 * dt)
      this.velX *= 1 - kk
      this.velY *= 1 - kk
    }
    return events
  }
}
