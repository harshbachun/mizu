/**
 * Mizu's warning chime: two soft tones, high then low (B5 → G5), played when
 * water spills and, repeating, while the car is over the speed limit. An
 * original sound made in code, the same as the native app's `Chime.kt`.
 */

/** The gauge turns red and the chime starts here, km/h. */
export const SPEED_LIMIT = 110
/** Over the limit until the speed drops below this, so it doesn't flicker on and off at 110. */
export const SPEED_CLEAR = 107
/** Seconds between chimes while over the limit. */
export const CHIME_EVERY = 1.2

/** The two notes: frequency (Hz) and start (s). */
export const CHIME_NOTES = [
  { hz: 987.77, at: 0 },
  { hz: 783.99, at: 0.22 },
]
/** Each note fades over this long (s); the whole chime is about 0.8 s. */
export const CHIME_DECAY = 0.6

/**
 * Over-the-limit warning: chimes as the speed reaches the limit, then every
 * CHIME_EVERY seconds until it drops below SPEED_CLEAR. Unknown speed (NaN) counts as under.
 */
export class SpeedWarning {
  over = false
  private wait = 0

  /** `kmh` as shown on the gauge; `dt` in seconds. True when a chime should play now. */
  step(kmh: number, dt: number): boolean {
    if (!Number.isFinite(kmh) || kmh < SPEED_CLEAR) {
      this.over = false
      return false
    }
    if (!this.over) {
      if (kmh < SPEED_LIMIT) return false
      this.over = true
      this.wait = 0
    }
    this.wait -= dt
    if (this.wait > 0) return false
    this.wait = CHIME_EVERY
    return true
  }
}

const KEY = 'mizu.sounds'
let ctx: AudioContext | null = null

/** The Settings switch: on unless turned off. */
export const sounds = {
  get on() { return localStorage.getItem(KEY) !== '0' },
  set on(v: boolean) { localStorage.setItem(KEY, v ? '1' : '0') },
}

/**
 * Browsers only start audio after the user has touched the page: make the
 * context on the first touch or key so later chimes can play.
 */
export function unlockAudio() {
  const go = () => {
    ctx ??= new AudioContext()
    if (ctx.state === 'suspended') void ctx.resume()
  }
  window.addEventListener('pointerdown', go, { capture: true })
  window.addEventListener('keydown', go, { capture: true })
}

/** Play the chime, if sounds are on, the page is showing and audio is unlocked. */
export function chime() {
  if (!sounds.on || document.hidden || !ctx || ctx.state !== 'running') return
  const t0 = ctx.currentTime + 0.01
  const out = ctx.createGain()
  out.gain.value = 0.35
  out.connect(ctx.destination)
  for (const n of CHIME_NOTES) {
    const t = t0 + n.at
    const env = ctx.createGain()
    env.gain.setValueAtTime(0, t)
    env.gain.linearRampToValueAtTime(1, t + 0.006)
    env.gain.exponentialRampToValueAtTime(0.001, t + CHIME_DECAY)
    env.connect(out)
    // A pure tone with a quiet octave above: soft and clear, not a buzzer
    for (const [mult, level] of [[1, 1], [2, 0.12]] as const) {
      const osc = ctx.createOscillator()
      osc.frequency.value = n.hz * mult
      const g = ctx.createGain()
      g.gain.value = level
      osc.connect(g).connect(env)
      osc.start(t)
      osc.stop(t + CHIME_DECAY + 0.05)
    }
  }
}
