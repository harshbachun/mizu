import { Controls } from './input/keyboard'
import { GamepadInput } from './input/gamepad'
import { Vehicle } from './vehicle/vehicle'
import { SensorCar } from './vehicle/sensorCar'
import type { Car } from './vehicle/types'
import { MotionSensor } from './input/motion'
import { GpsSpeed } from './input/gps'
import { SpringSurfaceWater } from './sim/springSurface'
import { ShallowWater } from './sim/shallowWater'
import { Particles } from './sim/particles'
import type { Forces, WaterModel } from './sim/types'
import { Renderer } from './render/renderer'
import { Hud, SPILL_HOLD } from './ui/hud'
import { Alert } from './ui/alert'
import { onCupTap } from './ui/cupTap'
import { Calibration } from './sim/calibration'
import { buzz, HAPTIC } from './ui/haptics'
import { chime, unlockAudio, SpeedWarning, SPEED_LIMIT } from './ui/chime'
import { Diag } from './ui/diag'
import { DriveStats, driveText } from './vehicle/driveStats'
import { DriveRecorder, Settings } from './ui/settings'
import { FILL_MIN, FILL_MAX, FILL_STEP, FILL_DEFAULT, snapFill, fillMark } from './ui/fill'
import { DesignPanel } from './ui/design'

/** Same version as the Android app, Mizu 水: the two apps change together. */
const VERSION = '3.0.4'

const STEP = 1 / 120
const diag = new Diag()

const params = new URLSearchParams(location.search)
const native = !!(window as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor?.isNativePlatform?.()
/**
 * Where the forces come from. The installed app (or ?sensors in a browser)
 * uses the phone's real motion sensors and GPS: the car is the user's car.
 * The web preview keeps the demo car, driven by keys and the controller.
 */
const sensorMode = native || params.has('sensors')

const controls = new Controls(window)
const pad = new GamepadInput()
controls.add(pad)
const vehicle = new Vehicle()
const sensorCar = new SensorCar()
const motion = new MotionSensor()
const gps = new GpsSpeed()
/** What the scene and HUD follow. */
const car: Car = sensorMode ? sensorCar : vehicle
const kmhText = (v: number) => (Number.isFinite(v) ? `${Math.round(v * 3.6)} km/h` : 'unknown speed')
// Water models: v2 (shallow water) by default; ?model=v1 or the M key switches to compare.
/**
 * Water in the cup, ml. Set from the water button; remembered. 250 ml sits
 * 1.9 cm below the rim; 310 ml is the most, 5 mm below it (the cup holds about
 * 320 ml to the brim).
 */
let fill = Math.min(FILL_MAX, Math.max(FILL_MIN, Number(localStorage.getItem('mizu.fillMl')) || FILL_DEFAULT))
const MODELS = { v1: () => new SpringSurfaceWater(), v2: () => new ShallowWater() }
type ModelId = keyof typeof MODELS
let modelId: ModelId = new URLSearchParams(location.search).get('model') === 'v1' ? 'v1' : 'v2'
let water: WaterModel = MODELS[modelId]()
water.setFill(levelFor(fill))
function setModel(id: ModelId) {
  modelId = id
  water = MODELS[id]()
  water.setFill(levelFor(fill))
  particles.reset()
  spillFrom = -1
  console.info(`[mizu] water model ${id}`)
  diag.log(`Water model ${id}`)
}
window.addEventListener('keydown', (e) => {
  if (e.code !== 'KeyM' || e.repeat || alert.open) return
  setModel(modelId === 'v1' ? 'v2' : 'v1')
})
const particles = new Particles()
const renderer = new Renderer(document.getElementById('scene') as HTMLCanvasElement)
const calibration = new Calibration()
const hud = new Hud(controls, pad, calibration)
const alert = new Alert(document.querySelector<HTMLElement>('.screen')!)
const IDLE = { throttle: 0, brake: 0, steer: 0 }

function askToCalibrate() {
  if (alert.open || calibration.phase === 'sampling') return
  controls.releaseAll()
  alert.show({
    title: 'Calibrate Mizu?',
    message: sensorMode
      ? 'Stop the car and keep the phone still in its mount for a moment. Mizu will measure how the phone sits and treat that as level.'
      : 'Keep the car still for a moment. Mizu will treat its current position as level.',
    actions: [
      { label: 'Cancel', role: 'cancel' },
      { label: 'Calibrate', role: 'default', run: () => calibration.start() },
    ],
  })
}
onCupTap(renderer.canvasEl, (x, y) => renderer.hitCup(x, y), askToCalibrate, () => !alert.open && !driving)

calibration.onPhase((p) => {
  diag.log(p === 'sampling' ? 'Calibration started' : p === 'done' ? 'Calibration done' : `Calibration ${p}`)
  if (sensorMode && p === 'sampling') sensorCar.beginMount()
  if (sensorMode && p === 'done') {
    if (!sensorCar.endMount()) diag.log('Mount not measured: no motion readings', 'error')
    else {
      const u = sensorCar.frame!.up, still = sensorCar.mountNoise < 0.5
      diag.log(`Mount measured: up = (${u.x.toFixed(2)}, ${u.y.toFixed(2)}, ${u.z.toFixed(2)}) in phone axes, noise ${sensorCar.mountNoise.toFixed(2)} m/s²${still ? '' : '. The phone was moving: calibrate again when stopped'}`, still ? 'event' : 'warn')
    }
  }
  if (p === 'done') {
    buzz(HAPTIC.calibrated)
    pad.rumble(0.15, 0.4, 90)
  }
})

// See-through cup: on-screen button, legend row and V key; remembered between visits
const clearBtn = document.getElementById('clearBtn')!
const clearLegend = document.getElementById('clearLegend')!
function setClear(on: boolean) {
  if (on !== renderer.clear) diag.log(`See-through ${on ? 'on' : 'off'}`)
  renderer.clear = on
  clearBtn.setAttribute('aria-pressed', String(on))
  clearLegend.classList.toggle('on', on)
  localStorage.setItem('mizu.clear', on ? '1' : '0')
}
setClear(localStorage.getItem('mizu.clear') === '1')
clearBtn.addEventListener('click', () => setClear(!renderer.clear))
clearLegend.addEventListener('click', () => setClear(!renderer.clear))
window.addEventListener('keydown', (e) => {
  if (e.repeat || alert.open) return
  if (e.code === 'KeyV') setClear(!renderer.clear)
  else if (e.code === 'KeyL') diag.toggle()
  else if (e.code === 'Escape' && diag.open) diag.toggle(false)
})

// Water volume: button top right opens a slider that changes the fill live
const fillBtn = document.getElementById('fillBtn')!
const fillPanel = document.getElementById('fillPanel')!
const fillRange = document.getElementById('fillRange') as HTMLInputElement
const fillMl = document.getElementById('fillMl')!
const fillPct = document.getElementById('fillPct')!
fillRange.min = String(FILL_MIN)
fillRange.max = String(FILL_MAX)
fillRange.step = String(FILL_STEP)
fillRange.value = String(fill)
const fillPos = (ml: number) => `${((ml - FILL_MIN) / (FILL_MAX - FILL_MIN)) * 100}%`
// Scale under the track: the ends, and a notch at the default
for (const el of fillPanel.querySelectorAll<HTMLElement>('.fill-scale [data-ml]')) el.style.left = fillPos(Number(el.dataset.ml))
let fillLogged = fill
function showFill() {
  const z = levelFor(fill), H = water.geometry.height
  fillMl.textContent = `${fill} ml`
  fillPct.textContent = `${Math.round((fill / mlAt(H)) * 100)}% of the brim · ${(H - z).toFixed(1)} cm to the rim`
  fillRange.setAttribute('aria-valuetext', `${fill} millilitres`)
  fillRange.style.setProperty('--p', fillPos(fill))
}
/**
 * Haptics while sliding, like detents: a light tick every 10 ml, a firmer
 * one on a 50 ml mark (the 250 ml default is one), and the firmest at either end.
 */
function fillHaptic(from: number, to: number) {
  if (to === FILL_MIN || to === FILL_MAX) buzz(HAPTIC.end)
  else if (fillMark(to) !== null) buzz(HAPTIC.mark)
  // A tick when the slider reaches or passes a multiple of 10, in either direction
  else if (to > from ? Math.floor(from / 10) !== Math.floor(to / 10) : Math.ceil(from / 10) !== Math.ceil(to / 10)) buzz(HAPTIC.tick)
}
function toggleFill(open = fillPanel.hidden) {
  fillPanel.hidden = !open
  fillBtn.setAttribute('aria-expanded', String(open))
  if (open) diag.toggle(false)
  else if (fill !== fillLogged) {
    diag.log(`Water set to ${fill} ml (${levelFor(fill).toFixed(2)} cm deep)`)
    fillLogged = fill
  }
}
// Drags snap onto the 50 ml marks; keys keep plain 5 ml steps, or they'd stick on a mark
let fillDragging = false
fillRange.addEventListener('pointerdown', () => (fillDragging = true))
for (const ev of ['pointerup', 'pointercancel', 'lostpointercapture'] as const) fillRange.addEventListener(ev, () => (fillDragging = false))
fillRange.addEventListener('input', () => {
  let next = Number(fillRange.value)
  if (fillDragging) {
    next = snapFill(next)
    if (String(next) !== fillRange.value) fillRange.value = String(next)
  }
  if (next === fill) return
  fillHaptic(fill, next)
  fill = next
  water.setFill(levelFor(fill))
  // Mid-spill, keep the episode and measure it from the new fill (a reset logged a new spill per step)
  if (spillFrom >= 0) spillFrom = water.fraction()
  localStorage.setItem('mizu.fillMl', String(fill))
  showFill()
})
fillBtn.addEventListener('click', () => toggleFill())
document.addEventListener('pointerdown', (e) => {
  if (!fillPanel.hidden && !fillPanel.contains(e.target as Node) && !fillBtn.contains(e.target as Node)) toggleFill(false)
})
window.addEventListener('keydown', (e) => {
  if (e.code === 'Escape' && !fillPanel.hidden) toggleFill(false)
})
showFill()

// Diagnostics: legend row, and what the log records
const diagLegend = document.getElementById('diagLegend')!
diagLegend.addEventListener('click', () => diag.toggle())
diag.onToggle = (open) => {
  diagLegend.classList.toggle('on', open)
  if (open && !fillPanel.hidden) toggleFill(false)
}
hud.onState = (label) => diag.log(`State: ${label}`, 'info')
pad.onChange((on) => diag.log(on ? 'Controller connected' : 'Controller disconnected'))

// Reduced motion: keep the water honest, but hold the camera still
const reduce = window.matchMedia('(prefers-reduced-motion: reduce)')
const applyMotion = () => (renderer.motion = reduce.matches ? 0 : 1)
reduce.addEventListener('change', applyMotion)
applyMotion()

// While the alert is up, the controller answers it: A confirms, B cancels
// In the demo they also trigger the crest and dip; with real sensors the road does that
controls.on('crest', () => (alert.open ? alert.choose('default') : sensorMode || vehicle.crest()))
controls.on('dip', () => (alert.open ? alert.choose('cancel') : sensorMode || vehicle.dip()))
hud.onRefill = () => {
  if (alert.open) return
  diag.log(`Refill (was ${Math.round(water.fraction() * 100)}%)`)
  water.reset()
  particles.reset()
  spillFrom = -1
}
controls.on('reset', () => {
  if (alert.open) return
  diag.log(sensorMode ? 'Reset cup' : 'Reset car and cup')
  if (sensorMode) sensorCar.reset()
  else vehicle.reset()
  water.reset()
  particles.reset()
  spillFrom = -1
})

// App mode: running as the installed Android app (Capacitor), or ?app in a
// browser to preview it. The screen fills the real display: no phone frame,
// no fake status bar, no legend.
const appMode = native || params.has('app')
if (appMode) document.documentElement.classList.add('app')

// Preview device: the phone frame the app is shown in. Each has its own frame
// artwork (drawn @3x) and screen size; see the device variables in style.css.
type DeviceId = 'iphone' | 'android'
const DEVICES: Record<DeviceId, { name: string; frame: string; fw: number; fh: number; sw: number; sh: number }> = {
  iphone: { name: 'iPhone 16', frame: '/iphone-16-frame.svg', fw: 437.667, fh: 891.333, sw: 393, sh: 852 },
  android: { name: 'Android Compact', frame: '/android-compact-frame.svg', fw: 445, fh: 947, sw: 412, sh: 917 },
}
const urlDevice = new URLSearchParams(location.search).get('device')
let deviceId: DeviceId =
  urlDevice === 'android' || urlDevice === 'iphone' ? urlDevice
  : localStorage.getItem('mizu.device') === 'android' ? 'android' : 'iphone'

// Fit the device to the window
const wrap = document.getElementById('deviceWrap')!
const device = document.getElementById('device')!
const frameImg = document.getElementById('frame') as HTMLImageElement
const switchBtns = document.querySelectorAll<HTMLButtonElement>('#deviceSwitch button')
let fitScale = 1

function setDevice(id: DeviceId, log = true) {
  deviceId = id
  const d = DEVICES[id]
  device.dataset.device = id
  hud.restyle()
  frameImg.src = d.frame
  for (const b of switchBtns) b.setAttribute('aria-checked', String(b.dataset.device === id))
  localStorage.setItem('mizu.device', id)
  fit()
  renderer.setScreen(d.sw, d.sh, fitScale)
  if (log) diag.log(`Device: ${d.name} (screen ${d.sw}×${d.sh})`)
}
for (const b of switchBtns) b.addEventListener('click', () => setDevice(b.dataset.device as DeviceId))

function fit() {
  const { fw, fh } = DEVICES[deviceId]
  const legend = window.innerWidth > 860 ? 316 : 0
  const s = Math.min(1, (window.innerHeight - 32) / fh, (window.innerWidth - 32 - legend) / fw)
  fitScale = s
  device.style.transform = `scale(${s})`
  wrap.style.width = `${fw * s}px`
  wrap.style.height = `${fh * s}px`
  // Draw at the screen's real resolution: display ratio × the frame's scale
  const before = renderer.canvasEl.width
  renderer.resize(s)
  hud.resize(s)
  const c = renderer.canvasEl
  if (c.width !== before) diag.log(`Canvas ${c.width}×${c.height} (screen ratio ${(devicePixelRatio * s).toFixed(2)})`, 'info')
}
/**
 * App mode: the scene fills the window. Phones are taller than the iPhone's
 * 393×852 shape, so the scene just runs further down. A wider shape (a tablet,
 * a desktop window) would push the cup off the bottom, so there the screen is
 * narrowed to the iPhone's shape and centred.
 */
const screenEl = document.querySelector<HTMLElement>('.screen')!
let appScreen = ''
function fitApp() {
  const h = window.innerHeight
  const w = Math.min(window.innerWidth, Math.floor((h * 393) / 852))
  if (`${w}×${h}` === appScreen) return
  appScreen = `${w}×${h}`
  screenEl.style.width = `${w}px`
  screenEl.style.left = `${Math.floor((window.innerWidth - w) / 2)}px`
  renderer.setScreen(w, h, 1)
  hud.resize(1)
  const c = renderer.canvasEl
  diag.log(`Screen ${appScreen}, canvas ${c.width}×${c.height} (screen ratio ${devicePixelRatio.toFixed(2)})`, 'info')
}

// Design panel: the home screen's colours, cup position and controls, changed live (saved here)
const design = new DesignPanel(renderer, screenEl)
if (!appMode) design.attach(document.querySelector<HTMLElement>('.stage')!, document.getElementById('legend')!, document.getElementById('designBtn') as HTMLButtonElement)

if (appMode) {
  device.dataset.device = 'app'
  window.addEventListener('resize', () => { appScreen = ''; fitApp() })
  fitApp()
} else {
  window.addEventListener('resize', fit)
  setDevice(deviceId, false)
}

// Real sensors: start listening, and measure the mount once readings arrive
if (sensorMode) {
  calibration.captureOffset = false
  motion.start((ok) => {
    if (!ok) {
      diag.log('No motion sensor readings: the water can\'t follow the car', 'error')
      return
    }
    diag.log(`Motion sensor on`, 'info')
    // The mount watch measures how the phone sits once it's still (see vehicle/mountWatch.ts)
  })
  gps.onStatus((s) => diag.log(`GPS: ${s}`, s === 'denied' || s === 'unavailable' ? 'warn' : 'info'))
  gps.start()
}

// Back from the background, the phone may sit differently; hold the water until that's checked
const drive = new DriveStats()
// Drives and their logs, kept in the browser (Settings → Drive history)
const recorder = new DriveRecorder()
diag.onEntry = (line) => recorder.line(line)
const settings = new Settings({
  recorder,
  version: VERSION,
  sensorMode,
  openLiveLog: () => diag.toggle(true),
  log: (m) => diag.log(m),
})
// Opening Settings closes the panels under it
new MutationObserver(() => {
  if (!settings.open) return
  if (!fillPanel.hidden) toggleFill(false)
  diag.toggle(false)
}).observe(document.getElementById('settings')!, { attributes: true, attributeFilter: ['hidden'] })
// Driving (phone only): above 10 km/h the controls dim; back after 5 s below 3 km/h
let driving = false
let slowFor = 0
window.addEventListener('pagehide', () => recorder.current && diag.log(`Page closed mid-drive: ${driveText(drive.s)}`, 'info'))
document.addEventListener('visibilitychange', () => {
  if (!sensorMode) return
  if (document.hidden) {
    if (drive.active) diag.log(`Drive so far: ${driveText(drive.s)}`, 'info')
  } else sensorCar.resumed()
})
const MOUNT_WHY = {
  first: () => 'Phone still: measuring the mount',
  noisy: () => 'The mount was measured on the move: measuring again',
  moved: (off: number) => `Phone moved in its mount (${off}° off): measuring again`,
  resume: (off: number) => `Back from the background, phone ${off}° off: measuring again`,
}

let felt: Forces = { ax: 0, ay: 0, az: 0 }
let last = performance.now()
let acc = 0
// Spill episodes for the log: from the first drop out until the pill stops showing Spilling
let spillFrom = -1
unlockAudio()
const speedWarning = new SpeedWarning()

function frame(now: number) {
  const dt = now - last
  acc += Math.min(0.1, dt / 1000)
  last = now
  controls.poll()
  const t0 = performance.now()
  while (acc >= STEP) {
    // Modal: the car coasts while the alert is up
    const raw = sensorMode
      ? sensorCar.step(STEP, motion.value, gps.speed)
      : vehicle.step(STEP, alert.open ? IDLE : controls.state)
    felt = calibration.apply(raw, STEP)
    const before = spillFrom < 0 ? water.fraction() : spillFrom
    const spills = water.step(STEP, felt)
    // Rumble once at the start of each spill, on the same step the water leaves
    if (spills.length && particles.sinceSpill > 0.5) pad.rumble()
    if (spills.length && spillFrom < 0) {
      spillFrom = before
      diag.log(`Spill started at ${kmhText(car.speed)}`, 'warn')
    }
    particles.spawn(spills, water, STEP)
    particles.step(STEP, felt, water)
    acc -= STEP
  }
  const phys = performance.now() - t0
  renderer.draw(car, water, particles)
  hud.update(felt, water, particles, car.speed)
  // Over the speed limit: chime now and every 1.2 s until back under
  const wasOver = speedWarning.over
  if (speedWarning.step(Number.isFinite(car.speed) ? Math.round(car.speed * 3.6) : NaN, Math.min(0.1, dt / 1000))) chime()
  if (speedWarning.over !== wasOver) diag.log(speedWarning.over ? `Over ${SPEED_LIMIT} km/h: chiming` : 'Back under the speed limit', speedWarning.over ? 'warn' : 'info')
  if (sensorMode) {
    const why = sensorCar.watch.wants
    if (why && calibration.phase === 'idle' && !alert.open) {
      diag.log(MOUNT_WHY[why](Math.round(sensorCar.watch.offAngle)), why === 'first' ? 'info' : 'warn')
      calibration.start()
    }
    const kmh = car.speed * 3.6
    if (!driving && kmh >= 10) {
      driving = true
      diag.log('Driving: controls dimmed', 'info')
      if (!fillPanel.hidden) toggleFill(false)
      if (alert.open) alert.choose('cancel')
      hud.setDriving(true)
    }
    slowFor = driving && !(kmh >= 3) ? slowFor + dt / 1000 : 0
    if (driving && slowFor > 5) {
      driving = false
      diag.log('Stopped: controls back', 'info')
      hud.setDriving(false)
    }
  }
  // Drives are recorded in the preview too (the keyboard car), so the history shows something
  const counting = sensorMode ? sensorCar.hold < 0.05 && calibration.phase === 'idle' : calibration.phase === 'idle'
  const wasActive = drive.active
  const ended = drive.step(Math.min(0.1, dt / 1000), car.speed, felt, counting, hud.sloshing)
  if (!wasActive && drive.active) {
    recorder.begin(drive.s, fill, !sensorMode)
    diag.log(`Drive started at ${kmhText(car.speed)}`)
  }
  if (ended) {
    diag.log(`Drive: ${driveText(ended)}`)
    recorder.finish()
  }
  recorder.tick()
  // A logged spill lasts while drops keep leaving (SPILL_HOLD), so one slosh is one entry
  if (spillFrom >= 0 && !hud.spilling && particles.sinceSpill >= SPILL_HOLD) {
    const left = water.fraction()
    diag.log(`Spill ended: ${lossText(spillFrom - left)}, ${(left * 100).toFixed(1)}% left`, 'warn')
    drive.spill((spillFrom - left) * mlAt(water.fullLevel))
    spillFrom = -1
  }
  diag.frame(dt, phys)
  requestAnimationFrame(frame)
}
requestAnimationFrame(frame)

/** Water in the cup up to level z, ml (the cup is a frustum, so cm³ = ml). */
function mlAt(z: number) {
  const g = water.geometry
  const k = (g.rTop - g.rBottom) / g.height
  return Math.abs(k) < 1e-9 ? Math.PI * g.rBottom ** 2 * z : (Math.PI * ((g.rBottom + k * z) ** 3 - g.rBottom ** 3)) / (3 * k)
}

/** The depth that holds this much water, cm (inverse of mlAt). */
function levelFor(ml: number) {
  const g = water.geometry
  const k = (g.rTop - g.rBottom) / g.height
  return Math.abs(k) < 1e-9 ? ml / (Math.PI * g.rBottom ** 2) : (Math.cbrt(g.rBottom ** 3 + (3 * k * ml) / Math.PI) - g.rBottom) / k
}

/** A lost fraction of the cup as "lost 0.04% (0.1 ml)": percent to two decimals below 0.1%, ml to one below 10 (at the current fill). */
function lossText(lost: number) {
  const full = mlAt(water.fullLevel)
  const pct = lost * 100
  const ml = lost * full
  return `lost ${pct < 0.005 ? '<0.01' : pct < 0.1 ? pct.toFixed(2) : pct.toFixed(1)}% (${ml < 0.1 ? '<0.1' : ml < 10 ? ml.toFixed(1) : Math.round(ml)} ml)`
}

diag.stats = () => {
  const t = diag.timing()
  const c = renderer.canvasEl
  return [
    ['fps', t.fps.toFixed(0)],
    ['frame', `${t.mean.toFixed(1)} ms`],
    ['p95', `${t.p95.toFixed(1)} ms`],
    ['worst', `${t.worst.toFixed(1)} ms`],
    ['physics', `${t.phys.toFixed(2)} ms`],
    ['model', modelId],
    ['water', `${(water.fraction() * 100).toFixed(1)}%`],
    ['margin', `${water.margin.toFixed(2)} cm`],
    ['g eff', water.gEff.toFixed(2)],
    ['drops', String(particles.drops.length)],
    ['speed', kmhText(car.speed)],
    ['calib', calibration.phase],
    ...(sensorMode
      ? ([
          ['motion', motion.value ? `${motion.rate.toFixed(0)} Hz` : 'none'],
          ['forces', `${felt.ax.toFixed(2)} ${felt.ay.toFixed(2)} ${felt.az.toFixed(2)} g`],
          ['mount', (sensorCar.frame ? `noise ${sensorCar.mountNoise.toFixed(2)} · ${sensorCar.watch.offAngle.toFixed(0)}° off` : 'not measured') + (sensorCar.watch.holding ? ' · held' : '')],
          ['drive', drive.active ? `${drive.s.km.toFixed(1)} km · ${drive.s.brake.toFixed(2)}/${drive.s.accel.toFixed(2)}/${drive.s.side.toFixed(2)} g` : 'none'],
          ['gps', gps.accuracy == null ? gps.status : `${gps.status} ±${Math.round(gps.accuracy)} m`],
        ] as [string, string][])
      : []),
    ['pad', pad.connected ? 'yes' : 'no'],
    ['canvas', `${c.width}×${c.height}`],
  ]
}
diag.log(`Started: ${appMode ? 'app' : DEVICES[deviceId].name}, ${sensorMode ? 'real sensors' : 'demo car'}, model ${modelId}, see-through ${renderer.clear ? 'on' : 'off'}, window ${innerWidth}×${innerHeight} @${devicePixelRatio}×, canvas ${renderer.canvasEl.width}×${renderer.canvasEl.height}`, 'info')


// Handy in the console while tuning
Object.assign(window, {
  mizu: {
    vehicle, sensorCar, motion, gps, car, particles, controls, renderer, pad, calibration, alert, setModel, diag,
    get water() { return water },
    get model() { return modelId },
  },
})
