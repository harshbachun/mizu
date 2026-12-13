/**
 * Turns a deliberate tap on the cup into an action. A tap must start and end
 * on the cup, move less than 10 pt and last under 600 ms, so brushing the
 * screen, dragging across it or resting a thumb on it does nothing.
 */
export function onCupTap(
  canvas: HTMLCanvasElement,
  hit: (x: number, y: number) => boolean,
  action: () => void,
  enabled: () => boolean,
) {
  const SLOP = 10
  const MAX_MS = 600
  let start: { x: number; y: number; t: number; id: number } | null = null

  const toScreen = (e: PointerEvent) => {
    const r = canvas.getBoundingClientRect()
    const k = 393 / r.width
    return { x: (e.clientX - r.left) * k, y: (e.clientY - r.top) * k }
  }

  canvas.addEventListener('pointerdown', (e) => {
    if (!enabled() || !e.isPrimary) return
    const p = toScreen(e)
    if (!hit(p.x, p.y)) return
    start = { ...p, t: performance.now(), id: e.pointerId }
    canvas.setPointerCapture(e.pointerId)
  })
  canvas.addEventListener('pointerup', (e) => {
    const s = start
    start = null
    if (!s || e.pointerId !== s.id || !enabled()) return
    const p = toScreen(e)
    const moved = Math.hypot(p.x - s.x, p.y - s.y)
    if (moved < SLOP && performance.now() - s.t < MAX_MS && hit(p.x, p.y)) action()
  })
  canvas.addEventListener('pointercancel', () => (start = null))
  // Pointer cursor over the cup on desktop
  canvas.addEventListener('pointermove', (e) => {
    if (e.pointerType !== 'mouse') return
    const p = toScreen(e)
    canvas.classList.toggle('over-cup', enabled() && hit(p.x, p.y))
  })
}
