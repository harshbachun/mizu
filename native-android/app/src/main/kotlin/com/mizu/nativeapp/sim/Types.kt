package com.mizu.nativeapp.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow

/** Accelerations felt by the car body, in g. Mutable so the 120 Hz loop allocates nothing. */
class Forces(
    /** Lateral. + = car accelerating to the right (right-hand corner). */
    var ax: Double = 0.0,
    /** Longitudinal. + = car accelerating forwards. */
    var ay: Double = 0.0,
    /** Vertical, excluding gravity. + = car accelerating upwards. */
    var az: Double = 0.0,
) {
    fun set(x: Double, y: Double, z: Double): Forces {
        ax = x; ay = y; az = z
        return this
    }
    fun set(o: Forces) = set(o.ax, o.ay, o.az)
    override fun toString() = "%.2f %.2f %.2f".format(ax, ay, az)
}

/** A truncated cone, in centimetres. */
data class CupGeometry(val rTop: Double, val rBottom: Double, val height: Double) {
    private val k get() = (rTop - rBottom) / height

    fun radiusAt(z: Double) = rBottom + (rTop - rBottom) * z / height

    /** Water up to depth z, ml (cm³). */
    fun mlAt(z: Double): Double =
        if (abs(k) < 1e-9) PI * rBottom * rBottom * z
        else PI * ((rBottom + k * z).pow(3) - rBottom.pow(3)) / (3 * k)

    /** The depth that holds this much water, cm (inverse of mlAt). */
    fun levelFor(ml: Double): Double =
        if (abs(k) < 1e-9) ml / (PI * rBottom * rBottom)
        else (cbrt(rBottom.pow(3) + 3 * k * ml / PI) - rBottom) / k
}

/** Water above the rim at one point on the wall this step. */
class SpillEvent(
    /** Angle around the cup in radians. 0 = right, PI/2 = towards the front of the car. */
    var angle: Double = 0.0,
    /** Height of water above the rim, cm. */
    var amount: Double = 0.0,
)

/** Gravity in cm/s². */
const val G_CM = 981.0
