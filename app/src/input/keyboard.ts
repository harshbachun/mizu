export type Action = 'throttle' | 'brake' | 'left' | 'right' | 'crest' | 'dip' | 'reset'
type Held = 'throttle' | 'brake' | 'left' | 'right'
type Pulse = 'crest' | 'dip' | 'reset'

/** Digital key state. */
export interface KeyState {
  throttle: boolean
  brake: boolean
  left: boolean
  right: boolean
}

/** What the driver is asking for, analog. Keys give 0 or 1; a controller gives anything between. */
export interface DriverInput {
  /** 0..1 */
  throttle: number
  /** 0..1 */
  brake: number
  /** -1 (left) .. 1 (right) */
  steer: number
}

/** Something that adds analog input each frame, such as a gamepad. */
export interface InputSource {
  poll(into: DriverInput, controls: Controls): void
}

const KEYS: Record<string, Action> = {
  KeyW: 'throttle', ArrowUp: 'throttle',
  KeyS: 'brake', ArrowDown: 'brake',
  KeyA: 'left', ArrowLeft: 'left',
  KeyD: 'right', ArrowRight: 'right',
  KeyR: 'crest',
  KeyF: 'dip',
  Space: 'reset',
}

const HELD = new Set<Action>(['throttle', 'brake', 'left', 'right'])
/** Sources that report held actions for display only; their amount comes through poll(). */
const ANALOG = new Set(['pad'])

/**
 * Turns keys (and on-screen key caps) into driver input. Held actions are
 * read each physics step; pulses fire once per press.
 */
export class Controls {
  readonly keys: KeyState = { throttle: false, brake: false, left: false, right: false }
  /** Combined analog input, refreshed by poll() once per frame. */
  readonly state: DriverInput = { throttle: 0, brake: 0, steer: 0 }
  private extra: InputSource[] = []
  /** Actions currently pressed, for the on-screen legend. */
  readonly active = new Set<Action>()
  private sources = new Map<Action, Set<string>>()
  private handlers: Record<Pulse, (() => void)[]> = { crest: [], dip: [], reset: [] }

  constructor(target: Window) {
    target.addEventListener('keydown', (e) => {
      const a = KEYS[e.code]
      if (!a || e.metaKey || e.ctrlKey) return
      e.preventDefault()
      if (e.repeat) return
      this.press(a, e.code)
    })
    target.addEventListener('keyup', (e) => {
      const a = KEYS[e.code]
      if (a) this.release(a, e.code)
    })
    target.addEventListener('blur', () => this.releaseAll())
  }

  add(source: InputSource) {
    this.extra.push(source)
  }

  /** Merge keys with any other sources into `state`. */
  poll() {
    const k = this.keys, s = this.state
    s.throttle = k.throttle ? 1 : 0
    s.brake = k.brake ? 1 : 0
    s.steer = (k.right ? 1 : 0) - (k.left ? 1 : 0)
    for (const src of this.extra) src.poll(s, this)
    s.steer = Math.max(-1, Math.min(1, s.steer))
  }

  /** Fire a one-shot action (crest, dip, reset) from any source. */
  pulse(p: Pulse) {
    this.handlers[p].forEach((fn) => fn())
  }

  on(pulse: Pulse, fn: () => void) {
    this.handlers[pulse].push(fn)
  }

  press(a: Action, source = 'ui') {
    let s = this.sources.get(a)
    if (!s) this.sources.set(a, (s = new Set()))
    const wasDown = s.size > 0
    s.add(source)
    this.active.add(a)
    // Analog sources set their own amount in poll(); only digital ones drive keys
    if (HELD.has(a)) this.keys[a as Held] = this.drives(s)
    else if (!wasDown) this.pulse(a as Pulse)
  }

  private drives(s: Set<string>) {
    for (const src of s) if (!ANALOG.has(src)) return true
    return false
  }

  release(a: Action, source = 'ui') {
    const s = this.sources.get(a)
    s?.delete(source)
    if (HELD.has(a)) this.keys[a as Held] = !!s && this.drives(s)
    if (s && s.size > 0) return
    this.active.delete(a)
  }

  releaseAll() {
    for (const a of [...this.active]) {
      this.sources.get(a)?.clear()
      this.release(a)
    }
  }
}
