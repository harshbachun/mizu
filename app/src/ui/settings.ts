import { driveText, type DriveSummary } from '../vehicle/driveStats'
import { sounds, SPEED_LIMIT } from './chime'
import { scenery } from '../render/renderer'

/** A drive kept in the browser's storage, with its own log. */
export interface SavedDrive {
  id: number
  end: number
  finished: boolean
  fillMl: number
  /** Driven with the keyboard car in the preview, not a real drive. */
  preview: boolean
  s: DriveSummary
  log: string[]
}

const KEY = 'mizu.drives'
const KEEP = 20
const MAX_LINES = 1500

/**
 * Keeps drives with their logs in localStorage, like the native app keeps
 * them in files: the log starts a minute before the drive and ends with its
 * summary; a drive in progress is saved every 30 s and shows as unfinished
 * if the page closes first.
 */
export class DriveRecorder {
  private pre: { t: number; line: string }[] = []
  current: SavedDrive | null = null
  private savedAt = 0

  line(line: string) {
    const c = this.current
    if (c) {
      if (c.log.length < MAX_LINES) c.log.push(line)
      return
    }
    const t = Date.now()
    this.pre.push({ t, line })
    while (this.pre.length && (t - this.pre[0].t > 60_000 || this.pre.length > 400)) this.pre.shift()
  }

  begin(s: DriveSummary, fillMl: number, preview: boolean) {
    const now = Date.now()
    this.current = { id: now, end: now, finished: false, fillMl, preview, s, log: this.pre.map((p) => p.line) }
    this.pre = []
    this.savedAt = now
  }

  /** Once a frame: saves the drive in progress every 30 s. */
  tick() {
    if (!this.current || Date.now() - this.savedAt < 30_000) return
    this.savedAt = Date.now()
    this.save(this.current)
  }

  finish() {
    if (!this.current) return
    this.current.finished = true
    this.save(this.current)
    this.current = null
  }

  list(): SavedDrive[] {
    try {
      return (JSON.parse(localStorage.getItem(KEY) || '[]') as SavedDrive[]).sort((a, b) => b.id - a.id)
    } catch {
      return []
    }
  }

  delete(id: number) {
    this.write(this.list().filter((d) => d.id !== id))
  }

  private save(d: SavedDrive) {
    d.end = Date.now()
    const copy = { ...d, s: { ...d.s }, log: [...d.log] }
    this.write([copy, ...this.list().filter((x) => x.id !== d.id)].slice(0, KEEP))
  }

  private write(all: SavedDrive[]) {
    // Storage is small (about 5 MB): on a full store, drop the oldest drives until it fits
    for (let n = all.length; n >= 0; n--) {
      try {
        localStorage.setItem(KEY, JSON.stringify(all.slice(0, n)))
        return
      } catch {
        /* too big: try with one fewer */
      }
    }
  }
}

// ---------------------------------------------------------------- the sheet

/** What Settings needs from the app. */
export interface SettingsHost {
  recorder: DriveRecorder
  version: string
  /** Real phone (sensors) rather than the keyboard car. */
  sensorMode: boolean
  openLiveLog: () => void
  log: (msg: string) => void
}

/**
 * Material icons (24 × 24) for the Android preview's rows and buttons, the
 * same as the Android app's. The iPhone's look hides them (style.css).
 */
const ICONS = {
  car: 'M18.92 6.01C18.72 5.42 18.16 5 17.5 5h-11c-.66 0-1.21.42-1.42 1.01L3 12v8c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1h12v1c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-8l-2.08-5.99zM6.5 16c-.83 0-1.5-.67-1.5-1.5S5.67 13 6.5 13s1.5.67 1.5 1.5S7.33 16 6.5 16zm11 0c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zM5 11l1.5-4.5h11L19 11H5z',
  location: 'M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5c-1.38 0-2.5-1.12-2.5-2.5s1.12-2.5 2.5-2.5 2.5 1.12 2.5 2.5-1.12 2.5-2.5 2.5z',
  dim: 'M20 8.69V4h-4.69L12 .69 8.69 4H4v4.69L.69 12 4 15.31V20h4.69L12 23.31 15.31 20H20v-4.69L23.31 12 20 8.69zM12 18V6c3.31 0 6 2.69 6 6s-2.69 6-6 6z',
  log: 'M14 2H6c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6zm2 16H8v-2h8v2zm0-4H8v-2h8v2zm-3-5V3.5L18.5 9H13z',
  sound: 'M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z',
  landscape: 'M14 6l-3.75 5 2.85 3.8-1.6 1.2C9.81 13.75 7 10 7 10l-6 8h22L14 6z',
  info: 'M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z',
  back: 'M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z',
  chevron: 'M10 6 8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z',
  copy: 'M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z',
  download: 'M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z',
  delete: 'M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z',
}
type Icon = keyof typeof ICONS

function icon(name: Icon, cls: string) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg')
  svg.setAttribute('viewBox', '0 0 24 24')
  svg.setAttribute('aria-hidden', 'true')
  svg.setAttribute('class', cls)
  const path = document.createElementNS('http://www.w3.org/2000/svg', 'path')
  path.setAttribute('d', ICONS[name])
  svg.append(path)
  return svg
}

/**
 * Settings, opened from the title pill: drive history (each drive opens to
 * its summary and log, with Copy and Download), tracking, the live log and
 * the version. An iOS-style grouped list inside the phone screen; in the
 * Android frame, the Android app's Material 3 page (style.css).
 */
export class Settings {
  private sheet = document.getElementById('settings')!
  private body = document.getElementById('settingsBody')!
  private btn = document.getElementById('titleBtn') as HTMLButtonElement
  open = false
  private page: 'main' | number | 'current' = 'main'
  private timer = 0
  /** The drive-in-progress subtitle, updated in place; and what the list showed, to rebuild only on change. */
  private liveSub: HTMLElement | null = null
  private shown = ''

  constructor(private host: SettingsHost) {
    this.btn.addEventListener('click', () => {
      if (this.btn.getAttribute('aria-disabled') !== 'true') this.toggle(true)
    })
    window.addEventListener('keydown', (e) => {
      if (e.code === 'Escape' && this.open) this.back()
    })
  }

  toggle(on = !this.open) {
    if (on === this.open) return
    this.open = on
    this.sheet.hidden = !on
    this.btn.setAttribute('aria-expanded', String(on))
    clearInterval(this.timer)
    if (on) {
      this.show('main')
      // Keep the drive in progress current while open
      this.timer = window.setInterval(() => this.refresh(), 2000)
    } else this.btn.focus()
  }

  /** Every 2 s: update the drive in progress in place; rebuild only when a drive started, ended or was deleted. */
  private refresh() {
    const r = this.host.recorder
    const cur = r.current
    if (this.page === 'main') {
      if (this.signature() !== this.shown) return this.show('main', true)
      if (cur && this.liveSub) this.liveSub.textContent = `Started ${hm(cur.id)} · ${oneLine(cur.s)}`
    } else if (this.page === 'current') {
      if (!cur) return this.show('main')
      this.show('current', true)
    }
  }

  private signature() {
    const r = this.host.recorder
    return `${r.current?.id ?? ''}|${r.list().map((d) => d.id).join(',')}`
  }

  private back() {
    if (this.page === 'main') this.toggle(false)
    else this.show('main')
  }

  private show(page: 'main' | number | 'current', keepScroll = false) {
    const scroll = this.body.scrollTop
    this.page = page
    this.body.replaceChildren()
    if (page === 'main') this.main()
    else if (page === 'current') this.drive(this.host.recorder.current)
    else this.drive(this.host.recorder.list().find((d) => d.id === page) ?? null)
    if (keepScroll) this.body.scrollTop = scroll
    else this.body.scrollTop = 0
  }

  // -------------------------------------------------------------- pages

  private main() {
    const { recorder } = this.host
    this.header('Mizu', 'Settings', () => this.toggle(false))

    const drives = recorder.list()
    this.shown = this.signature()
    const history = this.section('Drive history')
    const cur = recorder.current
    this.liveSub = cur ? this.row(history, { title: 'Drive in progress', sub: `Started ${hm(cur.id)} · ${oneLine(cur.s)}`, accent: true, icon: 'car', go: () => this.show('current') }) : null
    for (const d of drives)
      this.row(history, { title: whenText(d.id) + (d.preview ? ' · preview' : '') + (d.finished ? '' : ' · unfinished'), sub: oneLine(d.s), icon: 'car', go: () => this.show(d.id) })
    if (!drives.length && !cur) this.row(history, { title: 'No drives yet', icon: 'car', sub: this.host.sensorMode ? 'Drive with Mizu open and they\'ll show here.' : 'In the preview, drive the keyboard car; brake to a stop for a minute to end a drive.' })
    this.footer('A drive starts above 10 km/h and ends after a minute stopped. Each keeps its own log from a minute before it started: open one to copy or download it.')

    const tracking = this.section('Tracking')
    this.row(tracking, { title: 'Keep tracking in the background', value: 'Android app', icon: 'location' })
    this.footer('The Android app, Mizu 水, keeps watching the cup and recording drives with the app closed or the screen off, and shows a notification while it does. A web page can\'t: here, tracking stops when the page is hidden.')

    const driving = this.section('While driving')
    this.row(driving, {
      title: 'Warning chime', icon: 'sound', sub: `When water spills, and every second or so above ${SPEED_LIMIT} km/h`,
      toggle: { on: sounds.on, changed: (on) => { sounds.on = on; this.host.log(`Warning chime ${on ? 'on' : 'off'} in Settings`) } },
    })
    this.row(driving, {
      title: 'Scenery', icon: 'landscape', sub: 'The sky, road and windscreen behind the cup. Off: a plain background',
      toggle: { on: scenery.on, changed: (on) => { scenery.on = on; this.host.log(`Scenery ${on ? 'on' : 'off'} in Settings`) } },
    })
    this.row(driving, { title: 'Controls dim above 10 km/h', icon: 'dim', sub: this.host.sensorMode ? 'The buttons fade and ignore taps until you\'ve stopped for 5 seconds.' : 'On a phone in a car. The keyboard car in the preview leaves the controls on.' })

    const diag = this.section('Diagnostics')
    this.row(diag, { title: 'Live log', sub: 'Everything since Mizu started, with sensor readings', icon: 'log', go: () => { this.toggle(false); this.host.openLiveLog() } })

    const about = this.section('About')
    this.row(about, { title: 'Mizu', value: this.host.version, icon: 'info' })
    this.footer('水 · keep every drop. Drive smoothly: the cup only spills when you don\'t.')
  }

  private drive(d: SavedDrive | null) {
    if (!d) return this.show('main')
    const inProgress = d === this.host.recorder.current
    this.header('Settings', inProgress ? 'Drive in progress' : whenText(d.id), () => this.show('main'))
    const s = d.s
    const card = this.section(null)
    const day = new Date(d.id).toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })
    const rows: [string, string][] = [
      [day, `${hm(d.id)}–${hm(inProgress ? Date.now() : d.end)}`],
      ['Distance', `${s.km.toFixed(1)} km`],
      ['Time driving', duration(s.seconds)],
      ['Hardest braking', `${s.brake.toFixed(2)} g`],
      ['Hardest acceleration', `${s.accel.toFixed(2)} g`],
      ['Hardest cornering', `${s.side.toFixed(2)} g`],
      ['Sloshing', duration(s.sloshing)],
      ['Spills', s.spills ? `${s.spills} · ${mlText(s.ml)} lost` : 'none'],
      ['Water in the cup', `${d.fillMl} ml`],
    ]
    for (const [k, v] of rows) this.row(card, { title: k, value: v })
    this.footer(!d.finished && !inProgress
      ? 'This drive didn\'t finish: the page closed before it ended. Everything up to then is here.'
      : 'g is the force the cup felt, as a share of gravity: 0.3 g is firm braking, 0.5 g is hard.')

    const text = () => `Mizu ${this.host.version} · drive of ${new Date(d.id).toString().slice(0, 21)}${d.preview ? ' (preview)' : ''}\n${driveText(s)}\n\n${d.log.join('\n')}\n`
    const name = `mizu-drive-${stampName(d.id)}.txt`
    const buttons = document.createElement('div')
    buttons.className = 'set-buttons'
    buttons.append(
      this.button('Copy', 'copy', async (b) => {
        try { await navigator.clipboard.writeText(text()); b.textContent = 'Copied' } catch { b.textContent = 'Copy failed' }
        setTimeout(() => (b.textContent = 'Copy'), 1200)
      }),
      this.button('Download', 'download', () => {
        const a = document.createElement('a')
        a.href = URL.createObjectURL(new Blob([text()], { type: 'text/plain' }))
        a.download = name
        a.click()
        setTimeout(() => URL.revokeObjectURL(a.href), 1000)
      }),
    )
    if (!inProgress) buttons.append(this.button('Delete', 'delete', () => {
      if (!confirm('Delete this drive? Its summary and log are removed. This can\'t be undone.')) return
      this.host.recorder.delete(d.id)
      this.host.log(`Deleted the drive of ${whenText(d.id)}`)
      this.show('main')
    }, true))
    this.body.append(buttons)

    const log = this.section('Log')
    const pre = document.createElement('pre')
    pre.className = 'set-log'
    pre.textContent = d.log.length ? d.log.join('\n') : 'Nothing logged yet.'
    log.append(pre)
  }

  // -------------------------------------------------------------- pieces

  private header(back: string, title: string, onBack: () => void) {
    const b = document.createElement('button')
    b.type = 'button'
    b.className = 'set-back'
    b.setAttribute('aria-label', `Back to ${back}`)
    const text = document.createElement('span')
    text.textContent = `‹ ${back}`
    b.append(icon('back', 'set-back-arrow'), text)
    b.addEventListener('click', onBack)
    const h = document.createElement('h2')
    h.textContent = title
    this.body.append(b, h)
  }

  private section(header: string | null) {
    if (header) {
      const h = document.createElement('h3')
      h.textContent = header
      this.body.append(h)
    }
    const card = document.createElement('div')
    card.className = 'set-card'
    if (!header) card.style.marginTop = '14px'
    this.body.append(card)
    return card
  }

  private footer(text: string) {
    const p = document.createElement('p')
    p.className = 'set-foot'
    p.textContent = text
    this.body.append(p)
  }

  private row(card: HTMLElement, o: { title: string; sub?: string; value?: string; accent?: boolean; icon?: Icon; go?: () => void; toggle?: { on: boolean; changed: (on: boolean) => void } }) {
    const el = document.createElement(o.go || o.toggle ? 'button' : 'div')
    el.className = 'set-row' + (o.accent ? ' accent' : '')
    if (o.go) {
      ;(el as HTMLButtonElement).type = 'button'
      el.addEventListener('click', o.go)
    }
    if (o.icon) el.append(icon(o.icon, 'set-icon'))
    const texts = document.createElement('span')
    texts.className = 'set-texts'
    const t = document.createElement('b')
    t.textContent = o.title
    texts.append(t)
    let sub: HTMLElement | null = null
    if (o.sub) {
      sub = document.createElement('small')
      sub.textContent = o.sub
      texts.append(sub)
    }
    el.append(texts)
    if (o.value) {
      const v = document.createElement('span')
      v.className = 'set-value'
      v.textContent = o.value
      el.append(v)
    }
    if (o.go && !o.accent) {
      const c = document.createElement('i')
      c.className = 'set-chev'
      c.textContent = '›'
      el.append(c, icon('chevron', 'set-chev-icon'))
    }
    // A switch row: the whole row is the switch, tapping anywhere flips it
    const tg = o.toggle
    if (tg) {
      let on = tg.on
      ;(el as HTMLButtonElement).type = 'button'
      el.setAttribute('role', 'switch')
      el.setAttribute('aria-checked', String(on))
      const knob = document.createElement('span')
      knob.className = 'set-switch'
      el.append(knob)
      el.addEventListener('click', () => {
        on = !on
        el.setAttribute('aria-checked', String(on))
        tg.changed(on)
      })
    }
    card.append(el)
    return sub
  }

  /** A button; `onClick` gets its label, to show a result such as "Copied". */
  private button(label: string, ico: Icon, onClick: (label: HTMLElement) => void, danger = false) {
    const b = document.createElement('button')
    b.type = 'button'
    b.className = 'set-btn' + (danger ? ' danger' : '')
    if (danger) b.setAttribute('aria-label', label) // icon only in the Android frame
    const text = document.createElement('span')
    text.textContent = label
    b.append(icon(ico, 'set-btn-icon'), text)
    b.addEventListener('click', () => onClick(text))
    return b
  }
}

// ---------------------------------------------------------------- text

function hm(t: number) {
  return new Date(t).toTimeString().slice(0, 5)
}

function stampName(t: number) {
  const d = new Date(t)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}`
}

/** "Today 14:05", "Yesterday 18:20", "Sat 13 Dec, 18:20". */
export function whenText(t: number) {
  const d = new Date(t)
  const today = new Date()
  const y = new Date(today)
  y.setDate(today.getDate() - 1)
  const same = (a: Date, b: Date) => a.toDateString() === b.toDateString()
  if (same(d, today)) return `Today ${hm(t)}`
  if (same(d, y)) return `Yesterday ${hm(t)}`
  return `${d.toLocaleDateString(undefined, { weekday: 'short', day: 'numeric', month: 'short' })}, ${hm(t)}`
}

function duration(s: number) {
  if (s < 60) return `${Math.round(s)} s`
  if (s < 3600) return `${Math.round(s / 60)} min`
  return `${Math.floor(s / 3600)} h ${Math.round((s % 3600) / 60)} min`
}

function mlText(ml: number) {
  return ml < 0.1 ? '<0.1 ml' : ml < 10 ? `${ml.toFixed(1)} ml` : `${Math.round(ml)} ml`
}

/** "4.5 km · 12 min · peak 0.42 g · 2 spills (3.1 ml)" */
function oneLine(s: DriveSummary) {
  const peak = Math.max(s.brake, s.accel, s.side)
  const spills = s.spills ? `${s.spills} spill${s.spills > 1 ? 's' : ''} (${mlText(s.ml)})` : 'no spills'
  return `${s.km.toFixed(1)} km · ${duration(s.seconds)} · peak ${peak.toFixed(2)} g · ${spills}`
}
