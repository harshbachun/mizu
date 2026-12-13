import type { Forces } from '../sim/types'

/**
 * What the scene and HUD read from the car, whatever moves it: the simulated
 * demo car (vehicle.ts) or the real one, measured by the phone (sensorCar.ts).
 */
export interface Car {
  /** Forces on the car this step, g (the camera's head bob uses the vertical one). */
  readonly forces: Forces
  /** m/s; NaN when unknown (no GPS speed yet). */
  readonly speed: number
  /** Camera motion, from the forces. */
  readonly pitch: number
  readonly roll: number
  readonly heave: number
  /** −1 … 1: how hard the road bends, for drawing it. */
  readonly curve: number
  /** m travelled, for the road markings. */
  readonly distance: number
  readonly heading: number
}
