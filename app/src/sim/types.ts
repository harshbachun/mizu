/** Accelerations felt by the car body, in g. */
export interface Forces {
  /** Lateral. + = car accelerating to the right (right-hand corner). */
  ax: number
  /** Longitudinal. + = car accelerating forwards. */
  ay: number
  /** Vertical, excluding gravity. + = car accelerating upwards. */
  az: number
}

/** A truncated cone, in centimetres. */
export interface CupGeometry {
  rTop: number
  rBottom: number
  height: number
}

/** Water above the rim at one point on the wall this step. */
export interface SpillEvent {
  /** Angle around the cup in radians. 0 = right, PI/2 = towards the front of the car. */
  angle: number
  /** Height of water above the rim, cm. */
  amount: number
}

/**
 * Any water simulation Mizu can run. Coordinates (u, w) are normalised to the
 * cup: u across (-1 left … 1 right), w along the car (-1 driver side … 1 front).
 * Swap the implementation in main.ts to try a better model.
 */
export interface WaterModel {
  readonly geometry: CupGeometry
  /** The fill the cup starts at and refills to, cm above the floor. */
  readonly fullLevel: number
  /** Mean surface height above the cup floor, cm. */
  readonly level: number
  /** Gravity the water currently feels, in g. */
  readonly gEff: number
  /** Distance from the highest point of the surface to the rim, cm (negative while spilling). */
  readonly margin: number
  step(dt: number, forces: Forces): SpillEvent[]
  /** Surface displacement from `level` at (u, w), cm. */
  height(u: number, w: number): number
  radiusAt(z: number): number
  /** Remaining water as a fraction of a full cup. */
  fraction(): number
  reset(): void
  /** Change how much water is in the cup now, cm above the floor; this becomes the new full. Waves carry on. */
  setFill(level: number): void
  /** Optional: calm the surface without changing how much water is left. */
  settle?(): void
}

/** Gravity in cm/s². */
export const G = 981
