import { G, type CupGeometry, type Forces, type SpillEvent, type WaterModel } from './types'

/**
 * Water model v2: shallow-water equations on a staggered grid.
 *
 * One solver handles both the bulk slosh and the ripples. v1 needed two:
 *  - Surface displacement `eta` sits in each cell. Velocities sit on the faces
 *    between cells, so mass moves only through faces and is conserved exactly.
 *  - In the cup's frame the water feels gravity gEff·g pulling down and the car's
 *    acceleration pushing it sideways (−a). The walls stop the flow, so the water
 *    piles up and sloshes back on its own. No spring is needed.
 *  - Real cup water is deep (kh ≈ 3.6), not shallow. Its waves are slower than
 *    √(g·h) would give, so the solver uses an effective depth tanh(kh)/k. That
 *    makes the first slosh mode ring at the real deep-water frequency
 *    (≈ 3.4 Hz for this cup).
 *  - Spilling is a weir: water above the rim flows out of the wall cells at
 *    ≈ √(2·g·overflow). The cup loses that exact volume.
 *
 * Technique: Müller, Ten Minute Physics #20, and the "virtual pipes" model
 * (see Research/Water engine repos.md). This code was written fresh; none of it
 * is copied.
 */

const N = 40
const EXT = 1.1
const DX = (2 * EXT) / N
const SPILL_SAMPLES = 72

/** Water constants. */
// Defaults are calibrated to real water in a 7.6 cm paper cup (measured in-sim, 2026-12-13):
//  - Slosh 3.43 Hz: deep-water first mode, ω² = g·k·tanh(k·h), k = 1.841/R.
//  - Damping ratio ≈ 0.01 for small sloshes, ≈ 0.013 for big ones. Viscous theory
//    for a smooth cylinder gives ≈ 0.006; the wet paper wall and contact line
//    roughly double that. The solver adds almost no numerical damping (ζ ≈ 0.0001).
//  - Spill: sharp-crested weir, q = ⅔·Cd·√(2g)·H^1.5 with Cd ≈ 0.6, so k ≈ 0.4.
export const TUNE = {
  /** Scales the slosh frequency. 1 = physical. Below 1 = lazier, bigger-looking waves. */
  freqScale: 1,
  /** Linear velocity damping, 1/s (boundary-layer friction). ζ ≈ damp / (2·ω). */
  damp: 0.4,
  /** Quadratic drag, 1/cm. Large sloshes lose energy faster, like breaking. */
  drag: 0.015,
  /** How much the local depth changes the wave speed (0 = linear, 1 = full shallow water). */
  nonlinear: 0.45,
  /** Weir discharge coefficient for water going over the rim. */
  spillK: 0.4,
  /** Multiplies the car's push on the water (1 = physical). */
  push: 1,
}
export const TUNE_DEFAULTS = { ...TUNE }
/** Courant number per substep. */
const CFL = 0.45

const cell = (i: number) => -EXT + (i + 0.5) * DX

/**
 * The grid's fixed layout, shared by every ShallowWater: which cells are inside
 * the cup, which faces water can flow through, which cells touch the wall.
 * Typed arrays, built once.
 */
function buildGrid() {
  const cu = new Float32Array(N * N), cw = new Float32Array(N * N), mask = new Uint8Array(N * N)
  const inner: number[] = [], xf: number[] = [], yf: number[] = [], rim: number[] = []
  for (let j = 0; j < N; j++)
    for (let i = 0; i < N; i++) {
      const idx = j * N + i
      const u = cell(i), w = cell(j)
      cu[idx] = u
      cw[idx] = w
      if (u * u + w * w <= 1) {
        mask[idx] = 1
        inner.push(idx)
      }
    }
  for (const idx of inner) {
    if (mask[idx + 1]) xf.push(idx)
    if (mask[idx + N]) yf.push(idx)
    if (!mask[idx - 1] || !mask[idx + 1] || !mask[idx - N] || !mask[idx + N]) rim.push(idx)
  }
  // Angle bin of each rim cell, for spill events
  const rimBin = new Uint8Array(N * N)
  for (const r of rim) {
    const a = (Math.atan2(cw[r], cu[r]) + Math.PI * 2) % (Math.PI * 2)
    rimBin[r] = Math.min(SPILL_SAMPLES - 1, Math.floor((a / (Math.PI * 2)) * SPILL_SAMPLES))
  }
  // Every cell outside the cup copies its nearest rim cell, so sampling near the wall is smooth
  const outIdx: number[] = [], outSrc: number[] = []
  for (let idx = 0; idx < N * N; idx++) {
    if (mask[idx]) continue
    let best = -1, bd = Infinity
    for (const r of rim) {
      const d = (cu[r] - cu[idx]) ** 2 + (cw[r] - cw[idx]) ** 2
      if (d < bd) (bd = d), (best = r)
    }
    outIdx.push(idx)
    outSrc.push(best)
  }
  const I = (a: number[]) => Int32Array.from(a)
  return { cu, cw, mask, inner: I(inner), xFaces: I(xf), yFaces: I(yf), rimCells: I(rim), rimBin, outIdx: I(outIdx), outSrc: I(outSrc) }
}
const GRID = buildGrid()

export class ShallowWater implements WaterModel {
  readonly name = 'v2 shallow water'
  readonly geometry: CupGeometry = { rTop: 4, rBottom: 2.9, height: 9 }
  fullLevel = 7.45
  level = this.fullLevel
  gEff = 1
  margin = 0

  /** Surface displacement per cell, cm. Mean over the cup is kept at 0. */
  private eta = new Float32Array(N * N)
  /** Face velocities, cm/s. ux[idx] = face between idx and idx+1; uy[idx] = idx and idx+N. */
  private ux = new Float32Array(N * N)
  private uy = new Float32Array(N * N)
  private qx = new Float32Array(N * N)
  private qy = new Float32Array(N * N)
  private cu = GRID.cu
  private cw = GRID.cw
  private inner = GRID.inner
  private xFaces = GRID.xFaces
  private yFaces = GRID.yFaces
  /** Cells touching the wall, where water can leave over the rim. */
  private rimCells = GRID.rimCells
  private rimBin = GRID.rimBin
  private prevAz = 0
  /** Highest surface displacement after the last step, cm (sets the substep count). */
  private maxEta = 0
  /** Overflow per angle bin this step. */
  private spillBins = new Float32Array(SPILL_SAMPLES)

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
    this.settle()
    this.prevAz = 0
  }

  settle() {
    this.maxEta = 0
    this.eta.fill(0)
    this.ux.fill(0)
    this.uy.fill(0)
  }

  height(u: number, w: number) {
    const fx = Math.min(N - 1.001, Math.max(0, (u + EXT) / DX - 0.5))
    const fy = Math.min(N - 1.001, Math.max(0, (w + EXT) / DX - 0.5))
    const i = Math.floor(fx), j = Math.floor(fy)
    const tx = fx - i, ty = fy - j
    const h = this.eta, a = j * N + i
    const top = h[a] + (h[a + 1] - h[a]) * tx
    const bot = h[a + N] + (h[a + N + 1] - h[a + N]) * tx
    return top + (bot - top) * ty
  }

  /** Drop a gaussian bump onto the surface, then re-centre it so no water is created. */
  disturb(u: number, w: number, amp: number, radius: number) {
    const r2 = radius * radius
    for (const idx of this.inner) {
      const du = this.cu[idx] - u, dw = this.cw[idx] - w
      const d2 = du * du + dw * dw
      if (d2 < 9 * r2) this.eta[idx] += amp * Math.exp(-d2 / r2)
    }
    this.recentre()
  }

  /** Keep mean(eta) at 0: `level` alone says how much water is in the cup. */
  private recentre() {
    const { inner, eta } = this
    let mean = 0
    for (let n = 0; n < inner.length; n++) mean += eta[inner[n]]
    mean /= inner.length
    for (let n = 0; n < inner.length; n++) eta[inner[n]] -= mean
  }

  step(dt: number, f: Forces): SpillEvent[] {
    const gEff = Math.max(0.03, 1 + f.az)
    this.gEff = gEff
    const R = this.radiusAt(this.level)
    const dxp = DX * R // cell size, cm
    const gp = gEff * G
    const k1 = 1.841 / R // first sloshing mode of a cylinder
    const He = (Math.tanh(k1 * this.level) / k1) * TUNE.freqScale * TUNE.freqScale
    const axc = f.ax * G * TUNE.push, ayc = f.ay * G * TUNE.push

    const lo = He * 0.25, hi = He * 3
    // Substeps from the fastest wave actually present: the deepest column seen last
    // step (plus 10%). Calm water needs fewer substeps than a violent slosh.
    const dMax = Math.min(hi, Math.max(He, He + TUNE.nonlinear * this.maxEta))
    const c = Math.sqrt(gp * dMax) * 1.1
    const subs = Math.min(16, Math.max(1, Math.ceil(dt / ((CFL * dxp) / c))))
    const h = dt / subs
    const { eta, ux, uy, qx, qy, inner } = this
    const xF = this.xFaces, yF = this.yFaces

    for (let s = 0; s < subs; s++) {
      // Momentum: pressure gradient plus the car's pseudo-force, with friction
      for (let n = 0; n < xF.length; n++) {
        const a = xF[n]
        let v = ux[a] + h * (-gp * (eta[a + 1] - eta[a]) / dxp - axc)
        v /= 1 + h * (TUNE.damp + TUNE.drag * Math.abs(v))
        ux[a] = v
        const d = He + TUNE.nonlinear * (v > 0 ? eta[a] : eta[a + 1])
        qx[a] = v * (d < lo ? lo : d > hi ? hi : d)
      }
      for (let n = 0; n < yF.length; n++) {
        const a = yF[n]
        let v = uy[a] + h * (-gp * (eta[a + N] - eta[a]) / dxp - ayc)
        v /= 1 + h * (TUNE.damp + TUNE.drag * Math.abs(v))
        uy[a] = v
        const d = He + TUNE.nonlinear * (v > 0 ? eta[a] : eta[a + N])
        qy[a] = v * (d < lo ? lo : d > hi ? hi : d)
      }
      // Continuity: closed walls have q = 0 (those faces are never written)
      const k = h / dxp
      for (let n = 0; n < inner.length; n++) {
        const i = inner[n]
        eta[i] -= k * (qx[i] - qx[i - 1] + qy[i] - qy[i - N])
      }
    }

    // Vertical shocks scatter ripples, as in v1
    const jz = (f.az - this.prevAz) / dt
    this.prevAz = f.az
    const jzAbs = Math.abs(jz)
    if (jzAbs > 2.5 && Math.random() < jzAbs * dt * 0.9) {
      const r = Math.sqrt(Math.random()) * 0.7, t = Math.random() * Math.PI * 2
      this.disturb(r * Math.cos(t), r * Math.sin(t), Math.sign(jz) * -Math.min(0.22, jzAbs * 0.012), 0.16)
    }
    if (Math.random() < Math.abs(f.az) * dt * 5) {
      const r = Math.sqrt(Math.random()) * 0.85, t = Math.random() * Math.PI * 2
      this.disturb(r * Math.cos(t), r * Math.sin(t), (Math.random() - 0.5) * 0.05, 0.1)
    }

    // --- spill: water above the rim leaves the wall cells -------------------
    // When the car goes light, water climbs the walls: the effective rim drops.
    const rim = this.geometry.height - Math.max(0, 0.5 - gEff) * 3.5
    // Spill events come from the same cells that lose the water, binned by angle,
    // so every drop of lost water shows up as a spill (and nothing else does).
    const bins = this.spillBins
    bins.fill(0)
    let removed = 0, maxZ = -Infinity
    const rimCells = this.rimCells
    for (let n = 0; n < rimCells.length; n++) {
      const i = rimCells[n]
      const z = this.level + eta[i]
      if (z > maxZ) maxZ = z
      const o = z - rim
      if (o <= 0) continue
      const d = o * Math.min(1, (TUNE.spillK * Math.sqrt(2 * gp * o) * dt) / dxp)
      eta[i] -= d
      removed += d
      const b = this.rimBin[i]
      if (o > bins[b]) bins[b] = o
    }
    // Hard limits for violent inputs: no crest far above the rim, no trough below
    // the cup floor. Clamping moves water around but never adds or removes it.
    const top = rim + 0.4 - this.level, floor = -this.level * 0.95
    let clamped = removed > 0
    let maxEta = 0
    for (let n = 0; n < inner.length; n++) {
      const i = inner[n]
      if (eta[i] > top) (eta[i] = top), (clamped = true)
      else if (eta[i] < floor) (eta[i] = floor), (clamped = true)
      if (eta[i] > maxEta) maxEta = eta[i]
    }
    this.maxEta = maxEta
    if (clamped) {
      // Only what went over the rim leaves the cup. Whatever the clamps added or
      // cut is spread evenly over every cell, so volume is exact.
      this.level = Math.max(1.2, this.level - removed / this.inner.length)
      this.recentre()
    }
    const { outIdx, outSrc } = GRID
    for (let k = 0; k < outIdx.length; k++) eta[outIdx[k]] = eta[outSrc[k]]

    const events: SpillEvent[] = []
    for (let b = 0; b < SPILL_SAMPLES; b++)
      if (bins[b] > 0) events.push({ angle: ((b + 0.5) / SPILL_SAMPLES) * Math.PI * 2, amount: bins[b] })
    this.margin = rim - maxZ
    return events
  }
}
