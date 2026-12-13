import type { Action, Controls, DriverInput, InputSource } from './keyboard'

// Standard mapping (Xbox layout): https://w3c.github.io/gamepad/#remapping
const BTN = { A: 0, B: 1, X: 2, Y: 3, LB: 4, RB: 5, LT: 6, RT: 7, VIEW: 8, MENU: 9, UP: 12, DOWN: 13, LEFT: 14, RIGHT: 15 }
const STICK_DEADZONE = 0.12
const TRIGGER_DEADZONE = 0.04
/** Analog values above this light up the on-screen legend. */
const SHOW = 0.15

/** Remove the deadzone and rescale so the stick still reaches 1 at full lock. */
function shape(v: number, dz: number, curve = 1) {
  const a = Math.abs(v)
  if (a < dz) return 0
  return Math.sign(v) * Math.pow((a - dz) / (1 - dz), curve)
}

/**
 * Xbox (or any standard-mapping) controller.
 * Left stick steers, RT/LT are analog throttle and brake, A/RB crest, B/LB dip,
 * Menu or Y resets. The D-pad drives digitally like the keyboard.
 */
export class GamepadInput implements InputSource {
  index: number | null = null
  name = ''
  private down = new Set<Action>()
  private listeners: ((connected: boolean) => void)[] = []

  constructor() {
    window.addEventListener('gamepadconnected', (e) => this.attach(e.gamepad))
    window.addEventListener('gamepaddisconnected', (e) => {
      if (e.gamepad.index === this.index) this.detach()
    })
  }

  get connected() {
    return this.index !== null
  }

  onChange(fn: (connected: boolean) => void) {
    this.listeners.push(fn)
  }

  private attach(pad: Gamepad) {
    if (this.index !== null) return
    this.index = pad.index
    this.name = pad.id
    this.listeners.forEach((fn) => fn(true))
  }

  private detach() {
    this.index = null
    this.name = ''
    this.listeners.forEach((fn) => fn(false))
  }

  private pad(): Gamepad | null {
    const pads = navigator.getGamepads?.() ?? []
    if (this.index !== null) {
      const p = pads[this.index]
      if (p?.connected) return p
    }
    // Some browsers only expose a pad after a button press and never fire the event
    for (const p of pads) {
      if (p?.connected && p.mapping === 'standard') {
        if (this.index !== p.index) {
          this.index = null
          this.attach(p)
        }
        return p
      }
    }
    if (this.index !== null) this.detach()
    return null
  }

  poll(into: DriverInput, controls: Controls) {
    const p = this.pad()
    if (!p) {
      // Release whatever the pad held when it went away; otherwise nothing to do
      if (this.down.size) this.setAll(controls, new Set())
      return
    }
    const b = (i: number) => p.buttons[i]?.value ?? 0
    const pressed = (i: number) => !!p.buttons[i]?.pressed

    const steer = shape(p.axes[0] ?? 0, STICK_DEADZONE, 1.4)
    const throttle = shape(b(BTN.RT), TRIGGER_DEADZONE)
    const brake = shape(b(BTN.LT), TRIGGER_DEADZONE)

    into.throttle = Math.max(into.throttle, throttle)
    into.brake = Math.max(into.brake, brake)
    into.steer += steer

    const now = new Set<Action>()
    if (throttle > SHOW || pressed(BTN.UP)) now.add('throttle')
    if (brake > SHOW || pressed(BTN.DOWN)) now.add('brake')
    if (steer < -SHOW || pressed(BTN.LEFT)) now.add('left')
    if (steer > SHOW || pressed(BTN.RIGHT)) now.add('right')
    if (pressed(BTN.A) || pressed(BTN.RB)) now.add('crest')
    if (pressed(BTN.B) || pressed(BTN.LB)) now.add('dip')
    if (pressed(BTN.MENU) || pressed(BTN.Y)) now.add('reset')
    this.setAll(controls, now)

    // D-pad counts as full input, like the keyboard
    if (pressed(BTN.UP)) into.throttle = 1
    if (pressed(BTN.DOWN)) into.brake = 1
    if (pressed(BTN.LEFT)) into.steer -= 1
    if (pressed(BTN.RIGHT)) into.steer += 1
  }

  /**
   * Route button edges through Controls so pulses fire once per press and the
   * legend lights up. Held actions are set analog in poll(), so only the
   * legend and pulses depend on this.
   */
  private setAll(controls: Controls, now: Set<Action>) {
    for (const a of this.down) if (!now.has(a)) controls.release(a, 'pad')
    for (const a of now) if (!this.down.has(a)) controls.press(a, 'pad')
    this.down = now
  }

  /** A short rumble, when the controller supports it. */
  rumble(strong = 0.35, weak = 0.7, ms = 140) {
    const p = this.pad()
    const act = (p as (Gamepad & { vibrationActuator?: GamepadHapticActuator }) | null)?.vibrationActuator
    act?.playEffect?.('dual-rumble', { duration: ms, strongMagnitude: strong, weakMagnitude: weak }).catch(() => {})
  }
}
