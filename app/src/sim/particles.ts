import { G, type Forces, type SpillEvent, type WaterModel } from './types'

export const DropMode = { Air: 0, Runner: 1, Splat: 2 } as const
export type DropMode = (typeof DropMode)[keyof typeof DropMode]

export interface Drop {
  x: number
  y: number
  z: number
  vx: number
  vy: number
  vz: number
  size: number
  mode: DropMode
  life: number
}

/** Height of the console surface around the cup holder, cm above the cup floor. */
export const Z_CONSOLE = 2
export const HOLDER_PAD = 0.45

/** Droplets thrown over the rim, drips running down the wall, and splashes on the console. */
export class Particles {
  drops: Drop[] = []
  /** Seconds since water last left the cup. */
  sinceSpill = Infinity
  /** Drops lost since reset. */
  lost = 0

  reset() {
    this.drops = []
    this.sinceSpill = Infinity
    this.lost = 0
  }

  spawn(events: SpillEvent[], water: WaterModel, dt: number) {
    if (events.length) this.sinceSpill = 0
    const g = water.geometry
    for (const e of events) {
      const expected = e.amount * dt * 200
      let n = Math.floor(expected) + (Math.random() < expected % 1 ? 1 : 0)
      while (n-- > 0 && this.drops.length < 500) {
        this.lost++
        const phi = e.angle + (Math.random() - 0.5) * 0.12
        const cx = Math.cos(phi), cy = Math.sin(phi)
        const runner = Math.random() < 0.3
        const out = 12 + Math.random() * 30 + e.amount * 40
        const r = g.rTop + (runner ? 0.08 : 0.2)
        this.drops.push({
          x: cx * r,
          y: cy * r,
          z: g.height + (runner ? -0.1 : 0.1),
          vx: cx * out + (Math.random() - 0.5) * 10,
          vy: cy * out + (Math.random() - 0.5) * 10,
          vz: runner ? -4 : 8 + Math.random() * 26,
          size: 0.1 + Math.random() * 0.16 + Math.min(0.12, e.amount * 0.3),
          mode: runner ? DropMode.Runner : DropMode.Air,
          life: 1,
        })
      }
    }
  }

  step(dt: number, f: Forces, water: WaterModel) {
    this.sinceSpill += dt
    const holder = water.radiusAt(Z_CONSOLE) + HOLDER_PAD
    // Slowed slightly so the eye can follow a drop
    const k = 0.6 * G
    const axL = -f.ax * k, ayL = -f.ay * k, azL = -(1 + f.az) * k
    const H = water.geometry.height

    // Compact in place: this runs 120 times a second, so no new arrays
    const drops = this.drops
    let n = 0
    for (let i = 0; i < drops.length; i++) {
      const d = drops[i]
      if (this.keep(d, dt, f, water, holder, axL, ayL, azL, H)) drops[n++] = d
    }
    drops.length = n
  }

  private keep(d: Drop, dt: number, f: Forces, water: WaterModel, holder: number, axL: number, ayL: number, azL: number, H: number): boolean {
    if (d.mode === DropMode.Splat) {
      d.life -= dt / 4
      return d.life > 0
    }
    if (d.mode === DropMode.Runner) {
      d.z -= (6 + 10 * Math.max(0, 1 + f.az)) * dt
      const phi = Math.atan2(d.y, d.x) + -f.ax * 0.6 * dt
      const r = water.radiusAt(d.z) + 0.06
      d.x = Math.cos(phi) * r
      d.y = Math.sin(phi) * r
      return d.z > Z_CONSOLE
    }
    d.vx += axL * dt
    d.vy += ayL * dt
    d.vz += azL * dt
    d.x += d.vx * dt
    d.y += d.vy * dt
    d.z += d.vz * dt
    const rxy = Math.hypot(d.x, d.y)
    // Fell back in through the opening: it rejoins the water
    if (d.z < H && rxy < water.radiusAt(d.z) - 0.05) return false
    // Hit the outside of the wall: runs down it
    if (d.z < H && d.z > Z_CONSOLE && rxy < water.radiusAt(d.z) + 0.05) {
      d.mode = DropMode.Runner
      return true
    }
    if (d.z <= Z_CONSOLE) {
      if (rxy <= holder) return false
      d.z = Z_CONSOLE
      d.mode = DropMode.Splat
      d.size *= 2 + Math.random()
      return true
    }
    return d.z > -20 && rxy < 40
  }
}
