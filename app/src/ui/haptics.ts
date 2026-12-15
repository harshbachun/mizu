/**
 * Vibrate on devices that can. Browsers refuse (and log an error) before the
 * user has interacted with the page, so skip it until then.
 */
export function buzz(pattern: number | number[]) {
  const ua = (navigator as Navigator & { userActivation?: { hasBeenActive: boolean } }).userActivation
  if (ua && !ua.hasBeenActive) return
  navigator.vibrate?.(pattern)
}

/**
 * Mizu's vibrations, ms, the same as the native app's `Haptics.kt`. Many
 * phones have a coin motor that needs 15–20 ms to spin up enough to be felt
 * (5–14 ms pulses did nothing on a Galaxy A52), so even the light tick is 18 ms.
 */
export const HAPTIC = {
  /** The slider passing a 10 ml step. */
  tick: 18,
  /** The slider landing on a 50 ml mark. */
  mark: 32,
  /** The slider at either end. */
  end: 55,
  /** Water left the cup. */
  spill: 80,
  /** Calibration done: two short pulses. */
  calibrated: [35, 80, 35],
}
