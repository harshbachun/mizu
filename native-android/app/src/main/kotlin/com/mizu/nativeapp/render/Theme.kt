package com.mizu.nativeapp.render

import android.graphics.Color

/**
 * Scene palettes for the system appearance. Dark is the blue hour before
 * dawn; light is the same road just after sunrise. The car's dash and the cup
 * stay the same, only the world outside and the trim change.
 */
class Theme(
    val night: Boolean,
    val skyStops: FloatArray,
    val skyColors: IntArray,
    val stars: Float,
    val mountainFar: Int,
    val mountainNear: Int,
    val ground0: Int,
    val ground1: Int,
    val road: Int,
    val glow: Int,
    /** RGB only; alpha is applied per row. */
    val edge: Int,
    val dash: Int,
    val rail: Int,
    val roof: Int,
    val pillar: Int,
    val dashLip: Int,
    // Interface on top of the scene
    val fg: Int,
    val fg2: Int,
    val glassTint: Int,
    val cardTint: Int,
    val accent: Int,
) {
    companion object {
        private fun rgba(r: Int, g: Int, b: Int, a: Double) = Color.argb((a * 255).toInt(), r, g, b)

        val NIGHT = Theme(
            night = true,
            skyStops = floatArrayOf(0f, 0.45f, 0.78f, 0.93f, 1f),
            skyColors = intArrayOf(0xFF0D1222.toInt(), 0xFF1F2B4A.toInt(), 0xFF52668F.toInt(), 0xFFB49A95.toInt(), 0xFFE2B48D.toInt()),
            stars = 1f,
            mountainFar = 0xFF34415F.toInt(),
            mountainNear = 0xFF1D2639.toInt(),
            ground0 = 0xFF141A29.toInt(),
            ground1 = 0xFF0C1019.toInt(),
            road = 0xFF252B3B.toInt(),
            glow = rgba(255, 214, 160, 0.22),
            edge = Color.rgb(222, 228, 240),
            dash = Color.rgb(240, 200, 120),
            rail = Color.rgb(170, 180, 200),
            roof = 0xFF07090F.toInt(),
            pillar = 0xFF080B12.toInt(),
            dashLip = rgba(160, 180, 220, 0.22),
            fg = Color.WHITE,
            fg2 = rgba(255, 255, 255, 0.66),
            // No backdrop blur on a canvas, so the glass is a little denser than the web's
            glassTint = rgba(44, 52, 74, 0.55),
            cardTint = rgba(44, 52, 74, 0.6),
            accent = 0xFF9FD6F5.toInt(),
        )

        val DAY = Theme(
            night = false,
            skyStops = floatArrayOf(0f, 0.5f, 0.82f, 0.95f, 1f),
            skyColors = intArrayOf(0xFF5D8FCF.toInt(), 0xFF93BBE6.toInt(), 0xFFCFE0F0.toInt(), 0xFFF2E6D6.toInt(), 0xFFF7E2C4.toInt()),
            stars = 0f,
            mountainFar = 0xFF9DB2CC.toInt(),
            mountainNear = 0xFF6E8A74.toInt(),
            ground0 = 0xFF55705A.toInt(),
            ground1 = 0xFF34463A.toInt(),
            road = 0xFF5F6571.toInt(),
            glow = rgba(255, 240, 210, 0.0),
            edge = Color.rgb(245, 247, 250),
            dash = Color.rgb(246, 196, 84),
            rail = Color.rgb(215, 222, 230),
            roof = 0xFFCFCCC4.toInt(),
            pillar = 0xFFC3BFB6.toInt(),
            dashLip = rgba(220, 235, 255, 0.35),
            fg = 0xFF141A28.toInt(),
            fg2 = rgba(20, 26, 40, 0.62),
            glassTint = rgba(255, 255, 255, 0.62),
            cardTint = rgba(44, 52, 74, 0.6),
            accent = 0xFF2F86C8.toInt(),
        )
    }
}

/** A colour with a new alpha (0..1). */
fun Int.withAlpha(a: Double): Int = Color.argb((a.coerceIn(0.0, 1.0) * 255).toInt(), Color.red(this), Color.green(this), Color.blue(this))
