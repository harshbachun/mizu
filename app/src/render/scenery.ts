import type { Car } from '../vehicle/types'
import { theme } from './theme'

/** Scene width in points; every device draws the same 393-pt-wide scene. */
export const W = 393
/** Scene height in points: 852 on the iPhone, taller on narrower-aspect screens. */
export let H = 852
export function setSceneHeight(h: number) {
  H = h
}
const CX = W / 2

/** Fixed star field, seeded. */
const STARS = (() => {
  let s = 7
  const rnd = () => ((s = (s * 16807) % 2147483647) / 2147483647)
  return Array.from({ length: 46 }, () => ({ x: rnd() * (W + 160) - 80, y: rnd() * 220, r: 0.4 + rnd() * 0.9, a: 0.25 + rnd() * 0.6 }))
})()

function ridge(x: number, seed: number, f: number) {
  return (
    Math.sin(x * f + seed) * 0.5 +
    Math.sin(x * f * 2.3 + seed * 1.7) * 0.28 +
    Math.sin(x * f * 5.1 + seed * 0.3) * 0.12
  )
}

/** Pre-dawn mountain road through the windscreen. Everything here is outside the car. */
export function drawScenery(ctx: CanvasRenderingContext2D, v: Car, dashTop: number, motion = 1) {
  const hy = 236 + (-v.pitch * 46 + v.heave * 0.6) * motion
  const T = theme()
  ctx.save()
  ctx.translate(CX, hy)
  ctx.rotate(-v.roll * 0.07 * motion)
  ctx.translate(-CX, -hy)

  // Sky: the blue hour before a tofu run
  const sky = ctx.createLinearGradient(0, hy - 250, 0, hy + 4)
  for (const [at, c] of T.sky) sky.addColorStop(at, c)
  ctx.fillStyle = sky
  ctx.fillRect(-120, hy - 420, W + 240, 430)

  const drift = v.heading * 6
  for (const s of STARS) {
    const x = ((s.x - drift * 0.2) % (W + 160) + W + 160) % (W + 160) - 80
    ctx.globalAlpha = s.a * Math.max(0, 1 - s.y / 200) * T.stars
    ctx.fillStyle = '#e8eeff'
    ctx.beginPath()
    ctx.arc(x, hy - 250 + s.y, s.r, 0, Math.PI * 2)
    ctx.fill()
  }
  ctx.globalAlpha = 1

  // Mountains, two layers of parallax
  const layer = (base: number, amp: number, f: number, seed: number, off: number, color: string) => {
    ctx.fillStyle = color
    ctx.beginPath()
    ctx.moveTo(-120, hy + 2)
    for (let x = -120; x <= W + 120; x += 5) ctx.lineTo(x, hy - base - amp * (0.6 + ridge(x + off, seed, f)))
    ctx.lineTo(W + 120, hy + 2)
    ctx.closePath()
    ctx.fill()
  }
  layer(34, 30, 0.011, 1.3, drift * 0.35, T.mountainFar)
  layer(10, 22, 0.02, 4.1, drift * 0.9, T.mountainNear)

  // Ground
  const ground = ctx.createLinearGradient(0, hy, 0, dashTop + 40)
  ground.addColorStop(0, T.ground[0])
  ground.addColorStop(1, T.ground[1])
  ctx.fillStyle = ground
  ctx.fillRect(-120, hy, W + 240, dashTop + 120 - hy)

  // Road
  const bottom = dashTop + 30
  const left: [number, number][] = []
  const right: [number, number][] = []
  const rows: { y: number; c: number; hw: number; p: number }[] = []
  for (let y = hy + 1; y <= bottom; y += 2) {
    const p = (y - hy) / (bottom - hy)
    const c = CX + v.curve * 150 * (1 - p) * (1 - p) - v.curve * 10
    const hw = 3 + 230 * p
    left.push([c - hw, y])
    right.push([c + hw, y])
    rows.push({ y, c, hw, p })
  }
  ctx.fillStyle = T.road
  ctx.beginPath()
  left.forEach(([x, y], i) => (i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)))
  for (let i = right.length - 1; i >= 0; i--) ctx.lineTo(right[i][0], right[i][1])
  ctx.closePath()
  ctx.fill()

  // Headlight pool
  const glow = ctx.createRadialGradient(CX, bottom + 10, 10, CX, bottom + 10, 240)
  glow.addColorStop(0, T.glow)
  glow.addColorStop(1, 'rgba(255, 214, 160, 0)')
  ctx.fillStyle = glow
  ctx.fillRect(-120, hy, W + 240, bottom - hy + 40)

  // Edge lines, centre dashes, guard rail posts
  for (const r of rows) {
    const fade = Math.min(1, r.p * 5)
    const s = 5 / Math.max(r.p, 0.01) // metres ahead
    ctx.fillStyle = `rgba(${T.edge}, ${0.55 * fade})`
    const lw = 0.6 + 2.2 * r.p
    ctx.fillRect(r.c - r.hw + 4 * r.p, r.y, lw, 2)
    ctx.fillRect(r.c + r.hw - 4 * r.p - lw, r.y, lw, 2)
    if (((s + v.distance) / 8) % 1 < 0.42) {
      const dw = 0.8 + 4.5 * r.p
      ctx.fillStyle = `rgba(${T.dash}, ${0.85 * fade})`
      ctx.fillRect(r.c - dw / 2, r.y, dw, 2)
    }
    if (((s + v.distance) / 3.5) % 1 < 0.1) {
      ctx.fillStyle = `rgba(${T.rail}, ${0.5 * fade})`
      const ph = 3 + 26 * r.p
      ctx.fillRect(r.c + r.hw * 1.14, r.y - ph, 0.8 + 2 * r.p, ph)
    }
  }
  // Guard rail
  ctx.strokeStyle = `rgba(${T.rail}, 0.45)`
  ctx.lineWidth = 1.2
  ctx.beginPath()
  rows.forEach((r, i) => {
    const x = r.c + r.hw * 1.14, y = r.y - (3 + 22 * r.p)
    i ? ctx.lineTo(x, y) : ctx.moveTo(x, y)
  })
  ctx.stroke()

  ctx.restore()

  // Roof and A-pillars (part of the car, so not rotated)
  const roof = ctx.createLinearGradient(0, 0, 0, 70)
  roof.addColorStop(0, T.roof)
  roof.addColorStop(1, T.roof + '00')
  ctx.fillStyle = roof
  ctx.fillRect(0, 0, W, 70)
  ctx.fillStyle = T.pillar
  ctx.beginPath()
  ctx.moveTo(0, 0); ctx.lineTo(58, 0); ctx.lineTo(10, dashTop - 30); ctx.lineTo(0, dashTop - 20)
  ctx.closePath(); ctx.fill()
  ctx.beginPath()
  ctx.moveTo(W, 0); ctx.lineTo(W - 58, 0); ctx.lineTo(W - 10, dashTop - 30); ctx.lineTo(W, dashTop - 20)
  ctx.closePath(); ctx.fill()
}
