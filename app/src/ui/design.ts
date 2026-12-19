/**
 * Design panel (preview only): change the home screen live. Scene colours for
 * the current appearance (dark or light), the cup, water and dash colours, where
 * the cup and dash sit, and each on-screen control's visibility, place, size and
 * opacity. Saved in this browser (`mizu.design`); Export writes the changes as
 * JSON (only what differs from the defaults), Import reads such a file back.
 */
import { C, DEFAULT_C, DEFAULT_LAYOUT, LAYOUT, type Renderer } from '../render/renderer'
import { DEFAULT_THEMES, onTheme, setThemeFields, theme, type Theme } from '../render/theme'

type Hex = string
type ThemeName = Theme['name']

/** Scene colours as the panel edits them: plain hex, sky as one colour per stop. */
interface SceneEdit {
  sky?: Hex[]
  stars?: number
  mountainFar?: Hex
  mountainNear?: Hex
  groundTop?: Hex
  groundBottom?: Hex
  road?: Hex
  edge?: Hex
  dash?: Hex
  rail?: Hex
  roof?: Hex
  pillar?: Hex
}
interface Part { show: boolean; x: number; y: number; scale: number; opacity: number }
type CupKey = keyof typeof C
type LayoutKey = keyof typeof LAYOUT
export interface Design {
  v: 1
  scene: Record<ThemeName, SceneEdit>
  cup: Partial<Record<CupKey, Hex>>
  layout: Partial<Record<LayoutKey, number>>
  hud: Record<string, Part>
}

const KEY = 'mizu.design'
const PART_DEFAULT: Part = { show: true, x: 0, y: 0, scale: 1, opacity: 1 }

/** The home screen's controls the panel can move, by selector inside `.screen`. */
const PARTS: { id: string; label: string; sel: string }[] = [
  { id: 'title', label: 'Title pill (Mizu 水)', sel: '#titleBtn' },
  { id: 'speedo', label: 'Speedometer', sel: '#speedo' },
  { id: 'fill', label: 'Water button', sel: '#fillBtn' },
  { id: 'clear', label: 'Cup style button', sel: '#clearBtn' },
  { id: 'card', label: 'Bottom card', sel: '.card' },
]

const SCENE_FIELDS: { key: Exclude<keyof SceneEdit, 'sky' | 'stars'>; label: string }[] = [
  { key: 'mountainFar', label: 'Far mountains' },
  { key: 'mountainNear', label: 'Near mountains' },
  { key: 'groundTop', label: 'Ground, far' },
  { key: 'groundBottom', label: 'Ground, near' },
  { key: 'road', label: 'Road' },
  { key: 'edge', label: 'Road edge lines' },
  { key: 'dash', label: 'Centre line' },
  { key: 'rail', label: 'Guard rail' },
  { key: 'roof', label: 'Roof' },
  { key: 'pillar', label: 'Windscreen pillars' },
]
const SKY_LABELS = ['Sky, top', 'Sky, upper', 'Sky, middle', 'Sky, low', 'Sky, horizon']

const CUP_FIELDS: { title: string; fields: [CupKey, string][] }[] = [
  { title: 'Water', fields: [['mid', 'Surface'], ['light', 'Lit waves'], ['deep', 'Shaded waves'], ['edge', 'Surface edge'], ['shine', 'Reflections'], ['waterline', 'Waterline']] },
  { title: 'Paper cup', fields: [['cupLight', 'Lit side'], ['cup', 'Body'], ['cupShade', 'Shade'], ['cupShade2', 'Deep shade'], ['cupInsideTop', 'Inside, top'], ['cupInsideMid', 'Inside, middle'], ['cupInsideBottom', 'Inside, bottom'], ['ink', 'Outlines']] },
  { title: 'Dashboard', fields: [['dashTop', 'Dash, top'], ['dashMid', 'Dash, middle'], ['dashBottom', 'Dash, bottom'], ['console', 'Console'], ['holderTrimTop', 'Holder trim, top'], ['holderTrimBottom', 'Holder trim, bottom'], ['holderWellTop', 'Holder well, top'], ['holderWellBottom', 'Holder well, bottom']] },
]

const LAYOUT_FIELDS: { key: LayoutKey; label: string; min: number; max: number; step: number; unit: string }[] = [
  { key: 'cupScale', label: 'Cup size', min: 0.6, max: 1.4, step: 0.01, unit: '×' },
  { key: 'cupX', label: 'Cup across', min: -120, max: 120, step: 1, unit: 'pt' },
  { key: 'cupY', label: 'Cup up/down', min: -200, max: 150, step: 1, unit: 'pt' },
  { key: 'dashY', label: 'Dash height', min: -150, max: 150, step: 1, unit: 'pt' },
]

// ---------------------------------------------------------------- colour helpers

const triToHex = (t: string) => '#' + t.split(',').map((n) => Number(n.trim()).toString(16).padStart(2, '0')).join('')
const hexToTri = (h: string) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16)).join(', ')
const isHex = (v: unknown): v is string => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v)

/** The default scene colours of `name`, as the panel shows them. */
function sceneDefaults(name: ThemeName): Required<SceneEdit> {
  const t = DEFAULT_THEMES[name]
  return {
    sky: t.sky.map(([, c]) => c),
    stars: t.stars,
    mountainFar: t.mountainFar,
    mountainNear: t.mountainNear,
    groundTop: t.ground[0],
    groundBottom: t.ground[1],
    road: t.road,
    edge: triToHex(t.edge),
    dash: triToHex(t.dash),
    rail: triToHex(t.rail),
    roof: t.roof,
    pillar: t.pillar,
  }
}

/** Panel edits → theme fields. */
function sceneToTheme(name: ThemeName, e: SceneEdit): Partial<Theme> {
  const d = DEFAULT_THEMES[name]
  const out: Partial<Theme> = {}
  if (e.sky) out.sky = d.sky.map(([at, c], i) => [at, e.sky![i] ?? c])
  if (e.stars !== undefined) out.stars = e.stars
  for (const k of ['mountainFar', 'mountainNear', 'road', 'roof', 'pillar'] as const) if (e[k]) out[k] = e[k]
  if (e.groundTop || e.groundBottom) out.ground = [e.groundTop ?? d.ground[0], e.groundBottom ?? d.ground[1]]
  for (const k of ['edge', 'dash', 'rail'] as const) if (e[k]) out[k] = hexToTri(e[k]!)
  return out
}

function blank(): Design {
  return { v: 1, scene: { night: {}, day: {} }, cup: {}, layout: {}, hud: {} }
}

/** Keep only well-formed values from saved or imported JSON. */
function clean(raw: unknown): Design {
  const d = blank()
  if (!raw || typeof raw !== 'object') return d
  const r = raw as Record<string, any>
  for (const name of ['night', 'day'] as const) {
    const s = r.scene?.[name]
    if (!s || typeof s !== 'object') continue
    const e: SceneEdit = {}
    if (Array.isArray(s.sky) && s.sky.length === 5 && s.sky.every(isHex)) e.sky = s.sky
    if (typeof s.stars === 'number') e.stars = Math.min(1, Math.max(0, s.stars))
    for (const { key } of SCENE_FIELDS) if (isHex(s[key])) e[key] = s[key]
    d.scene[name] = e
  }
  for (const k of Object.keys(DEFAULT_C) as CupKey[]) if (isHex(r.cup?.[k])) d.cup[k] = r.cup[k]
  for (const f of LAYOUT_FIELDS) {
    const v = r.layout?.[f.key]
    if (typeof v === 'number' && isFinite(v)) d.layout[f.key] = Math.min(f.max, Math.max(f.min, v))
  }
  for (const p of PARTS) {
    const h = r.hud?.[p.id]
    if (!h || typeof h !== 'object') continue
    d.hud[p.id] = {
      show: h.show !== false,
      x: Number(h.x) || 0,
      y: Number(h.y) || 0,
      scale: Math.min(2, Math.max(0.5, Number(h.scale) || 1)),
      opacity: Math.min(1, Math.max(0, typeof h.opacity === 'number' ? h.opacity : 1)),
    }
  }
  return d
}

// ---------------------------------------------------------------- the panel

export class DesignPanel {
  private d: Design
  private saveTimer = 0
  private panel?: HTMLElement
  private body?: HTMLElement

  constructor(private renderer: Renderer, private screen: HTMLElement) {
    let saved: unknown = null
    try { saved = JSON.parse(localStorage.getItem(KEY) ?? 'null') } catch { /* ignore a broken save */ }
    this.d = clean(saved)
    this.applyAll()
    onTheme(() => { if (this.panel && !this.panel.hidden) this.build() })
  }

  /** Put the panel next to the phone, in place of the legend, opened by `openBtn`. */
  attach(stage: HTMLElement, legend: HTMLElement, openBtn: HTMLButtonElement) {
    const panel = document.createElement('aside')
    panel.className = 'design'
    panel.id = 'design'
    panel.hidden = true
    panel.setAttribute('aria-label', 'Design the home screen')
    panel.innerHTML = `
      <header class="design-head">
        <div><p class="eyebrow">Design</p><h2>Home screen</h2></div>
        <button type="button" class="design-done">Done</button>
      </header>
      <div class="design-body"></div>
      <footer class="design-foot">
        <button type="button" data-act="export">Export</button>
        <button type="button" data-act="import">Import</button>
        <button type="button" data-act="reset" class="danger">Reset all</button>
        <input type="file" accept="application/json,.json" hidden />
      </footer>`
    stage.appendChild(panel)
    this.panel = panel
    this.body = panel.querySelector<HTMLElement>('.design-body')!
    // Typing here must not drive the car, toggle the cup or open the log
    panel.addEventListener('keydown', (e) => e.stopPropagation())
    panel.addEventListener('keyup', (e) => e.stopPropagation())

    const show = (open: boolean) => {
      panel.hidden = !open
      legend.hidden = open
      openBtn.setAttribute('aria-expanded', String(open))
      if (open) this.build()
    }
    openBtn.addEventListener('click', () => show(true))
    panel.querySelector('.design-done')!.addEventListener('click', () => { show(false); openBtn.focus() })
    const file = panel.querySelector<HTMLInputElement>('input[type=file]')!
    panel.querySelector('[data-act=export]')!.addEventListener('click', () => this.export())
    panel.querySelector('[data-act=import]')!.addEventListener('click', () => file.click())
    file.addEventListener('change', async () => {
      const f = file.files?.[0]
      file.value = ''
      if (!f) return
      try {
        this.d = clean(JSON.parse(await f.text()))
        this.changed()
        this.build()
      } catch {
        window.alert('That file isn’t a Mizu design (JSON).')
      }
    })
    panel.querySelector('[data-act=reset]')!.addEventListener('click', () => {
      if (!window.confirm('Reset every colour, size and position to the defaults?')) return
      this.d = blank()
      this.changed()
      this.build()
    })
    if (new URLSearchParams(location.search).has('design')) show(true)
  }

  // ---- applying

  private applyAll() {
    for (const name of ['night', 'day'] as const) setThemeFields(name, sceneToTheme(name, this.d.scene[name]))
    Object.assign(C, DEFAULT_C, this.d.cup)
    Object.assign(LAYOUT, DEFAULT_LAYOUT, this.d.layout)
    this.renderer.restyle()
    for (const p of PARTS) {
      const el = this.screen.querySelector<HTMLElement>(p.sel)
      if (!el) continue
      const h = this.d.hud[p.id] ?? PART_DEFAULT
      el.style.visibility = h.show ? '' : 'hidden'
      el.style.translate = h.x || h.y ? `${h.x}px ${h.y}px` : ''
      el.style.scale = h.scale !== 1 ? String(h.scale) : ''
      el.style.opacity = h.opacity !== 1 ? String(h.opacity) : ''
    }
  }

  private changed() {
    this.applyAll()
    clearTimeout(this.saveTimer)
    this.saveTimer = window.setTimeout(() => localStorage.setItem(KEY, JSON.stringify(this.d)), 200)
  }

  private export() {
    const json = JSON.stringify(this.d, null, 2)
    navigator.clipboard?.writeText(json).catch(() => {})
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([json], { type: 'application/json' }))
    a.download = 'mizu-design.json'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 1000)
  }

  // ---- building the controls

  private build() {
    const body = this.body!
    const open = new Set([...body.querySelectorAll('details[open]')].map((x) => (x as HTMLElement).dataset.sec))
    body.replaceChildren()
    const name = theme().name
    const section = (id: string, title: string, note?: string) => {
      const det = document.createElement('details')
      det.dataset.sec = id
      det.open = open.size ? open.has(id) : id === 'scene'
      det.innerHTML = `<summary>${title}</summary>`
      if (note) {
        const p = document.createElement('p')
        p.className = 'design-note'
        p.textContent = note
        det.appendChild(p)
      }
      body.appendChild(det)
      return det
    }

    // Scene, for the appearance showing now
    const sd = sceneDefaults(name)
    const se = this.d.scene[name]
    const scene = section('scene', `Scene · ${name === 'night' ? 'dark' : 'light'}`,
      `Follows the system's ${name === 'night' ? 'dark' : 'light'} appearance; the other one has its own colours.`)
    sd.sky.forEach((def, i) => scene.appendChild(this.colour(SKY_LABELS[i], se.sky?.[i] ?? def, def, (v) => {
      const sky = [...(se.sky ?? sd.sky)]
      sky[i] = v
      se.sky = sky
    }, () => {
      if (!se.sky) return
      se.sky[i] = sd.sky[i]
      if (se.sky.every((c, k) => c === sd.sky[k])) delete se.sky
    })))
    scene.appendChild(this.range('Stars', se.stars ?? sd.stars, sd.stars, 0, 1, 0.05, '', (v) => { se.stars = v }, () => { delete se.stars }))
    for (const f of SCENE_FIELDS) scene.appendChild(this.colour(f.label, se[f.key] ?? sd[f.key], sd[f.key], (v) => { se[f.key] = v }, () => { delete se[f.key] }))

    // Cup, water and dash: one set for both appearances
    for (const g of CUP_FIELDS) {
      const sec = section(g.title.toLowerCase().replace(/\W+/g, '-'), g.title)
      for (const [k, label] of g.fields)
        sec.appendChild(this.colour(label, this.d.cup[k] ?? DEFAULT_C[k], DEFAULT_C[k], (v) => { this.d.cup[k] = v }, () => { delete this.d.cup[k] }))
    }

    // Where things sit
    const lay = section('layout', 'Cup and dash position')
    for (const f of LAYOUT_FIELDS)
      lay.appendChild(this.range(f.label, this.d.layout[f.key] ?? DEFAULT_LAYOUT[f.key], DEFAULT_LAYOUT[f.key], f.min, f.max, f.step, f.unit,
        (v) => { this.d.layout[f.key] = v }, () => { delete this.d.layout[f.key] }))

    // On-screen controls
    const hud = section('controls', 'Controls on screen')
    for (const p of PARTS) {
      const grp = document.createElement('fieldset')
      grp.className = 'design-part'
      const get = () => (this.d.hud[p.id] ??= { ...PART_DEFAULT })
      const h = this.d.hud[p.id] ?? PART_DEFAULT
      const legend = document.createElement('legend')
      const box = document.createElement('input')
      box.type = 'checkbox'
      box.checked = h.show
      box.addEventListener('change', () => { get().show = box.checked; this.tidyPart(p.id); this.changed() })
      const lab = document.createElement('label')
      lab.append(box, ` ${p.label}`)
      legend.appendChild(lab)
      grp.appendChild(legend)
      grp.appendChild(this.range('Across', h.x, 0, -200, 200, 1, 'px', (v) => { get().x = v; this.tidyPart(p.id) }, () => { get().x = 0; this.tidyPart(p.id) }))
      grp.appendChild(this.range('Up/down', h.y, 0, -400, 400, 1, 'px', (v) => { get().y = v; this.tidyPart(p.id) }, () => { get().y = 0; this.tidyPart(p.id) }))
      grp.appendChild(this.range('Size', h.scale, 1, 0.5, 2, 0.05, '×', (v) => { get().scale = v; this.tidyPart(p.id) }, () => { get().scale = 1; this.tidyPart(p.id) }))
      grp.appendChild(this.range('Opacity', h.opacity, 1, 0, 1, 0.05, '', (v) => { get().opacity = v; this.tidyPart(p.id) }, () => { get().opacity = 1; this.tidyPart(p.id) }))
      hud.appendChild(grp)
    }
  }

  /** Drop a control's entry once it's back to the defaults, so exports stay short. */
  private tidyPart(id: string) {
    const h = this.d.hud[id]
    if (h && h.show && !h.x && !h.y && h.scale === 1 && h.opacity === 1) delete this.d.hud[id]
  }

  /** A colour row with a reset button; `set` and `reset` change this.d, the row redraws itself. */
  private colour(label: string, value: Hex, def: Hex, set: (v: Hex) => void, reset: () => void) {
    const row = document.createElement('label')
    row.className = 'design-row'
    const input = document.createElement('input')
    input.type = 'color'
    input.value = value
    const undo = this.undo(value !== def, () => { reset(); input.value = def; undo.hidden = true; this.changed() })
    input.addEventListener('input', () => { set(input.value); undo.hidden = input.value === def; this.changed() })
    row.append(Object.assign(document.createElement('span'), { textContent: label }), input, undo)
    return row
  }

  /** A slider row with its value and a reset button. */
  private range(label: string, value: number, def: number, min: number, max: number, step: number, unit: string, set: (v: number) => void, reset: () => void) {
    const row = document.createElement('label')
    row.className = 'design-row'
    const input = document.createElement('input')
    input.type = 'range'
    Object.assign(input, { min: String(min), max: String(max), step: String(step) })
    input.value = String(value)
    const out = document.createElement('output')
    const digits = step < 0.1 ? 2 : step < 1 ? 1 : 0
    const show = (v: number) => (out.textContent = `${v.toFixed(digits)}${unit ? ' ' + unit : ''}`)
    show(value)
    const undo = this.undo(value !== def, () => { reset(); input.value = String(def); show(def); undo.hidden = true; this.changed() })
    input.addEventListener('input', () => {
      const v = Number(input.value)
      set(v)
      show(v)
      undo.hidden = v === def
      this.changed()
    })
    row.append(Object.assign(document.createElement('span'), { textContent: label }), input, out, undo)
    return row
  }

  private undo(visible: boolean, act: () => void) {
    const b = document.createElement('button')
    b.type = 'button'
    b.className = 'design-undo'
    b.title = 'Back to the default'
    b.setAttribute('aria-label', 'Back to the default')
    b.textContent = '↺'
    b.hidden = !visible
    b.addEventListener('click', (e) => { e.preventDefault(); act() })
    return b
  }
}
