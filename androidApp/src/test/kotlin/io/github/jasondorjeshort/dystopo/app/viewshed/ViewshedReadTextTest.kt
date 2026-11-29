package io.github.jasondorjeshort.dystopo.app.viewshed

import io.github.jasondorjeshort.dystopo.app.horizon.HorizonData
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainText
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T396: the viewshed's sheet says what it read: the elevation's sources in the terrain line's words (a downloaded area reads
 * "downloaded area", not "offline map"), the names' sources, the feature a press stood on, and why no peak is listed.
 */
class ViewshedReadTextTest {
    private fun answered(maps: List<String>, online: Boolean) = TerrainRead.Answered(maps, online, true, emptyMap())

    @Test
    fun theTerrainWordsNameADownloadedArea() {
        assertEquals("offline map", TerrainText.from(1, false))
        assertEquals("2 offline maps and the online source", TerrainText.from(2, true))
        assertEquals("online source", TerrainText.from(0, true))
        assertNull(TerrainText.from(0, false))
        assertEquals("downloaded area", TerrainText.from(0, false, 1))
        assertEquals("2 downloaded areas and the online source", TerrainText.from(0, true, 2))
        assertEquals("offline map and the downloaded area", TerrainText.from(1, false, 1))
        assertEquals("offline map, the downloaded area and the online source", TerrainText.from(1, true, 1))
        // The merged read names an area's cells `area:<name>`: Answered.text counts them as areas.
        assertEquals("downloaded area", answered(listOf("area:Summit tiles"), false).text)
        assertEquals("downloaded area and the online source", answered(listOf("area:Summit tiles"), true).text)
        assertEquals("offline map and the downloaded area", answered(listOf("rainier", "area:Summit tiles"), false).text)
        assertEquals("offline map", answered(listOf("rainier"), false).text)
    }

    @Test
    fun theNamesLineNamesADownloadedArea() {
        assertEquals("Names from the downloaded area Summit tiles.", HorizonData.namesFrom(listOf("Summit tiles"), listOf("area")))
        assertEquals("Names from the downloaded areas A and B.", HorizonData.namesFrom(listOf("A", "B"), listOf("area", "area")))
        assertEquals("Names from the offline map rainier and the downloaded area B.", HorizonData.namesFrom(listOf("rainier", "B"), listOf("map", "area")))
        assertEquals("Names from 3 downloaded areas.", HorizonData.namesFrom(listOf("a", "b", "c"), listOf("area", "area", "area")))
        assertEquals("Names from 3 offline maps and downloaded areas.", HorizonData.namesFrom(listOf("a", "b", "c"), listOf("map", "area", "map")))
        // A kind not given reads as a map, as before.
        assertEquals("Names from the offline map wide.", HorizonData.namesFrom(listOf("wide"), listOf("map")))
        assertEquals("Names from the offline map wide.", HorizonData.namesFrom(listOf("wide")))
    }

    @Test
    fun theSheetSaysWhatWasRead() {
        assertEquals(
            "Elevation from the downloaded area. Names from the downloaded area Summit tiles.",
            ViewshedText.readFrom(answered(listOf("area:Summit tiles"), false).text, HorizonData.namesFrom(listOf("Summit tiles"), listOf("area"))),
        )
        assertEquals("Elevation from the online source.", ViewshedText.readFrom(answered(emptyList(), true).text, HorizonData.namesFrom(emptyList())))
        assertNull(ViewshedText.readFrom(null, null))
    }

    @Test
    fun withNoPeakListedTheLineSaysWhy() {
        // No map and no area answered for the names (direct sources alone): names need one.
        assertEquals(ViewshedText.NO_PEAK_NAMES, ViewshedText.noPeaks(peakTiles = 0, nameMaps = 0))
        // A map answered, none of its tiles held a named peak.
        assertEquals(ViewshedText.NO_PEAKS_LAYER, ViewshedText.noPeaks(peakTiles = 12, nameMaps = 0))
        // Names were read and none is in view.
        assertEquals(ViewshedText.NO_PEAKS, ViewshedText.noPeaks(peakTiles = 12, nameMaps = 1))
    }

    @Test
    fun theStatusNamesTheFeatureAPressStoodOn() {
        assertEquals("At Liberty Cap: 30 km around, 12 peaks in view (4.1 s)", ViewshedText.done(30, ContourUnits.METERS, 4100.0, 12, "Liberty Cap"))
        assertEquals("19 mi around, 1 peak in view (0.5 s)", ViewshedText.done(30, ContourUnits.FEET, 500.0, 1))
    }
}
