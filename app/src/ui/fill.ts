/** Water in the cup, ml: the slider's range, step and default. */
export const FILL_MIN = 50, FILL_MAX = 310, FILL_STEP = 5, FILL_DEFAULT = 250

/** The slider's magnetic marks: every 50 ml from 100 to 300 (the 250 default is one). */
export const FILL_MARKS = [100, 150, 200, 250, 300]
/** Within this many ml of a mark, a drag lands on the mark. */
export const FILL_SNAP = 10

/**
 * Where a dragged slider settles: on a mark when within FILL_SNAP of it,
 * otherwise where the finger is (in FILL_STEP steps). The ends stay
 * reachable: 310 doesn't snap down to 300.
 * Only for drags; keys move in plain steps, or they'd stick on a mark.
 */
export function snapFill(ml: number): number {
  const v = Math.min(FILL_MAX, Math.max(FILL_MIN, Math.round(ml / FILL_STEP) * FILL_STEP))
  if (v === FILL_MIN || v === FILL_MAX) return v
  for (const m of FILL_MARKS) if (Math.abs(v - m) <= FILL_SNAP) return m
  return v
}

/** The mark `ml` sits on, or null. */
export const fillMark = (ml: number): number | null => (FILL_MARKS.includes(ml) ? ml : null)
