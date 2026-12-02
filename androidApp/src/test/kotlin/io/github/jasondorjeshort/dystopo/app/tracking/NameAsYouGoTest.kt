package io.github.jasondorjeshort.dystopo.app.tracking

import io.github.jasondorjeshort.dystopo.app.routing.CardActions
import io.github.jasondorjeshort.dystopo.app.routing.keptName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T423: naming a recording on its panel and a route in the card's Save field (pure). */
class NameAsYouGoTest {
    @Test
    fun theRecordingsNewNameIsTheTrimmedTextOrNothing() {
        assertEquals("Summit push", renamedTo("Track Dec 2 09:14", "  Summit push "))
        assertNull(renamedTo("Track Dec 2 09:14", "Track Dec 2 09:14"), "unchanged: nothing stored")
        assertNull(renamedTo("Track Dec 2 09:14", "   "), "blank: the name stays")
        assertEquals("A", renamedTo(null, "A"))
    }

    @Test
    fun anUntouchedOrEmptiedFieldKeepsTheAutomaticName() {
        assertEquals("Paradise to Panorama Point", keptName("Paradise to Panorama Point", edited = false, auto = "Paradise to Panorama Point"))
        assertEquals("Paradise to Panorama Point", keptName("", edited = true, auto = "Paradise to Panorama Point"), "emptied: the automatic name")
        assertEquals("Skyline loop", keptName(" Skyline loop ", edited = true, auto = "Paradise to Panorama Point"))
        assertNull(keptName("", edited = false, auto = null), "not worked out yet: Trips.keep names it after its ends")
        assertEquals("Mine", keptName("Mine", edited = true, auto = null), "typed before the automatic name arrived")
    }

    @Test
    fun theFieldsSaveAndCancelReplaceTheCardsActions() {
        assertEquals(listOf("go", "save", "fit", "clear", "more"), CardActions.of("route", false).map { it.id })
        val naming = CardActions.of("route", false, naming = true)
        assertEquals(listOf("saveNamed", "cancelName"), naming.map { it.id })
        assertEquals(listOf("Save", "Cancel"), naming.map { it.label })
        assertEquals(true, naming.first().primary, "the field's Save is the filled action")
        assertEquals(CardActions.of("planning", false), CardActions.of("planning", false, naming = true), "only a drawn route has the field")
    }
}
