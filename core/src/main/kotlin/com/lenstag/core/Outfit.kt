package com.lenstag.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A player's outfit "fingerprint": the mix of colors on the upper chest and on
 * the lower chest/belly. Each phone scans its own player's outfit before the
 * match and shares it; when you shoot, the outfit under the crosshair is
 * compared with everyone's scan to decide who was hit.
 *
 * Each region is a histogram of 15 bins: 12 hues (red, orange, yellow ...
 * every 30 degrees) plus black, grey and white, so any shirt works, including
 * plain black, white or grey ones. Values are stored rounded to 0..[STEPS]
 * so the outfit travels as a short text and arrives exactly the same.
 */
class Outfit private constructor(private val q: IntArray) {
    companion object {
        const val HUE_BINS = 12
        const val BLACK = HUE_BINS
        const val GREY = HUE_BINS + 1
        const val WHITE = HUE_BINS + 2
        const val BINS = HUE_BINS + 3
        const val REGIONS = 2
        const val STEPS = 35

        /** Outfits closer than this (0 = identical, 1 = nothing in common) can be the same person. */
        const val SAME_PERSON_MAX = 0.45f
        /** The best match must beat the runner-up by this much, or we can't tell who it is. */
        const val AMBIGUITY_MARGIN = 0.15f

        private const val DARK_VALUE = 0.22f
        private const val GREY_SATURATION = 0.25f
        private const val WHITE_VALUE = 0.70f

        /** Builds an outfit from pixels (ARGB ints) of the upper and lower torso. */
        fun fromPixels(upper: IntArray, lower: IntArray): Outfit? {
            if (upper.isEmpty() || lower.isEmpty()) return null
            return quantize(histogram(upper) + histogram(lower))
        }

        /** Combines several scans of the same person into one steadier fingerprint. */
        fun average(scans: List<Outfit>): Outfit? {
            if (scans.isEmpty()) return null
            val sum = FloatArray(BINS * REGIONS)
            for (s in scans) for (i in sum.indices) sum[i] += s.q[i].toFloat() / STEPS
            return quantize(FloatArray(sum.size) { sum[it] / scans.size })
        }

        /**
         * The candidate whose outfit is closest to [seen], or null when nobody is
         * close enough or two players look too much alike to tell apart.
         */
        fun <T> bestMatch(seen: Outfit, candidates: List<Pair<T, Outfit>>): Pair<T, Float>? {
            val ranked = candidates.map { it.first to seen.distance(it.second) }.sortedBy { it.second }
            val best = ranked.firstOrNull() ?: return null
            if (best.second > SAME_PERSON_MAX) return null
            val second = ranked.getOrNull(1)
            if (second != null && second.second - best.second < AMBIGUITY_MARGIN) return null
            return best
        }

        fun decode(s: String): Outfit? {
            if (s.length != BINS * REGIONS) return null
            val q = IntArray(s.length)
            for (i in s.indices) {
                val v = Character.digit(s[i], 36)
                if (v !in 0..STEPS) return null
                q[i] = v
            }
            return Outfit(q)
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

        private fun histogram(pixels: IntArray): FloatArray {
            val h = FloatArray(BINS)
            for (p in pixels) {
                val hsv = rgbToHsv((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
                when {
                    hsv[2] < DARK_VALUE -> h[BLACK] += 1f
                    hsv[1] < GREY_SATURATION -> h[if (hsv[2] >= WHITE_VALUE) WHITE else GREY] += 1f
                    else -> {
                        // Share each pixel between the two nearest hue bins, so a
                        // hue sitting on a border doesn't flip between bins.
                        val pos = hsv[0] / (360f / HUE_BINS) - 0.5f
                        val lo = floor(pos).toInt()
                        val frac = pos - lo
                        h[(lo + HUE_BINS) % HUE_BINS] += 1f - frac
                        h[(lo + 1 + HUE_BINS) % HUE_BINS] += frac
                    }
                }
            }
            val total = h.sum()
            if (total > 0f) for (i in h.indices) h[i] /= total
            return h
        }

        private fun quantize(values: FloatArray) =
            Outfit(IntArray(values.size) { (values[it] * STEPS + 0.5f).toInt().coerceIn(0, STEPS) })
    }

    /** 0 = identical outfits, 1 = nothing in common. */
    fun distance(other: Outfit): Float {
        var total = 0f
        for (r in 0 until REGIONS) {
            var l1 = 0f
            for (b in 0 until BINS) {
                val i = r * BINS + b
                l1 += abs(q[i] - other.q[i]).toFloat() / STEPS
            }
            total += min(1f, l1 / 2f)
        }
        return total / REGIONS
    }

    fun encode(): String = buildString { for (v in q) append(Character.forDigit(v, 36)) }

    /** Up to three display colors (ARGB), most common first, for showing the outfit on screen. */
    fun swatches(): List<Int> {
        val weight = FloatArray(BINS)
        for (r in 0 until REGIONS) for (b in 0 until BINS) weight[b] += q[r * BINS + b].toFloat()
        val total = weight.sum().takeIf { it > 0f } ?: return emptyList()
        return (0 until BINS)
            .filter { weight[it] / total >= 0.12f }
            .sortedByDescending { weight[it] }
            .take(3)
            .map { binColor(it) }
    }

    private fun binColor(bin: Int): Int = when (bin) {
        BLACK -> 0xFF262626.toInt()
        GREY -> 0xFF8C8C8C.toInt()
        WHITE -> 0xFFF2F2F2.toInt()
        else -> hsvToArgb(bin * (360f / HUE_BINS) + 360f / HUE_BINS / 2, 0.8f, 0.92f)
    }

    private fun hsvToArgb(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = v - c
        val (r, g, b) = when ((h / 60f).toInt() % 6) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(f: Float) = ((f + m) * 255).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    override fun equals(other: Any?) = other is Outfit && q.contentEquals(other.q)
    override fun hashCode() = q.contentHashCode()
    override fun toString() = "Outfit(${encode()})"
}
