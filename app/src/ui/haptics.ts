/**
 * Vibrate on devices that can. Browsers refuse (and log an error) before the
 * user has interacted with the page, so skip it until then.
 */
export function buzz(pattern: number | number[]) {
  const ua = (navigator as Navigator & { userActivation?: { hasBeenActive: boolean } }).userActivation
  if (ua && !ua.hasBeenActive) return
  navigator.vibrate?.(pattern)
}
