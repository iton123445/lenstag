package com.lenstag.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Each player wears a shirt/vest of one of these colors. The camera reads the
 * color of the torso it is aimed at to decide WHO was shot.
 * [hue] is in degrees (0..360), [argb] is used to paint the UI.
 */
enum class TeamColor(val label: String, val hue: Float, val argb: Int) {
    RED("Red", 0f, 0xFFE53935.toInt()),
    ORANGE("Orange", 28f, 0xFFFB8C00.toInt()),
    YELLOW("Yellow", 55f, 0xFFFDD835.toInt()),
    GREEN("Green", 125f, 0xFF43A047.toInt()),
    CYAN("Cyan", 185f, 0xFF00ACC1.toInt()),
    BLUE("Blue", 225f, 0xFF1E88E5.toInt()),
    PURPLE("Purple", 275f, 0xFF8E24AA.toInt()),
    PINK("Pink", 325f, 0xFFEC407A.toInt());

    companion object {
        fun fromName(name: String): TeamColor? = entries.firstOrNull { it.name == name }
    }
}

object ColorMatcher {
    /** Pixels less colorful / darker / brighter than this are ignored (skin, shadows, white, grey). */
    const val MIN_SATURATION = 0.38f
    const val MIN_VALUE = 0.18f
    /** At least this share of sampled pixels must be colorful to trust the reading. */
    const val MIN_COLORFUL_SHARE = 0.15f
    const val DEFAULT_MAX_DISTANCE = 32f

    private const val BINS = 36

    fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    /** Returns hue in degrees, saturation and value in 0..1. */
    fun rgbToHsv(r: Int, g: Int, b: Int): FloatArray {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val delta = mx - mn
        var h = when {
            delta == 0f -> 0f
            mx == rf -> 60f * (((gf - bf) / delta) % 6f)
            mx == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }
        if (h < 0f) h += 360f
        val s = if (mx == 0f) 0f else delta / mx
        return floatArrayOf(h, s, mx)
    }

    /**
     * Finds the dominant hue among colorful pixels (ARGB ints), or null when the
     * area is mostly grey/black/white/skin so no player color can be trusted.
     */
    fun dominantHue(pixels: IntArray): Float? {
        if (pixels.isEmpty()) return null
        val weights = FloatArray(BINS)
        var colorful = 0
        for (p in pixels) {
            val hsv = rgbToHsv((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
            if (hsv[1] < MIN_SATURATION || hsv[2] < MIN_VALUE) continue
            colorful++
            val bin = ((hsv[0] / 360f) * BINS).toInt().coerceIn(0, BINS - 1)
            weights[bin] += hsv[1] * hsv[2]
        }
        if (colorful < pixels.size * MIN_COLORFUL_SHARE) return null
        // Pick the best window of three neighbouring bins, then return its weighted centre.
        var best = 0
        var bestWeight = -1f
        for (i in 0 until BINS) {
            val w = weights[(i + BINS - 1) % BINS] + weights[i] + weights[(i + 1) % BINS]
            if (w > bestWeight) { bestWeight = w; best = i }
        }
        if (bestWeight <= 0f) return null
        // Circular weighted mean of the three bins.
        var x = 0.0
        var y = 0.0
        for (off in -1..1) {
            val bin = (best + off + BINS) % BINS
            val angle = Math.toRadians(((bin + 0.5) * 360.0 / BINS))
            x += weights[bin] * kotlin.math.cos(angle)
            y += weights[bin] * kotlin.math.sin(angle)
        }
        var deg = Math.toDegrees(kotlin.math.atan2(y, x)).toFloat()
        if (deg < 0f) deg += 360f
        return deg
    }

    /** Closest color among [candidates] (the colors actually in the match), if close enough. */
    fun match(
        hue: Float,
        candidates: Collection<TeamColor>,
        maxDistance: Float = DEFAULT_MAX_DISTANCE,
    ): TeamColor? = candidates
        .map { it to hueDistance(hue, it.hue) }
        .filter { it.second <= maxDistance }
        .minByOrNull { it.second }
        ?.first
}
