package com.fergusonconsultancy.foldwidgets

import com.fergusonconsultancy.foldwidgets.PlacesRules.Place
import com.fergusonconsultancy.foldwidgets.PlacesRules.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Posa: when Solco is told that the page has changed, and when it is left alone. */
class PlacesTest {
    private val music = Place(60, 200, 960, 480, "fw")
    private val agenda = Place(60, 1600, 640, 520, "fw")
    private val month = Place(60, 1650, 620, 560, "fw")

    @Test fun aPageSeenBeforeIsToldAtOnce() =
        assertEquals(Verdict.TELL, PlacesRules.judge(listOf(month), listOf(music, agenda), null, listOf(music, agenda, month)))

    @Test fun aNewPlaceIsToldOnceSeenTwice() {
        assertEquals(Verdict.AGAIN, PlacesRules.judge(listOf(month), listOf(music), null, listOf(music)))
        assertEquals(Verdict.TELL, PlacesRules.judge(listOf(month), listOf(music), listOf(month.copy(left = 61)), listOf(music)))
    }

    @Test fun aStackTurningStirsNothing() {
        // Mid-turn the card is gone, or half-way; back at rest it is where it was
        val known = listOf(music, agenda)
        assertEquals(Verdict.AGAIN, PlacesRules.judge(listOf(music), known, null, known))
        assertEquals(Verdict.AGAIN, PlacesRules.judge(listOf(music, agenda.copy(left = 300)), known, listOf(music), known))
        assertEquals(Verdict.SAME, PlacesRules.judge(listOf(music, agenda), known, listOf(music), known))
    }

    @Test fun anEmptyPageIsToldOnceSeenTwice() {
        assertEquals(Verdict.AGAIN, PlacesRules.judge(emptyList(), listOf(music), null, listOf(music)))
        assertEquals(Verdict.TELL, PlacesRules.judge(emptyList(), listOf(music), emptyList(), listOf(music)))
        assertEquals(Verdict.SAME, PlacesRules.judge(emptyList(), emptyList(), null, listOf(music)))
    }

    @Test fun onlyWhatIsWhollyOnThePageOncePerPlace() =
        assertEquals(listOf(music), PlacesRules.tidy(listOf(music, music.copy(left = 61, pkg = "nodo"), agenda.copy(left = 1140), agenda.copy(left = -900)), 1080, 2520))

    @Test fun keptAndReadBack() {
        assertEquals(listOf(music, agenda), PlacesRules.decode(PlacesRules.encode(listOf(music, agenda))))
        assertEquals(emptyList<Place>(), PlacesRules.decode(PlacesRules.encode(emptyList())))
        assertNull(PlacesRules.decode(null))
    }
}
