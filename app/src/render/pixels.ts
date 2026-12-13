/**
 * Screen pixels per CSS pixel inside the phone frame: the display's
 * devicePixelRatio times the CSS scale on the frame. Rounded to 1/8 so tiny
 * window drags don't reallocate canvases, and capped at 3.
 */
export function screenRatio(scale = 1): number {
  const r = (window.devicePixelRatio || 1) * scale
  return Math.min(3, Math.max(0.5, Math.round(r * 8) / 8))
}
