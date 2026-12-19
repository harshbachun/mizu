import type { WaterModel } from '../sim/types'
import { DropMode, HOLDER_PAD, Z_CONSOLE, type Drop, type Particles } from '../sim/particles'
import type { Car } from '../vehicle/types'
import { H, W, drawScenery, setSceneHeight } from './scenery'
import { theme } from './theme'
import { screenRatio } from './pixels'

// Camera: orthographic, looking down at the cup from the driver's seat.
const MID = W / 2
/** Where the cup stands and how big it is: the defaults, moved and scaled by [LAYOUT]. */
const CX0 = W / 2
// The user's design of 19 Dec, baked in: cup 87 pt higher and 1.11× bigger, dash 58 pt higher
// (was 676, 27 px/cm and 392). Same numbers in the native CupRenderer.kt.
const BASE_Y0 = 589
const S0 = 29.97 // px per cm
const DASH_TOP0 = 334
let CX = CX0
let BASE_Y = BASE_Y0
let S = S0
/** Drop sprites: base radius (px) and the pre-rendered stretch factors. */
const DROP_R = 10
const DROP_STRETCH = [1, 1.3, 1.7, 2.4]
/** Water over the lip: [cm over the rim, line width px, alpha] per layer. */
const LIP_LAYERS = [[0, 4, 0.4], [0.1, 6, 0.4], [0.2, 8, 0.85]] as const
const TILT = (38 * Math.PI) / 180
const SIN = Math.sin(TILT)
const COS = Math.cos(TILT)
let DASH_TOP = DASH_TOP0

// Water mesh (polar)
const NR = 18
const NA = 96
/** Depth bands for painting the surface back to front. */
const BANDS = 8

/**
 * The cup, water and dashboard colours. Mutable: the preview's design panel
 * (ui/design.ts) changes them live; call Renderer.restyle() after.
 */
export const C = {
  ink: '#1b2233',
  deep: '#3f8fcf',
  mid: '#6db4e8',
  light: '#9dd5f5',
  edge: '#4f9dd8',
  shine: '#e9f8ff',
  cupLight: '#fbf7ef',
  cup: '#eee5d5',
  cupShade: '#d8ccb6',
  cupShade2: '#c8b99f',
  accent: '#e0603f',
  cupInsideTop: '#e6dcc9',
  cupInsideMid: '#cfc1a8',
  cupInsideBottom: '#b9aa8f',
  dashTop: '#1d2330',
  dashMid: '#141924',
  dashBottom: '#0b0e15',
  console: '#1e2330',
  holderTrimTop: '#2b3243',
  holderTrimBottom: '#171b26',
  holderWellTop: '#010204',
  holderWellBottom: '#0b0e16',
  waterline: '#e9f8ff',
}
export const DEFAULT_C = { ...C }

/** The Settings switch: the sky, road and windscreen behind the dash, on unless turned off. */
const SCENERY_KEY = 'mizu.scenery'
export const scenery = {
  get on() { return localStorage.getItem(SCENERY_KEY) !== '0' },
  set on(v: boolean) { localStorage.setItem(SCENERY_KEY, v ? '1' : '0') },
}

/** Moves and sizes for the scene, in scene points (393 across) and a size factor. */
export const LAYOUT = { cupX: 0, cupY: 0, cupScale: 1, dashY: 0 }
export const DEFAULT_LAYOUT = { ...LAYOUT }
function applyLayout() {
  CX = CX0 + LAYOUT.cupX
  BASE_Y = BASE_Y0 + LAYOUT.cupY
  S = S0 * LAYOUT.cupScale
  DASH_TOP = DASH_TOP0 + LAYOUT.dashY
}

type Pt = [number, number]

export class Renderer {
  private ctx: CanvasRenderingContext2D
  private wctx: CanvasRenderingContext2D
  private wcanvas: HTMLCanvasElement
  private dpr = 1
  /** CSS px per scene point: the screen's width / 393. */
  private zoom = 1
  private ox = 0
  private oy = 0
  // mesh buffers
  private sx = new Float32Array((NR + 1) * NA)
  private sy = new Float32Array((NR + 1) * NA)
  private wx = new Float32Array((NR + 1) * NA)
  private wy = new Float32Array((NR + 1) * NA)
  private wz = new Float32Array((NR + 1) * NA)
  /** Cup-floor ring in screen space (see-through mode), reused every frame. */
  private fx = new Float32Array(NA)
  private fy = new Float32Array(NA)
  private order = new Int32Array(0)
  /** Palette index per quad, in paint order, reused every frame. */
  private quadCol = new Uint8Array(NR * NA)
  private tiltU = 0
  private tiltV = 0
  private dash: CanvasGradient
  /** 0..1: scales camera shake and body motion (0 for reduced motion). */
  motion = 1
  /** See-through cup: clear plastic walls, the whole water body visible. */
  clear = false
  /** Vertical head-bob this frame, px. The water layer must move with it. */
  private shake = 0
  /** Cup silhouette in screen points, for hit testing. */
  private cupPath: Path2D | null = null
  private bodyPath: Path2D | null = null
  private hitCtx = document.createElement('canvas').getContext('2d')!

  get canvasEl() {
    return this.canvas
  }

  constructor(private canvas: HTMLCanvasElement) {
    this.ctx = canvas.getContext('2d')!
    this.wcanvas = document.createElement('canvas')
    this.wctx = this.wcanvas.getContext('2d')!
    this.resize()
    // Quads back to front (far side of the cup first)
    const quads: { q: number; key: number }[] = []
    for (let ri = 0; ri < NR; ri++)
      for (let ai = 0; ai < NA; ai++) {
        const r = (ri + 0.5) / NR, a = ((ai + 0.5) / NA) * Math.PI * 2
        quads.push({ q: ri * NA + ai, key: r * Math.sin(a) })
      }
    this.order = Int32Array.from(quads.sort((a, b) => b.key - a.key).map((q) => q.q))
    this.dash = this.dashGradient()
  }

  private dashGradient() {
    const g = this.ctx.createLinearGradient(0, DASH_TOP - 30, 0, H)
    g.addColorStop(0, C.dashTop)
    g.addColorStop(0.12, C.dashMid)
    g.addColorStop(1, C.dashBottom)
    return g
  }

  /** After changing [C] or [LAYOUT]: rebuild what was drawn from them once. */
  restyle() {
    applyLayout()
    this.dash = this.dashGradient()
    this.sprites = undefined
  }

  /**
   * Fit the scene to a device screen, in CSS px. The scene is always 393
   * points wide, so a wider screen zooms it, and the height in points follows
   * the screen's aspect: the dashboard simply runs further down.
   */
  setScreen(width: number, height: number, scale = 1) {
    this.zoom = width / W
    setSceneHeight(height / this.zoom)
    this.dash = this.dashGradient()
    this.dpr = 0 // force a resize
    this.resize(scale)
  }

  /**
   * Size the backing store to the screen's real pixels. `scale` is the CSS
   * scale applied to the phone frame, so one canvas px covers
   * devicePixelRatio × scale screen pixels.
   */
  resize(scale = 1) {
    // Canvas px per scene point
    const dpr = screenRatio(scale) * this.zoom
    if (dpr === this.dpr && this.canvas.height === Math.round(H * dpr)) return
    this.dpr = dpr
    for (const c of [this.canvas, this.wcanvas]) {
      c.width = Math.round(W * dpr)
      c.height = Math.round(H * dpr)
    }
  }

  private P(x: number, y: number, z: number): Pt {
    return [CX + x * S + this.ox, BASE_Y - z * COS * S - y * SIN * S + this.oy]
  }
  /**
   * P() split in two for hot loops: no array per point. Thousands of throwaway
   * [x, y] arrays a frame made the garbage collector run about once a second,
   * and each run dropped several frames.
   */
  private px(x: number) {
    return CX + x * S + this.ox
  }
  private py(y: number, z: number) {
    return BASE_Y - z * COS * S - y * SIN * S + this.oy
  }

  private ring(r: number, z: number, from: number, to: number, ctx = this.ctx, move = true, steps = 48) {
    for (let i = 0; i <= steps; i++) {
      const a = from + ((to - from) * i) / steps
      const x = this.px(r * Math.cos(a)), y = this.py(r * Math.sin(a), z)
      if (i === 0 && move) ctx.moveTo(x, y)
      else ctx.lineTo(x, y)
    }
  }

  draw(vehicle: Car, water: WaterModel, particles: Particles) {
    const ctx = this.ctx
    ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0)
    ctx.clearRect(0, 0, W, H)

    // Head bob from road texture
    const shake = vehicle.forces.az * 2.2 * this.motion
    this.shake = shake
    ctx.translate(0, shake)

    if (scenery.on) drawScenery(ctx, vehicle, DASH_TOP, this.motion)
    else {
      // Scenery off: a plain backdrop in the roof's colour (near black, or light grey by day)
      ctx.fillStyle = theme().roof
      ctx.fillRect(0, -10, W, H + 20)
    }
    this.drawDash()

    const holderR = water.radiusAt(Z_CONSOLE) + HOLDER_PAD
    this.drawHolder(holderR)

    this.drawDrops(particles.drops, true)

    this.drawCup(water, holderR)
    this.drawWater(water)
    if (this.clear) {
      this.drawGlassFront(water)
      // X-ray: the console still sits in front, but you can see the water through it
      this.drawConsole(holderR, 0.42)
    }
    this.drawRim(water)
    this.drawDrops(particles.drops, false)
  }

  /** Is a point (in scene points, 393 wide) on the cup? */
  hitCup(x: number, y: number) {
    return !!this.cupPath && this.hitCtx.isPointInPath(this.cupPath, x, y)
  }

  private drawDash() {
    const ctx = this.ctx
    ctx.fillStyle = this.dash
    ctx.beginPath()
    ctx.moveTo(-10, DASH_TOP + 22)
    ctx.quadraticCurveTo(MID, DASH_TOP - 34, W + 10, DASH_TOP + 22)
    ctx.lineTo(W + 10, H + 20)
    ctx.lineTo(-10, H + 20)
    ctx.closePath()
    ctx.fill()
    // Sky reflected along the dash lip
    ctx.strokeStyle = theme().dashLip
    ctx.lineWidth = 1.2
    ctx.beginPath()
    ctx.moveTo(-10, DASH_TOP + 23)
    ctx.quadraticCurveTo(MID, DASH_TOP - 33, W + 10, DASH_TOP + 23)
    ctx.stroke()
    // Vent slats
    ctx.strokeStyle = 'rgba(255,255,255,0.04)'
    ctx.lineWidth = 2
    for (let i = 0; i < 5; i++) {
      ctx.beginPath()
      ctx.moveTo(40, DASH_TOP + 40 + i * 6)
      ctx.lineTo(92, DASH_TOP + 37 + i * 6)
      ctx.moveTo(W - 40, DASH_TOP + 40 + i * 6)
      ctx.lineTo(W - 92, DASH_TOP + 37 + i * 6)
      ctx.stroke()
    }
  }

  private drawHolder(r: number) {
    const ctx = this.ctx
    const [x, y] = this.P(0, 0, Z_CONSOLE)
    // Raised trim around the opening
    const bez = 0.32 * S
    const trim = ctx.createLinearGradient(0, y - r * S * SIN - bez, 0, y + r * S * SIN + bez)
    trim.addColorStop(0, C.holderTrimTop)
    trim.addColorStop(1, C.holderTrimBottom)
    ctx.fillStyle = trim
    ctx.beginPath()
    ctx.ellipse(x, y, r * S + bez, (r * S + bez) * SIN, 0, 0, Math.PI * 2)
    ctx.fill()
    // Well, darkest at the far wall
    const g = ctx.createLinearGradient(0, y - r * S * SIN, 0, y + r * S * SIN)
    g.addColorStop(0, C.holderWellTop)
    g.addColorStop(1, C.holderWellBottom)
    ctx.fillStyle = g
    ctx.beginPath()
    ctx.ellipse(x, y, r * S, r * S * SIN, 0, 0, Math.PI * 2)
    ctx.fill()
    // Light catching the back edge of the trim
    ctx.strokeStyle = 'rgba(170, 190, 230, 0.22)'
    ctx.lineWidth = 1
    ctx.beginPath()
    ctx.ellipse(x, y, r * S + bez - 0.5, (r * S + bez - 0.5) * SIN, 0, Math.PI * 1.1, Math.PI * 1.9)
    ctx.stroke()
  }

  private drawCup(water: WaterModel, holderR: number) {
    const ctx = this.ctx
    const g = water.geometry
    const rT = g.rTop, rB = g.rBottom, Ht = g.height

    // Silhouette of the cone
    const body = new Path2D()
    {
      const p0 = this.P(-rT, 0, Ht)
      body.moveTo(p0[0], p0[1])
      const p1 = this.P(-rB, 0, 0)
      body.lineTo(p1[0], p1[1])
      for (let i = 0; i <= 40; i++) {
        const a = Math.PI + (Math.PI * i) / 40
        const p = this.P(rB * Math.cos(a), rB * Math.sin(a), 0)
        body.lineTo(p[0], p[1])
      }
      for (let i = 0; i <= 40; i++) {
        const a = (Math.PI * i) / 40
        const p = this.P(rT * Math.cos(a), rT * Math.sin(a), Ht)
        body.lineTo(p[0], p[1])
      }
      body.closePath()
    }

    this.cupPath = body
    this.bodyPath = body
    if (this.clear) {
      this.drawGlassBack(body, rB)
      return
    }
    ctx.save()
    ctx.clip(body)
    // Cel shading: light, base, two shadow steps
    const [lx] = this.P(-rT, 0, 0), [rx] = this.P(rT, 0, 0)
    const sh = ctx.createLinearGradient(lx, 0, rx, 0)
    sh.addColorStop(0, C.cup)
    sh.addColorStop(0.08, C.cup)
    sh.addColorStop(0.08, C.cupLight)
    sh.addColorStop(0.36, C.cupLight)
    sh.addColorStop(0.36, C.cup)
    sh.addColorStop(0.7, C.cup)
    sh.addColorStop(0.7, C.cupShade)
    sh.addColorStop(0.9, C.cupShade)
    sh.addColorStop(0.9, C.cupShade2)
    sh.addColorStop(1, C.cupShade2)
    ctx.fillStyle = sh
    ctx.fill(body)

    // A plain paper cup: no print. `band` shades where it sinks into the holder.
    const band = (z0: number, z1: number, color: string) => {
      ctx.fillStyle = color
      ctx.beginPath()
      this.ring(water.radiusAt(z0), z0, Math.PI, Math.PI * 2)
      this.ring(water.radiusAt(z1), z1, Math.PI * 2, Math.PI, ctx, false)
      ctx.closePath()
      ctx.fill()
    }

    // Paper seam
    ctx.strokeStyle = 'rgba(27, 34, 51, 0.12)'
    ctx.lineWidth = 1
    ctx.beginPath()
    const s0 = this.P(water.radiusAt(Ht) * Math.cos(4.05), water.radiusAt(Ht) * Math.sin(4.05), Ht)
    const s1 = this.P(water.radiusAt(0) * Math.cos(4.05), water.radiusAt(0) * Math.sin(4.05), 0)
    ctx.moveTo(s0[0], s0[1])
    ctx.lineTo(s1[0], s1[1])
    ctx.stroke()

    // Cel-shaded occlusion where the cup sinks into the holder: two hard steps
    band(Z_CONSOLE - 1, Z_CONSOLE + 0.95, 'rgba(27, 34, 51, 0.16)')
    band(Z_CONSOLE - 1, Z_CONSOLE + 0.45, 'rgba(27, 34, 51, 0.34)')

    // Cool rim light from the windscreen along the left edge
    const e0 = this.P(-rT, 0, Ht), e1 = this.P(-rB, 0, 0)
    ctx.strokeStyle = 'rgba(178, 205, 245, 0.75)'
    ctx.lineWidth = 3
    ctx.beginPath()
    ctx.moveTo(e0[0] + 1.6, e0[1])
    ctx.lineTo(e1[0] + 1.6, e1[1])
    ctx.stroke()
    ctx.restore()

    ctx.strokeStyle = C.ink
    ctx.lineWidth = 2.2
    ctx.lineJoin = 'round'
    ctx.stroke(body)
    this.drawConsole(holderR)
  }

  /** Console in front of the holder, hiding the bottom of the cup. */
  private drawConsole(holderR: number, alpha = 1) {
    const ctx = this.ctx
    ctx.save()
    ctx.globalAlpha = alpha
    ctx.fillStyle = this.dash
    ctx.beginPath()
    const pl = this.P(-holderR, 0, Z_CONSOLE)
    ctx.moveTo(-10, pl[1])
    ctx.lineTo(pl[0], pl[1])
    this.ring(holderR, Z_CONSOLE, Math.PI, Math.PI * 2, ctx, false)
    ctx.lineTo(W + 10, pl[1])
    ctx.lineTo(W + 10, H + 20)
    ctx.lineTo(-10, H + 20)
    ctx.closePath()
    ctx.fill()
    // Front half of the trim, drawn over the cup
    ctx.fillStyle = C.console
    ctx.beginPath()
    this.ring(holderR, Z_CONSOLE, Math.PI, Math.PI * 2)
    this.ring(holderR + 0.32, Z_CONSOLE, Math.PI * 2, Math.PI, ctx, false)
    ctx.closePath()
    ctx.fill()
    ctx.strokeStyle = 'rgba(190, 205, 235, 0.2)'
    ctx.lineWidth = 1.5
    ctx.beginPath()
    this.ring(holderR + 0.3, Z_CONSOLE, Math.PI * 1.06, Math.PI * 1.94)
    ctx.stroke()
    ctx.restore()
  }

  /** Clear cup, back half: faint tinted plastic and the far wall's edges. */
  private drawGlassBack(body: Path2D, rB: number) {
    const ctx = this.ctx
    ctx.save()
    ctx.fillStyle = 'rgba(205, 225, 255, 0.07)'
    ctx.fill(body)
    // Far rim and floor seen through the front wall
    ctx.strokeStyle = 'rgba(215, 232, 255, 0.28)'
    ctx.lineWidth = 1.2
    ctx.beginPath()
    this.ring(rB, 0, 0, Math.PI)
    ctx.stroke()
    ctx.beginPath()
    this.ring(rB, 0, Math.PI, Math.PI * 2)
    ctx.stroke()
    ctx.restore()
  }

  /** Clear cup, front half: gloss streaks and the outline, drawn over the water. */
  private drawGlassFront(water: WaterModel) {
    const ctx = this.ctx
    const body = this.bodyPath!
    const g = water.geometry
    ctx.save()
    ctx.clip(body)
    // Two vertical reflections of the windscreen on the curved front wall
    const streak = (a: number, width: number, alpha: number) => {
      const t0 = this.P(g.rTop * Math.cos(a), g.rTop * Math.sin(a), g.height)
      const b0 = this.P(g.rBottom * Math.cos(a), g.rBottom * Math.sin(a), 0)
      const grad = ctx.createLinearGradient(0, t0[1], 0, b0[1])
      grad.addColorStop(0, `rgba(235, 245, 255, ${alpha})`)
      grad.addColorStop(1, `rgba(235, 245, 255, ${alpha * 0.25})`)
      ctx.strokeStyle = grad
      ctx.lineWidth = width
      ctx.lineCap = 'round'
      ctx.beginPath()
      ctx.moveTo(t0[0], t0[1])
      ctx.lineTo(b0[0], b0[1])
      ctx.stroke()
    }
    streak(Math.PI * 1.22, 7, 0.32)
    streak(Math.PI * 1.32, 2.5, 0.42)
    streak(Math.PI * 1.8, 3, 0.16)
    ctx.restore()

    ctx.strokeStyle = 'rgba(220, 236, 255, 0.6)'
    ctx.lineWidth = 1.4
    ctx.lineJoin = 'round'
    ctx.stroke(body)
  }

  private drawWater(water: WaterModel) {
    const g = water.geometry
    const ctx = this.ctx
    const w = this.wctx
    const cap = g.height + 0.3

    // Opening (inner wall)
    const [ox, oy] = this.P(0, 0, g.height)
    const rIn = g.rTop - 0.1
    const opening = new Path2D()
    opening.ellipse(ox, oy, rIn * S, rIn * S * SIN, 0, 0, Math.PI * 2)
    const inner = ctx.createLinearGradient(0, oy - rIn * S * SIN, 0, oy + rIn * S * SIN)
    inner.addColorStop(0, C.cupInsideTop)
    inner.addColorStop(0.5, C.cupInsideMid)
    inner.addColorStop(1, C.cupInsideBottom)
    ctx.fillStyle = inner
    if (!this.clear) ctx.fill(opening)

    // Mesh vertices
    const { sx, sy, wx, wy, wz } = this
    for (let ri = 0; ri <= NR; ri++) {
      const r = ri / NR
      for (let ai = 0; ai < NA; ai++) {
        const a = (ai / NA) * Math.PI * 2
        const u = r * Math.cos(a), v = r * Math.sin(a)
        const z = Math.min(cap, water.level + water.height(u * 0.97, v * 0.97))
        const rr = water.radiusAt(z) * r
        const i = ri * NA + ai
        wx[i] = rr * Math.cos(a)
        wy[i] = rr * Math.sin(a)
        wz[i] = z
        sx[i] = this.px(wx[i])
        sy[i] = this.py(wy[i], z)
      }
    }

    // The water layer gets the same head-bob as the main canvas, so it stays in the cup.
    // Only the cup's box is cleared and copied: the layer is screen-sized, the water isn't.
    w.setTransform(this.dpr, 0, 0, this.dpr, 0, this.shake * this.dpr)
    const box = this.cupBox(water)
    w.clearRect(box.x, box.y, box.w, box.h)
    w.lineJoin = 'round'
    w.lineWidth = 0.9

    if (this.clear) this.drawWaterBody(water, box)

    // Base fill under the quads
    w.fillStyle = C.mid
    w.beginPath()
    for (let ai = 0; ai < NA; ai++) {
      const i = NR * NA + ai
      ai ? w.lineTo(sx[i], sy[i]) : w.moveTo(sx[i], sy[i])
    }
    w.closePath()
    w.fill()

    // Light from upper left, slightly behind
    const L = [-0.42, 0.5, 0.76]
    const Ln = Math.hypot(L[0], L[1], L[2])
    // Shade only the waves: the bulk tilt is already visible in the geometry
    const R0 = water.radiusAt(water.level)
    const tx = (water.height(0.9, 0) - water.height(-0.9, 0)) / 1.8 / R0
    const ty = (water.height(0, 0.9) - water.height(0, -0.9)) / 1.8 / R0
    const pl = Math.hypot(tx, ty, 1)
    const flat = (-tx * L[0] - ty * L[1] + L[2]) / pl / Ln
    this.tiltU = tx * R0
    this.tiltV = ty * R0

    // 1) Shade every quad. 2) Paint back to front in depth bands; inside a band,
    // one path per colour. Same-coloured opaque quads in one path look identical
    // to painting them one by one, but cost one fill instead of hundreds.
    // (Stroking each quad to hide seams cost ~12 ms of GPU per frame; quads in
    // one path share edges, so there are no seams.)
    // 3) Mid-coloured quads match the base fill, so they only matter where they hide
    // another quad: where the surface folds over itself on screen. A fold shows up as
    // quads with opposite screen winding. Without one, mid quads are skipped, which
    // cuts most of the area rasterised.
    const { order, quadCol } = this
    const PAL = [C.mid, C.light, C.deep, C.edge]
    let pos = 0, neg = 0
    for (let k = 0; k < order.length; k++) {
      const q = order[k]
      const ri = (q / NA) | 0, ai = q % NA
      const a0 = ri * NA + ai
      const a1 = ri * NA + ((ai + 1) % NA)
      const b1 = (ri + 1) * NA + ((ai + 1) % NA)
      const b0 = (ri + 1) * NA + ai
      // Normal from the diagonals
      const d1x = wx[b1] - wx[a0], d1y = wy[b1] - wy[a0], d1z = wz[b1] - wz[a0]
      const d2x = wx[b0] - wx[a1], d2y = wy[b0] - wy[a1], d2z = wz[b0] - wz[a1]
      let nx = d1y * d2z - d1z * d2y
      let ny = d1z * d2x - d1x * d2z
      let nz = d1x * d2y - d1y * d2x
      const nl = Math.hypot(nx, ny, nz) || 1
      nx /= nl; ny /= nl; nz /= nl
      if (nz < 0) { nx = -nx; ny = -ny; nz = -nz }
      const lam = (nx * L[0] + ny * L[1] + nz * L[2]) / Ln - flat
      quadCol[k] = lam > 0.035 ? 1 : lam < -0.035 ? 2 : (ri + 0.5) / NR > 0.86 ? 3 : 0
      const area =
        sx[a0] * sy[a1] - sx[a1] * sy[a0] + sx[a1] * sy[b1] - sx[b1] * sy[a1] +
        sx[b1] * sy[b0] - sx[b0] * sy[b1] + sx[b0] * sy[a0] - sx[a0] * sy[b0]
      if (area > 0.02) pos++
      else if (area < -0.02) neg++
    }
    const folded = pos > 0 && neg > 0
    this.folded = folded
    const per = Math.ceil(order.length / BANDS)
    for (let b0i = 0; b0i < order.length; b0i += per) {
      const end = Math.min(order.length, b0i + per)
      for (let c = folded ? 0 : 1; c < 4; c++) {
        let any = false
        w.beginPath()
        for (let k = b0i; k < end; k++) {
          if (quadCol[k] !== c) continue
          const q = order[k]
          const ri = (q / NA) | 0, ai = q % NA
          const a0 = ri * NA + ai, a1 = ri * NA + ((ai + 1) % NA)
          const b1 = a1 + NA, b0 = a0 + NA
          w.moveTo(sx[a0], sy[a0])
          w.lineTo(sx[a1], sy[a1])
          w.lineTo(sx[b1], sy[b1])
          w.lineTo(sx[b0], sy[b0])
          w.closePath()
          any = true
        }
        if (any) {
          w.fillStyle = PAL[c]
          w.fill()
        }
      }
    }

    // Windscreen reflections: smooth shapes in cup space, bent by the local slope
    this.highlight(water, -0.12, 0.34, 0.5, 0.13, C.shine, 0.95)
    this.highlight(water, 0.05, 0.6, 0.3, 0.035, C.light, 0.9)
    this.highlight(water, 0.42, -0.42, 0.12, 0.05, C.light, 0.7)

    // Composite inside the opening (paper) or the whole cup (clear: it's all visible)
    ctx.save()
    if (!this.clear) ctx.clip(opening)
    ctx.globalAlpha = this.clear ? 0.9 : 0.93
    ctx.setTransform(1, 0, 0, 1, 0, 0)
    {
      const d = this.dpr, cw = this.wcanvas.width, ch = this.wcanvas.height
      const x0 = Math.max(0, Math.floor(box.x * d)), y0 = Math.max(0, Math.floor((box.y + this.shake) * d))
      const x1 = Math.min(cw, Math.ceil((box.x + box.w) * d)), y1 = Math.min(ch, Math.ceil((box.y + box.h + this.shake) * d))
      if (x1 > x0 && y1 > y0) ctx.drawImage(this.wcanvas, x0, y0, x1 - x0, y1 - y0, x0, y0, x1 - x0, y1 - y0)
    }
    ctx.restore()

    // Waterline: on the back wall, or all the way round when the cup is clear
    ctx.save()
    if (!this.clear) ctx.clip(opening)
    ctx.strokeStyle = C.waterline
    ctx.globalAlpha *= 0.9
    ctx.lineWidth = 1.6
    ctx.beginPath()
    let started = false
    for (let k = 0; k <= NA; k++) {
      const ai = k % NA
      const a = (ai / NA) * Math.PI * 2
      const i = NR * NA + ai
      if (this.clear || Math.sin(a) > -0.15) {
        started ? ctx.lineTo(sx[i], sy[i]) : ctx.moveTo(sx[i], sy[i])
        started = true
      } else started = false
    }
    ctx.stroke()
    ctx.restore()
  }

  /** Screen box (before head-bob) that holds everything drawn into the water layer. */
  private cupBox(water: WaterModel) {
    const g = water.geometry, pad = 0.4
    const [cx, top] = this.P(0, 0, g.height + 0.3)
    const [, bot] = this.P(0, 0, 0)
    const rx = (g.rTop + pad) * S
    const y0 = top - (g.rTop + pad) * S * SIN
    const y1 = bot + (g.rBottom + pad) * S * SIN
    return { x: cx - rx, y: y0, w: rx * 2, h: y1 - y0 }
  }

  /**
   * The side of the water column, seen through a clear wall: one strip per mesh
   * angle from the cup floor up to the live surface edge. Drawn into the water
   * layer before the surface, so the surface sits on top.
   */
  private drawWaterBody(water: WaterModel, box: { x: number; y: number; w: number; h: number }) {
    const w = this.wctx
    const { sx, sy } = this
    const rB = water.radiusAt(0)
    const { fx, fy } = this
    for (let ai = 0; ai < NA; ai++) {
      const a = (ai / NA) * Math.PI * 2
      fx[ai] = this.px(rB * Math.cos(a))
      fy[ai] = this.py(rB * Math.sin(a), 0)
    }
    const [lx, ly] = this.P(-water.geometry.rTop, 0, 0)
    const [rx] = this.P(water.geometry.rTop, 0, 0)
    const side = w.createLinearGradient(lx, 0, rx, 0)
    side.addColorStop(0, C.mid)
    side.addColorStop(0.3, C.edge)
    side.addColorStop(1, C.deep)
    // One path, one fill. Front and back strips overlap on screen, so every strip
    // is wound the same way (positive area); with the nonzero rule they then
    // add up instead of cancelling into holes.
    w.fillStyle = side
    w.beginPath()
    for (let ai = 0; ai < NA; ai++) {
      const bi = (ai + 1) % NA
      const t0 = NR * NA + ai, t1 = NR * NA + bi
      const area =
        (fx[ai] * fy[bi] - fx[bi] * fy[ai]) +
        (fx[bi] * sy[t1] - sx[t1] * fy[bi]) +
        (sx[t1] * sy[t0] - sx[t0] * sy[t1]) +
        (sx[t0] * fy[ai] - fx[ai] * sy[t0])
      if (area >= 0) {
        w.moveTo(fx[ai], fy[ai])
        w.lineTo(fx[bi], fy[bi])
        w.lineTo(sx[t1], sy[t1])
        w.lineTo(sx[t0], sy[t0])
      } else {
        w.moveTo(sx[t0], sy[t0])
        w.lineTo(sx[t1], sy[t1])
        w.lineTo(fx[bi], fy[bi])
        w.lineTo(fx[ai], fy[ai])
      }
      w.closePath()
    }
    w.fill()
    // Deeper water is darker; light near the surface. Applied once over the body only.
    const [, topY] = this.P(0, 0, water.level)
    const depth = w.createLinearGradient(0, topY, 0, ly + rB * S * SIN)
    depth.addColorStop(0, 'rgba(233, 248, 255, 0.18)')
    depth.addColorStop(0.25, 'rgba(233, 248, 255, 0)')
    depth.addColorStop(1, 'rgba(10, 40, 90, 0.42)')
    w.save()
    w.globalCompositeOperation = 'source-atop'
    w.fillStyle = depth
    // Only the cup's box: a full-layer source-atop pass touched ~3M device pixels a frame
    w.fillRect(box.x, box.y, box.w, box.h)
    w.restore()
  }

  private highlight(water: WaterModel, cu: number, cv: number, ru: number, rv: number, color: string, alpha: number) {
    const w = this.wctx
    const cap = water.geometry.height + 0.3
    const e = 0.04
    w.globalAlpha = alpha
    w.fillStyle = color
    w.beginPath()
    for (let i = 0; i <= 40; i++) {
      const t = (i / 40) * Math.PI * 2
      // Slightly crescent-shaped: flatten the lower edge
      let u = cu + ru * Math.cos(t)
      let v = cv + rv * Math.sin(t) * (Math.sin(t) < 0 ? 0.55 : 1)
      const gu = (water.height(u + e, v) - water.height(u - e, v)) / (2 * e) - this.tiltU
      const gv = (water.height(u, v + e) - water.height(u, v - e)) / (2 * e) - this.tiltV
      u -= gu * 0.6 + this.tiltU * 0.12
      v -= gv * 0.6 + this.tiltV * 0.12
      const r = Math.hypot(u, v)
      if (r > 0.96) { u *= 0.96 / r; v *= 0.96 / r }
      const z = Math.min(cap, water.level + water.height(u, v))
      const R = water.radiusAt(z)
      const x = this.px(u * R), y = this.py(v * R, z)
      i ? w.lineTo(x, y) : w.moveTo(x, y)
    }
    w.closePath()
    w.fill()
    w.globalAlpha = 1
  }

  private drawRim(water: WaterModel) {
    const ctx = this.ctx
    const g = water.geometry
    const [x, y] = this.P(0, 0, g.height)
    const rx = g.rTop * S, ry = g.rTop * S * SIN
    ctx.beginPath()
    ctx.ellipse(x, y, rx, ry, 0, 0, Math.PI * 2)
    if (this.clear) {
      // Thin moulded plastic lip
      ctx.strokeStyle = 'rgba(27, 34, 51, 0.55)'
      ctx.lineWidth = 4
      ctx.stroke()
      ctx.strokeStyle = 'rgba(232, 243, 255, 0.85)'
      ctx.lineWidth = 2
      ctx.stroke()
    } else {
      ctx.strokeStyle = C.ink
      ctx.lineWidth = 7
      ctx.stroke()
      ctx.strokeStyle = C.cupLight
      ctx.lineWidth = 4
      ctx.stroke()
    }
    // Rolled lip highlight on the near edge
    if (!this.clear) {
      ctx.beginPath()
      ctx.ellipse(x, y + 0.8, rx, ry, 0, Math.PI * 0.15, Math.PI * 0.85)
      ctx.strokeStyle = C.cupShade
      ctx.lineWidth = 1.4
      ctx.stroke()
    }

    // Water running over the lip: contiguous runs as smooth arcs, in three layers
    // (more water over the lip = wider and more opaque), instead of 72 separate beads
    const H = g.height, over = this.overLip, N = over.length
    let any = false
    for (let s = 0; s < N; s++) {
      const phi = (s / N) * Math.PI * 2
      over[s] = water.level + water.height(Math.cos(phi) * 0.97, Math.sin(phi) * 0.97) - H
      if (over[s] > 0) any = true
    }
    if (!any) return
    ctx.lineCap = 'round'
    const half = Math.PI / N
    for (const [thr, width, alpha] of LIP_LAYERS) {
      // Start the walk on a dry sample so runs never wrap; all wet means a full ring
      let start = -1
      for (let s = 0; s < N; s++) if (over[s] <= thr) { start = s; break }
      ctx.beginPath()
      let drawn = false
      if (start < 0) {
        ctx.ellipse(x, y, rx, ry, 0, 0, Math.PI * 2)
        drawn = true
      } else {
        let runFrom = -1
        for (let k = 1; k <= N; k++) {
          const s = (start + k) % N
          const wet = over[s] > thr && k < N
          if (wet && runFrom < 0) runFrom = start + k
          if (!wet && runFrom >= 0) {
            // Samples runFrom .. start+k-1 (unwrapped indices); screen angle is -phi
            const a0 = -((start + k - 1) / N) * Math.PI * 2 - half
            const a1 = -(runFrom / N) * Math.PI * 2 + half
            ctx.moveTo(x + rx * Math.cos(a0), y + ry * Math.sin(a0))
            ctx.ellipse(x, y, rx, ry, 0, a0, a1)
            runFrom = -1
            drawn = true
          }
        }
      }
      if (!drawn) continue
      ctx.strokeStyle = `rgba(157, 213, 245, ${alpha})`
      ctx.lineWidth = width
      ctx.stroke()
    }
    ctx.lineCap = 'butt'
  }

  /**
   * Drops behind the cup (y > 0) or in front of it, drawn as pre-rendered sprites.
   * Rasterising hundreds of small outlined ellipses every frame cost the GPU ~8 ms
   * at the 500-drop cap; drawImage of tiny sprites costs almost nothing.
   */
  private drawDrops(drops: Drop[], behind: boolean) {
    const ctx = this.ctx
    const sp = this.dropSprites()
    const m = ctx.getTransform()
    // Splats lie on the dash, under anything in the air: draw them first
    for (const d of drops) {
      if (d.mode !== DropMode.Splat || d.y > 0 !== behind) continue
      const x = this.px(d.x), y = this.py(d.y, d.z)
      const r = Math.max(1.1, d.size * S)
      const k = r / DROP_R
      ctx.globalAlpha = Math.min(1, d.life * 1.6) * 0.75
      ctx.drawImage(sp.splat, x - sp.splatW * k / 2, y - sp.splatH * k / 2, sp.splatW * k, sp.splatH * k)
    }
    ctx.globalAlpha = 1
    // Flying drops and runners, stretched along their screen-space velocity
    let moved = false
    for (const d of drops) {
      if (d.mode === DropMode.Splat || d.y > 0 !== behind) continue
      if (d.mode === DropMode.Runner && d.y > 0) continue
      const x = this.px(d.x), y = this.py(d.y, d.z)
      const r = Math.max(1.1, d.size * S)
      const air = d.mode === DropMode.Air
      const vx = d.vx * S, vy = -d.vz * COS * S - d.vy * SIN * S
      const stretch = air ? Math.min(2.4, 1 + Math.hypot(vx, vy) / 900) : 1.3
      const ang = air ? Math.atan2(vy, vx) : Math.PI / 2
      // Nearest pre-rendered stretch
      let si = 0
      for (let i = 1; i < DROP_STRETCH.length; i++)
        if (Math.abs(DROP_STRETCH[i] - stretch) < Math.abs(DROP_STRETCH[si] - stretch)) si = i
      const img = sp.air[si], k = r / DROP_R
      const w = img.width / sp.res, h = img.height / sp.res
      ctx.setTransform(m.a, m.b, m.c, m.d, m.e, m.f)
      ctx.translate(x, y)
      ctx.rotate(ang)
      ctx.drawImage(img, (-w * k) / 2, (-h * k) / 2, w * k, h * k)
      moved = true
    }
    if (moved) ctx.setTransform(m)
  }

  private overLip = new Float32Array(72)
  /** Did the last frame's surface fold over itself on screen? (diagnostics) */
  folded = false
  private sprites?: { res: number; splat: HTMLCanvasElement; splatW: number; splatH: number; air: HTMLCanvasElement[] }

  /** Drop sprites at radius DROP_R, rendered once per pixel ratio. */
  private dropSprites() {
    const res = this.dpr * 1.5
    if (this.sprites?.res === res) return this.sprites
    const R = DROP_R
    const make = (w: number, h: number, draw: (g: CanvasRenderingContext2D) => void) => {
      const c = document.createElement('canvas')
      c.width = Math.ceil(w * res)
      c.height = Math.ceil(h * res)
      const g = c.getContext('2d')!
      g.scale(res, res)
      g.translate(w / 2, h / 2)
      draw(g)
      return c
    }
    const splatW = 2 * R + 2, splatH = 2 * R * SIN + 2
    const splat = make(splatW, splatH, (g) => {
      g.fillStyle = C.edge
      g.beginPath()
      g.ellipse(0, 0, R, R * SIN, 0, 0, Math.PI * 2)
      g.fill()
      g.fillStyle = C.light
      g.beginPath()
      g.ellipse(-R * 0.25, -R * SIN * 0.25, R * 0.35, R * SIN * 0.3, 0, 0, Math.PI * 2)
      g.fill()
    })
    // Outline about 1 px on a typical (r ≈ 5 px) drop
    const air = DROP_STRETCH.map((st) =>
      make(2 * R * st + 4, 2 * R + 4, (g) => {
        g.fillStyle = C.mid
        g.strokeStyle = C.ink
        g.lineWidth = R / 5
        g.beginPath()
        g.ellipse(0, 0, R * st, R, 0, 0, Math.PI * 2)
        g.fill()
        g.stroke()
        g.fillStyle = C.shine
        g.beginPath()
        g.arc(-R * 0.2, -R * 0.35, R * 0.32, 0, Math.PI * 2)
        g.fill()
      }),
    )
    this.sprites = { res, splat, splatW, splatH, air }
    return this.sprites
  }

}
