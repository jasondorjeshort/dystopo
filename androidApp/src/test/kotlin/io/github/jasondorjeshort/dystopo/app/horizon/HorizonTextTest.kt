package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.horizon.Height
import io.github.jasondorjeshort.dystopo.horizon.HorizonPoint
import io.github.jasondorjeshort.dystopo.horizon.ViewFix
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationResolver
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import io.github.jasondorjeshort.dystopo.horizon.ViewVia
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T533: the sun's line by the drawn horizon (T499's follow-up) and the height control's line. */
class HorizonTextTest {
    @Test
    fun theSunBelowTheLevelIsInViewWhileTheDrawnHorizonLiesUnderIt() {
        // From the air the land's edge toward the sun stands 2.8° below the level.
        assertEquals("Now in view, 1.2° below the level, toward SW.", HorizonText.sunNow(-1.2, 225.0, -2.8))
        assertEquals("Now in view, 3.0° below the level, toward SW.", HorizonText.sunNow(-3.0, 225.0, -2.8)) // its upper limb
        assertEquals("Now below the horizon.", HorizonText.sunNow(-3.4, 225.0, -2.8))
        assertTrue(HorizonText.sunUp(-1.2, -2.8))
        assertFalse(HorizonText.sunUp(-3.4, -2.8))
    }

    @Test
    fun onTheGroundTheLineIsAsBefore() {
        for (edge in listOf(null, 0.0, 3.0)) {
            assertEquals("Now below the horizon.", HorizonText.sunNow(-1.2, 225.0, edge))
            assertFalse(HorizonText.sunUp(-0.6, edge))
            assertTrue(HorizonText.sunUp(-0.4, edge))
        }
        assertEquals("Now 0° up toward SW.", HorizonText.sunNow(-0.3, 225.0, null))
        assertEquals("Now behind the terrain, 4° up toward SW.", HorizonText.sunNow(4.0, 225.0, 6.5))
        assertEquals("Now 23° up toward SW.", HorizonText.sunNow(23.0, 225.0, 6.5))
        assertEquals("Now 1° up toward SW.", HorizonText.sunNow(1.0, 225.0, -2.8)) // just up, from a height
    }

    private fun at(h: Height?, ground: Double?): ViewFix =
        ViewLocationResolver.resolve(ViewLocationSource.At(HorizonPoint(46.85, -121.76), ViewVia.DEBUG), h, null, false, false, ground)!!

    @Test
    fun theHeightLineSaysWhatTheHeightComesToHere() {
        val m = ContourUnits.METERS
        assertNull(HorizonText.heightLine(at(Height.Ground, 1600.0), null, m))
        assertEquals("That is 4600 m above sea level here.", HorizonText.heightLine(at(Height.AboveGround(3000.0), 1600.0), null, m))
        assertEquals("That is 1400 m above the ground here.", HorizonText.heightLine(at(Height.AboveSea(3000.0), 1600.0), null, m))
        assertNull(HorizonText.heightLine(at(Height.AboveSea(3000.0), null), null, m))
        assertEquals("FL350 is about 10668 m above sea level, 9068 m above the ground here.", HorizonText.heightLine(at(Height.AboveSea(350 * 30.48), 1600.0), 350, m))
        assertEquals("FL050 is about 5000 ft above sea level.", HorizonText.heightLine(at(Height.AboveSea(50 * 30.48), null), 50, ContourUnits.FEET))
        assertEquals("That is under the ground here: the view stands at eye height, 1602 m above sea level.", HorizonText.heightLine(at(Height.AboveSea(500.0), 1600.0), null, m))
        assertEquals("The ground's height is not known here yet: the view stands at eye height until it is.", HorizonText.heightLine(at(Height.AboveGround(3000.0), null), null, m))
    }
}
