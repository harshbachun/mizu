import type { Controls } from '../input/keyboard'
import type { GamepadInput } from '../input/gamepad'
import { onTheme } from '../render/theme'
import { screenRatio } from '../render/pixels'
import type { Calibration } from '../sim/calibration'
import type { Forces, WaterModel } from '../sim/types'
import type { Particles } from '../sim/particles'
import { buzz, HAPTIC } from './haptics'
import { chime, SPEED_LIMIT } from './chime'

/** A spill episode lasts until this long (s) after the last drop leaves; the log uses the same window. */
export const SPILL_HOLD = 0.9

type State = 'steady' | 'slosh' | 'spill' | 'float' | 'calibrate' | 'calibrated'
const LABEL: Record<State, string> = {
  steady: 'Steady', slosh: 'Sloshing', spill: 'Spilling', float: 'Floating', calibrate: 'Calibrating', calibrated: 'Calibrated',
}

/** Full scale of the speed gauge, km/h: the car's top speed (50 m/s). */
const SPEEDO_MAX = 180
/** From this speed (km/h) the gauge glows red. */
const SPEEDO_RED = SPEED_LIMIT

/**
 * The small amount of interface around the cup: title pill (opens Settings),
 * speed gauge, g-meter, water left. While driving, the controls dim and ignore
 * taps (`.screen.driving`), as in the native app.
 */
export class Hud {
  private screen = document.querySelector<HTMLElement>('.screen')!
  private titleBtn = document.getElementById('titleBtn')!
  private waterEl = document.getElementById('water')!
  private speedEl = document.getElementById('speed')!
  private speedShown = -1
  private speedo = document.getElementById('speedo')!
  private speedArc = document.getElementById('speedArc')!
  private vignette = document.getElementById('vignette')!
  private legendItems = [...document.querySelectorAll<HTMLLIElement>('#legend li[data-action]')]
  private g: CanvasRenderingContext2D
  private state: State = 'steady'
  private waterShown = -1
  /** g-meter trail as a ring buffer, plus what was drawn last (to skip identical redraws). */
  private trailX = new Float32Array(18)
  private trailY = new Float32Array(18)
  private trailHead = 0
  private still = 0
  private meterKey = ''
  // Displayed water %, driven by a critically damped spring (response 0.4 s)
  private waterValue = 100
  private waterVel = 0
  private last = performance.now()
  /** When the shown state last matched the true one (ms). */
  private differsSince = 0
  private reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)')

  private refill = document.getElementById('refill') as HTMLButtonElement
  private refillShown = false

  private calBar = document.getElementById('calBar')!
  /** Set by main: what the refill button does. */
  onRefill: () => void = () => {}
  /** Is the water spilling (until SPILL_HOLD after the last drop)? The log ends a spill when this turns false. */
  get spilling() { return this.state === 'spill' }
  /** Water visibly moving: sloshing or spilling. */
  get sloshing() { return this.state === 'slosh' || this.state === 'spill' }
  /** Set by main: told whenever the water's state changes (for the log). */
  onState: (label: string) => void = () => {}

  constructor(private controls: Controls, pad: GamepadInput, private calibration: Calibration) {
    onTheme((t) => { this.screen.dataset.theme = t.name; this.restyle() })
    // Commit on release (click); the press state shows instantly via :active.
    // Refill only refills the cup; Space / Reset also resets the car.
    this.refill.addEventListener('click', () => this.onRefill())
    const status = document.getElementById('padStatus')!
    pad.onChange((on) => {
      document.body.classList.toggle('has-pad', on)
      status.textContent = on ? 'Controller connected' : 'No controller'
    })

    const c = document.getElementById('gmeter') as HTMLCanvasElement
    this.g = c.getContext('2d')!
    this.resize()

    for (const li of this.legendItems) {
      const a = li.dataset.action as Parameters<Controls['press']>[0]
      const down = (e: PointerEvent) => { e.preventDefault(); li.setPointerCapture(e.pointerId); controls.press(a, 'pointer') }
      const up = () => controls.release(a, 'pointer')
      li.addEventListener('pointerdown', down)
      li.addEventListener('pointerup', up)
      li.addEventListener('pointercancel', up)
    }
  }

  /**
   * The g-meter's colours, from CSS variables on the card so each preview
   * device can theme it (the Android frame uses Material colours); the
   * defaults are the iPhone's. Call after the device or theme changes.
   */
  private meter = { line: 'rgba(255,255,255,0.16)', dot: '#9dd5f5', light: '#ffffff', fg2: 'rgba(255,255,255,0.6)', fg: 'rgba(255,255,255,0.92)', font: '-apple-system, "Segoe UI", system-ui, sans-serif' }
  private meterDefaults = { ...this.meter }
  restyle() {
    const cs = getComputedStyle(document.querySelector('.card')!)
    for (const k of Object.keys(this.meter) as (keyof Hud['meter'])[])
      this.meter[k] = cs.getPropertyValue(`--meter-${k}`).trim() || this.meterDefaults[k]
    this.meterKey = ''
  }

  /** Match the g-meter's backing store to the screen (see screenRatio). */
  resize(scale = 1) {
    const r = screenRatio(scale)
    const c = this.g.canvas
    const w = Math.round(120 * r)
    if (c.width === w) return
    c.width = w
    c.height = Math.round(60 * r)
    this.g.setTransform(c.width / 120, 0, 0, c.height / 60, 0, 0)
    this.meterKey = '' // the resize cleared it; force a redraw
  }

  /** `speed` is the car's speed in m/s; NaN when unknown (no GPS speed yet). */
  update(f: Forces, water: WaterModel, particles: Particles, speed: number) {
    // −2 stands for "unknown": shown as a dash with an empty arc
    const kmh = Number.isFinite(speed) ? Math.round(speed * 3.6) : -2
    if (kmh !== this.speedShown) {
      this.speedShown = kmh
      const known = kmh >= 0
      this.speedEl.textContent = known ? String(kmh) : '–'
      // The dial's arc runs 0..180 km/h (the car's top speed) over pathLength 100
      const p = known ? Math.min(1, kmh / SPEEDO_MAX) * 100 : 0
      this.speedArc.setAttribute('stroke-dasharray', `${p.toFixed(1)} 100`)
      this.speedo.setAttribute('aria-label', known ? `Speed ${kmh} km/h${kmh >= SPEEDO_RED ? ', fast' : ''}` : 'Speed unknown, waiting for GPS')
      this.speedo.classList.toggle('fast', kmh >= SPEEDO_RED)
    }

    let s: State = 'steady'
    const cal = this.calibration.phase
    this.calBar.style.width = `${this.calibration.progress * 100}%`
    this.titleBtn.classList.toggle('calibrating', cal === 'sampling')
    if (cal === 'sampling') s = 'calibrate'
    else if (cal === 'done') s = 'calibrated'
    else if (particles.sinceSpill < SPILL_HOLD) s = 'spill'
    else if (water.gEff < 0.55) s = 'float'
    else if (water.margin < 0.75) s = 'slosh'
    // Hysteresis: the label changes once the shown state has been wrong for 220 ms,
    // then shows whatever is true now. (Timing one candidate state instead let a
    // Sloshing/Steady flicker keep Spilling on screen for seconds.) Spilling shows at once.
    const now0 = performance.now()
    if (s === this.state) this.differsSince = now0
    const instant = s === 'spill' || s === 'calibrate' || s === 'calibrated'
    if (!instant && now0 - this.differsSince < 220) s = this.state
    if (s !== this.state) {
      // Haptic on the same frame the spill shows (only on devices that have one)
      if (s === 'spill') { buzz(HAPTIC.spill); chime() }
      this.state = s
      this.differsSince = now0
      this.onState(LABEL[s])
    }

    // Spring the readout towards the real value instead of jumping
    const now = performance.now()
    const dt = Math.min(0.05, (now - this.last) / 1000)
    this.last = now
    const target = water.fraction() * 100
    if (this.reduceMotion.matches) {
      this.waterValue = target
      this.waterVel = 0
    } else {
      const w = (2 * Math.PI) / 0.4
      this.waterVel += (w * w * (target - this.waterValue) - 2 * w * this.waterVel) * dt
      this.waterValue += this.waterVel * dt
    }
    const pct = Math.round(this.waterValue)
    if (pct !== this.waterShown) {
      this.waterShown = pct
      this.waterEl.textContent = String(pct)
    }

    const needsRefill = water.fraction() < 0.995
    if (needsRefill !== this.refillShown) {
      this.refillShown = needsRefill
      this.refill.classList.toggle('show', needsRefill)
      this.refill.tabIndex = needsRefill ? 0 : -1
    }

    this.vignette.style.opacity = String(Math.max(0, 1 - particles.sinceSpill / 0.6) * 0.9)

    for (const li of this.legendItems)
      li.classList.toggle('on', this.controls.active.has(li.dataset.action as never))

    this.drawMeter(f)
  }

  /** The car is moving: dim the controls (title pill, buttons, refill) so they don't draw the driver's eye. */
  setDriving(on: boolean) {
    this.screen.classList.toggle('driving', on)
    for (const el of this.screen.querySelectorAll<HTMLElement>('.control')) {
      if (on) el.setAttribute('aria-disabled', 'true')
      else el.removeAttribute('aria-disabled')
    }
  }

  private drawMeter(f: Forces) {
    const cx = 30, cy = 30, R = 25, FULL = 0.6
    // Dot shows where the water is pushed: opposite to the car's acceleration
    let px = (-f.ax / FULL) * R, py = (f.ay / FULL) * R
    const m = Math.hypot(px, py)
    if (m > R) { px *= R / m; py *= R / m }
    const bx = 78, top = 6, bot = 54, mid = (top + bot) / 2
    const y = Math.max(top, Math.min(bot, mid - f.az * (bot - top) / 2))
    const gText = (1 + f.az).toFixed(1)
    const light = f.az < -0.3

    // Trail: fixed ring buffer of the last TRAIL dot positions
    const T = this.trailX.length
    const moved = Math.abs(px - this.trailX[this.trailHead]) > 0.1 || Math.abs(py - this.trailY[this.trailHead]) > 0.1
    this.trailHead = (this.trailHead + 1) % T
    this.trailX[this.trailHead] = px
    this.trailY[this.trailHead] = py
    this.still = moved ? 0 : Math.min(T, this.still + 1)

    // Skip the redraw when nothing visible changed (the canvas sits on blurred glass,
    // so every redraw also costs a re-composite)
    const key = `${Math.round(px * 4)},${Math.round(py * 4)},${Math.round(y * 2)},${gText},${light}`
    if (key === this.meterKey && this.still >= T) return
    this.meterKey = key

    const g = this.g
    g.clearRect(0, 0, 120, 60)
    const pal = this.meter
    g.strokeStyle = pal.line
    g.lineWidth = 1
    g.beginPath()
    g.arc(cx, cy, R, 0, Math.PI * 2)
    g.moveTo(cx + R / 2, cy)
    g.arc(cx, cy, R / 2, 0, Math.PI * 2)
    g.moveTo(cx - R, cy); g.lineTo(cx + R, cy)
    g.moveTo(cx, cy - R); g.lineTo(cx, cy + R)
    g.stroke()

    for (let i = 1; i <= T; i++) {
      const k = (this.trailHead + i) % T
      g.fillStyle = pal.dot
      g.globalAlpha = ((i - 1) / T) * 0.35
      g.beginPath()
      g.arc(cx + this.trailX[k], cy + this.trailY[k], 2.5, 0, Math.PI * 2)
      g.fill()
    }
    g.globalAlpha = 1
    g.fillStyle = pal.dot
    g.beginPath()
    g.arc(cx + px, cy + py, 4, 0, Math.PI * 2)
    g.fill()

    // Vertical: effective gravity, 0 g to 2 g
    g.strokeStyle = pal.line
    g.lineCap = 'round'
    g.lineWidth = 4
    g.beginPath(); g.moveTo(bx, top); g.lineTo(bx, bot); g.stroke()
    g.strokeStyle = light ? pal.light : pal.dot
    g.beginPath(); g.moveTo(bx, mid); g.lineTo(bx, y); g.stroke()
    g.font = `600 10px ${pal.font}`
    g.textBaseline = 'middle'
    g.fillStyle = pal.fg2
    g.fillText('G', 90, top + 6)
    g.font = `600 13px ${pal.font}`
    g.fillStyle = pal.fg
    g.fillText(gText, 90, mid + 4)
    g.lineCap = 'butt'
  }
}
