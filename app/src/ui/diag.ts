/**
 * Diagnostics log: a timestamped list of what happened (state changes, spills,
 * calibration, input devices, slow frames, errors) plus live stats. Entries are
 * always recorded; the panel only touches the DOM while it is open.
 */
export type DiagKind = 'info' | 'event' | 'warn' | 'error'
interface Entry { t: number; kind: DiagKind; msg: string }

const CAP = 400
const FRAMES = 240
/** A frame this long (ms) gets logged; the pane runs at up to 240 Hz, so 40 ms is ~3 missed 60 Hz frames. */
const SLOW_MS = 40

export class Diag {
  private entries: Entry[] = []
  private t0 = performance.now()
  private frameMs = new Float32Array(FRAMES)
  private physMs = new Float32Array(FRAMES)
  private fi = 0
  private fn = 0
  private slowSince = -1e9
  private slowMuted = 0
  private hidden = false
  private statsAt = 0

  private panel = document.getElementById('diagPanel')!
  private list = document.getElementById('diagLog')!
  private statsEl = document.getElementById('diagStats')!
  private copyBtn = document.getElementById('diagCopy') as HTMLButtonElement
  open = false

  /** Set by main: the live numbers shown at the top of the panel. */
  stats: () => [string, string][] = () => []
  /** Set by main: told about every entry (the drive recorder keeps them with the drive). */
  onEntry: (line: string) => void = () => {}
  /** Set by main: told when the panel opens or closes. */
  onToggle: (open: boolean) => void = () => {}

  constructor() {
    document.getElementById('diagClose')!.addEventListener('click', () => this.toggle(false))
    document.getElementById('diagClear')!.addEventListener('click', () => {
      this.entries = []
      this.list.replaceChildren()
      this.log('Log cleared', 'info')
    })
    this.copyBtn.addEventListener('click', () => this.copy())

    window.addEventListener('error', (e) => this.log(`${e.message} (${short(e.filename)}:${e.lineno})`, 'error'))
    window.addEventListener('unhandledrejection', (e) => this.log(`Unhandled rejection: ${String(e.reason)}`, 'error'))
    document.addEventListener('visibilitychange', () => {
      this.hidden = document.hidden
      this.log(document.hidden ? 'Page hidden (frames pause)' : 'Page visible', 'info')
    })
  }

  log(msg: string, kind: DiagKind = 'event') {
    const e = { t: performance.now(), kind, msg }
    this.entries.push(e)
    if (this.entries.length > CAP) this.entries.shift()
    this.onEntry(`${clock(new Date())}  ${kind.padEnd(5)}  ${msg}`)
    if (!this.open) return
    const stick = this.list.scrollTop + this.list.clientHeight >= this.list.scrollHeight - 8
    this.list.append(this.row(e))
    while (this.list.childElementCount > CAP) this.list.firstElementChild!.remove()
    if (stick) this.list.scrollTop = this.list.scrollHeight
  }

  /** Call once per rendered frame: time since the last frame and the physics time inside it, ms. */
  frame(dt: number, phys: number) {
    this.frameMs[this.fi] = dt
    this.physMs[this.fi] = phys
    this.fi = (this.fi + 1) % FRAMES
    if (this.fn < FRAMES) this.fn++

    // Slow frames: log the first, then at most one line per 2 s with a count of the rest
    if (dt > SLOW_MS && !this.hidden && this.fn > 30) {
      const now = performance.now()
      if (now - this.slowSince > 2000) {
        const more = this.slowMuted ? ` (+${this.slowMuted} more since last)` : ''
        this.log(`Slow frame ${dt.toFixed(0)} ms${more}`, 'warn')
        this.slowSince = now
        this.slowMuted = 0
      } else this.slowMuted++
    }

    if (this.open && performance.now() - this.statsAt > 250) this.renderStats()
  }

  toggle(on = !this.open) {
    if (on === this.open) return
    this.open = on
    this.panel.hidden = !on
    this.onToggle(on)
    if (on) {
      this.list.replaceChildren(...this.entries.map((e) => this.row(e)))
      this.list.scrollTop = this.list.scrollHeight
      this.renderStats()
    }
  }

  /** Frame-time summary over the last few seconds. */
  timing() {
    const n = this.fn
    if (!n) return { fps: 0, mean: 0, p95: 0, worst: 0, phys: 0 }
    const f = Array.from(this.frameMs.subarray(0, n)).sort((a, b) => a - b)
    let sum = 0, ps = 0
    for (let i = 0; i < n; i++) { sum += this.frameMs[i]; ps += this.physMs[i] }
    const mean = sum / n
    return { fps: 1000 / mean, mean, p95: f[Math.min(n - 1, Math.floor(n * 0.95))], worst: f[n - 1], phys: ps / n }
  }

  text() {
    const head = [`Mizu diagnostics, ${new Date().toISOString()}`, navigator.userAgent, '']
    const stats = this.stats().map(([k, v]) => `${k}: ${v}`)
    const log = this.entries.map((e) => `${stamp(e.t - this.t0)}  ${e.kind.padEnd(5)}  ${e.msg}`)
    return [...head, ...stats, '', ...log].join('\n')
  }

  private async copy() {
    const text = this.text()
    try {
      await navigator.clipboard.writeText(text)
      this.flash('Copied')
    } catch {
      // Some embedded browsers block the async clipboard; fall back to a selection copy
      const ta = document.createElement('textarea')
      ta.value = text
      ta.setAttribute('readonly', '')
      ta.style.cssText = 'position:fixed;opacity:0;pointer-events:none'
      document.body.append(ta)
      ta.select()
      const ok = document.execCommand('copy')
      ta.remove()
      this.flash(ok ? 'Copied' : 'Copy failed')
    }
  }

  private flash(label: string) {
    this.copyBtn.textContent = label
    setTimeout(() => (this.copyBtn.textContent = 'Copy'), 1200)
  }

  private renderStats() {
    this.statsAt = performance.now()
    const rows = this.stats()
    // Reuse the dt/dd pairs; only text changes between updates
    if (this.statsEl.childElementCount !== rows.length * 2) {
      this.statsEl.replaceChildren(...rows.flatMap(() => [document.createElement('dt'), document.createElement('dd')]))
    }
    rows.forEach(([k, v], i) => {
      const dt = this.statsEl.children[i * 2], dd = this.statsEl.children[i * 2 + 1]
      if (dt.textContent !== k) dt.textContent = k
      if (dd.textContent !== v) dd.textContent = v
    })
  }

  private row(e: Entry) {
    const li = document.createElement('li')
    li.className = e.kind
    const time = document.createElement('time')
    time.textContent = stamp(e.t - this.t0)
    li.append(time, e.msg)
    return li
  }
}

/** Wall-clock time as HH:MM:SS, for saved drive logs. */
export function clock(d: Date) {
  return d.toTimeString().slice(0, 8)
}

/** Elapsed ms as m:ss.s */
function stamp(ms: number) {
  const s = Math.max(0, ms) / 1000
  const m = Math.floor(s / 60)
  return `${m}:${(s - m * 60).toFixed(1).padStart(4, '0')}`
}

function short(file: string) {
  return file ? file.replace(/^.*\/src\//, '').replace(/\?.*$/, '') : '?'
}
