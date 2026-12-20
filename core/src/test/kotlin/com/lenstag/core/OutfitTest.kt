package com.lenstag.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

/** Pixels for a solid patch with a little noise, like a real shirt under light. */
internal fun patch(r: Int, g: Int, b: Int, n: Int = 100, seed: Int = 1): IntArray {
    val rnd = kotlin.random.Random(seed)
    fun j(v: Int) = (v + rnd.nextInt(-12, 13)).coerceIn(0, 255)
    return IntArray(n) { argb(j(r), j(g), j(b)) }
}

internal fun outfit(upper: IntArray, lower: IntArray = upper) = Outfit.fromPixels(upper, lower)!!

class OutfitTest {
    private val black = outfit(patch(20, 20, 22))
    private val white = outfit(patch(235, 235, 230))
    private val grey = outfit(patch(128, 128, 130))
    private val red = outfit(patch(210, 30, 35))
    private val blue = outfit(patch(30, 70, 200))
    private val navy = outfit(patch(25, 35, 90))

    @Test fun sameOutfitSeenAgainIsVeryClose() {
        val again = outfit(patch(210, 30, 35, seed = 9))
        assertTrue(red.distance(again) < Outfit.SAME_PERSON_MAX / 2, "distance ${red.distance(again)}")
    }

    @Test fun blackWhiteAndGreyAreAllDifferent() {
        for ((a, b) in listOf(black to white, black to grey, white to grey)) {
            assertTrue(a.distance(b) > Outfit.SAME_PERSON_MAX, "distance ${a.distance(b)}")
        }
    }

    @Test fun differentColorsAreFarApart() {
        assertTrue(red.distance(blue) > Outfit.SAME_PERSON_MAX)
        assertTrue(blue.distance(black) > Outfit.SAME_PERSON_MAX)
    }

    @Test fun slightlyDarkerLightingStillMatches() {
        val dimRed = outfit(patch(160, 25, 28, seed = 4))
        assertTrue(red.distance(dimRed) < Outfit.SAME_PERSON_MAX, "distance ${red.distance(dimRed)}")
    }

    @Test fun twoToneOutfitDiffersFromPlainOne() {
        val redOverBlack = outfit(patch(210, 30, 35), patch(20, 20, 22))
        assertTrue(redOverBlack.distance(red) > Outfit.SAME_PERSON_MAX)
        assertTrue(redOverBlack.distance(black) > Outfit.SAME_PERSON_MAX)
    }

    @Test fun bestMatchPicksNearestWithinLimit() {
        val players = listOf("ana" to red, "bob" to blue, "cy" to black)
        val seen = outfit(patch(200, 35, 40, seed = 5))
        assertEquals("ana", Outfit.bestMatch(seen, players)?.first)
        // Nobody wears white -> no target.
        assertNull(Outfit.bestMatch(white, players))
    }

    @Test fun ambiguousMatchIsRejected() {
        // Two players in near-identical outfits: can't tell who is who.
        val players = listOf("a" to blue, "b" to outfit(patch(32, 72, 198, seed = 3)))
        assertNull(Outfit.bestMatch(blue, players))
    }

    @Test fun navyAndBlueCanBeToldApartFromBlack() {
        assertTrue(navy.distance(black) > 0.2f)
    }

    @Test fun encodeRoundTripsClosely() {
        val mixed = outfit(patch(210, 30, 35), patch(25, 35, 90))
        val back = Outfit.decode(mixed.encode())
        assertNotNull(back)
        assertTrue(mixed.distance(back) < 0.05f, "distance ${mixed.distance(back)}")
        assertNull(Outfit.decode("nonsense"))
    }

    @Test fun averageOfScansIsStable() {
        val scans = (1..5).map { outfit(patch(30, 70, 200, seed = it)) }
        val avg = Outfit.average(scans)!!
        for (s in scans) assertTrue(avg.distance(s) < Outfit.SAME_PERSON_MAX / 2)
    }

    @Test fun emptySamplesGiveNothing() {
        assertNull(Outfit.fromPixels(IntArray(0), IntArray(0)))
    }

    @Test fun swatchesDescribeTheOutfit() {
        val s = red.swatches()
        assertTrue(s.isNotEmpty())
        val first = s.first()
        assertTrue(((first shr 16) and 0xFF) > 150, "swatch should be reddish: ${Integer.toHexString(first)}")
    }
}
