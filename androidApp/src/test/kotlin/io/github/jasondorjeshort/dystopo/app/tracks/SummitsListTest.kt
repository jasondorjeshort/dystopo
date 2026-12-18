package io.github.jasondorjeshort.dystopo.app.tracks

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T507: the Summits list's rows, lines and words (public summits of Mount Rainier). */
class SummitsListTest {
    private fun summit(name: String, ele: Double) = BeenThere.Summit(BeenThere.key(name, 46.85, -121.76), name, "peak", 46.85, -121.76, ele, "tag")

    private val crest = BeenThere.Logged(summit("Columbia Crest", 4392.0), "2025-07-14", "2026-08-02", 3, listOf("t3", "t2", "t1"))
    private val panorama = BeenThere.Logged(summit("Panorama Point", 2072.0), "2026-09-01", "2026-09-01", 1, listOf("t4"))
    private val mildred = BeenThere.Logged(summit("Mildred Point", 1758.0), "2026-06-10", "2026-06-10", 2, listOf("t5", "t6"))
    private val logged = listOf(panorama, crest, mildred) // the index's order: the latest first

    private fun rows(sort: TracksUi.Sort, units: ContourUnits = ContourUnits.METERS) = summitRows(logged, units, { it }, sort)

    @Test
    fun sortsByLastDateNameOrHeight() {
        assertEquals(listOf("Panorama Point", "Columbia Crest", "Mildred Point"), rows(TracksUi.Sort.NEWEST).map { it.name })
        assertEquals(listOf("Columbia Crest", "Mildred Point", "Panorama Point"), rows(TracksUi.Sort.NAME).map { it.name })
        assertEquals(listOf("Columbia Crest", "Panorama Point", "Mildred Point"), rows(TracksUi.Sort.LENGTH).map { it.name })
        assertEquals(listOf("Newest", "Name", "Height"), TracksUi.Sort.entries.map { summitSortLabel(it) })
    }

    @Test
    fun linesSayHeightAndWhen() {
        val r = rows(TracksUi.Sort.NEWEST).associateBy { it.name }
        assertEquals("4392 m · reached 3 times · first 2025-07-14 · last 2026-08-02", r.getValue("Columbia Crest").line)
        assertEquals("2072 m · reached 2026-09-01", r.getValue("Panorama Point").line)
        assertEquals("1758 m · reached 2 times · 2026-06-10", r.getValue("Mildred Point").line)
        assertEquals("14409 ft · reached 3 times · first 2025-07-14 · last 2026-08-02", rows(TracksUi.Sort.NEWEST, ContourUnits.FEET).first { it.name == "Columbia Crest" }.line)
        assertEquals(listOf("t3", "t2", "t1"), r.getValue("Columbia Crest").trackIds)
    }

    @Test
    fun summaryChipAndTrackLine() {
        assertEquals("Summits · 3", summitsChip(3))
        assertEquals("3 summits reached in 6 tracks", summitsSummary(3, 6, ContourUnits.METERS))
        assertEquals("1 summit reached in 1 track", summitsSummary(1, 1, ContourUnits.METERS))
        assertEquals("No summits reached yet. A track counts when it passes within 75 m of a summit, near its height, inside your offline maps.", summitsSummary(0, 0, ContourUnits.METERS))
        assertNull(reachedLine(emptyList()))
        assertEquals("Reached Columbia Crest", reachedLine(listOf("Columbia Crest")))
        assertEquals("Reached Columbia Crest and Panorama Point", reachedLine(listOf("Columbia Crest", "Panorama Point")))
        assertEquals("Reached A, B and C", reachedLine(listOf("A", "B", "C")))
        assertEquals("Reached A, B, C and 2 more", reachedLine(listOf("A", "B", "C", "D", "E")))
    }
}
