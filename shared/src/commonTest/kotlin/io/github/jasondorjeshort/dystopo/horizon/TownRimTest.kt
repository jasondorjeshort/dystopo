package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.TerrainFixture
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T419: towns and cities in the sky views: the read of the `place` layer, the sight test, the ranking and the placement after the peaks. */
class TownRimTest {
    // Near Mount Rainier (a public place in areas.json); the terrain and the towns are synthetic.
    private val lat = 46.853
    private val lon = -121.76

    @Test
    fun citiesTownsAndVillagesAreReadNamedAndInRange() {
        val extent = 4096
        val tiles = HashMap<Triple<Int, Int, Int>, MutableList<Feature>>()
        fun point(plat: Double, plon: Double, vararg kv: Pair<String, Any>, z: Int = 12) {
            val fx = WebMercator.lonToX(plon, z)
            val fy = WebMercator.latToY(plat, z)
            val x = floor(fx).toInt()
            val y = floor(fy).toInt()
            val props = kv.associate { (k, v) -> k to if (v is String) Value.StringValue(v) else Value.IntValue((v as Int).toLong()) }
            tiles.getOrPut(Triple(z, x, y)) { ArrayList() } +=
                Feature(null, props, Geometry.Points(listOf(TilePoint(((fx - x) * extent).toInt(), ((fy - y) * extent).toInt()))))
        }
        point(46.86, -121.75, "class" to "town", "name" to "Test Town")
        point(46.84, -121.77, "class" to "village", "name" to "Test Village")
        point(46.85, -121.78, "class" to "city", "name" to "Test City", "capital" to 4, "rank" to 3)
        point(46.855, -121.765, "class" to "hamlet", "name" to "A Hamlet") // not named
        point(46.851, -121.762, "class" to "suburb", "name" to "A Suburb") // not named
        point(46.852, -121.761, "class" to "town") // unnamed
        point(47.30, -121.75, "class" to "town", "name" to "Too Far")
        // The same town again in a coarser tile is one town; a far one only in it.
        point(46.86, -121.75, "class" to "town", "name" to "Test Town", z = 10)
        point(47.30, -121.75, "class" to "city", "name" to "Far City", z = 10)
        val encoded = tiles.mapValues { (_, fs) -> VectorTile(listOf(Layer("place", fs, extent), Layer("mountain_peak", emptyList(), extent))).encode() }
        val near = TownRim.read({ z, x, y -> encoded[Triple(z, x, y)] }, lat, lon, 10_000.0, zoom = 12)
        assertEquals(setOf("Test Town", "Test Village", "Test City"), near.map { it.name }.toSet())
        val city = near.first { it.name == "Test City" }
        assertEquals("city", city.kind)
        assertEquals(4, city.capital)
        assertEquals(3, city.rank)
        assertEquals(null, near.first { it.name == "Test Town" }.capital)
        val far = TownRim.read({ z, x, y -> encoded[Triple(z, x, y)] }, lat, lon, 60_000.0, zoom = 10)
        assertEquals(listOf("Far City", "Test City", "Test Town", "Test Village"), far.map { it.name }.sorted(), "z12 near, z10 far, one Test Town")
    }

    /** A hill under the observer (500 m), a ridge 800 m high across the north 5 km out, flat ground at 0 elsewhere. */
    private val fixture = TerrainFixture(lat, lon) { e, n ->
        val hill = 500.0 * (1 - hypot(e, n) / 2000.0)
        val ridge = if (n in 4800.0..5200.0) 800.0 else 0.0
        maxOf(hill, ridge, 0.0)
    }

    private fun town(name: String, kind: String, e: Double, n: Double, capital: Int? = null): Town {
        val z = 20
        val (x, y) = fixture.at(z, e, n)
        return Town(name, kind, WebMercator.yToLat(y / 256, z), WebMercator.xToLon(x / 256, z), capital)
    }

    private val towns = listOf(
        town("North Town", "town", 0.0, 12_000.0), // behind the ridge
        town("South Town", "town", 0.0, -10_000.0),
        town("East Village", "village", 9_000.0, 0.0),
        town("West City", "city", -25_000.0, 0.0, capital = 4),
    )

    private fun views(): List<TownView> {
        val terrain = fixture.terrain(Horizon.windowsAround(lat, lon, 12, 30_000.0))
        val profile = Horizon.sweep(terrain, lat, lon, rangeM = 30_000.0, observerHeightM = Horizon.EYE_HEIGHT_M)
        return TownRim.views(terrain, profile, towns)
    }

    @Test
    fun aTownBehindTheRidgeIsHiddenAndTheOthersAreInSight() {
        val v = views()
        assertEquals(4, v.size)
        val byName = v.associateBy { it.town.name }
        assertFalse(byName.getValue("North Town").inSight, "behind an 800 m ridge seen from a 500 m hill")
        assertTrue(byName.getValue("South Town").inSight)
        assertTrue(byName.getValue("East Village").inSight)
        assertTrue(byName.getValue("West City").inSight)
        assertTrue(byName.getValue("South Town").view.angleDeg < 0, "below the level from the hill")
        val c = TownRim.candidates(v)
        assertEquals(listOf("East Village", "South Town", "West City"), c.map { it.town.name }, "closest first; the one behind the ridge left out")
        assertTrue(byName.getValue("North Town").view.clearanceDeg < PeakRim.hiddenLimitDeg(12_000.0), "hidden by far more than ${PeakRim.HIDDEN_M} m")
        // Just out of sight (hidden by under 60 m at its distance), as a peak: shown, scored a little lower, marked out of sight.
        val south = byName.getValue("South Town")
        val justHidden = south.copy(view = south.view.copy(visible = false, clearanceDeg = PeakRim.hiddenLimitDeg(south.view.distanceM) / 2))
        assertTrue(justHidden.candidate && !justHidden.inSight)
        assertEquals(listOf(justHidden), TownRim.candidates(listOf(justHidden)))
        assertTrue(TownRim.score(justHidden) < TownRim.score(south))
        assertTrue(TownRim.label(justHidden).outOfSight)
        val wellHidden = south.copy(view = south.view.copy(visible = false, clearanceDeg = 2 * PeakRim.hiddenLimitDeg(south.view.distanceM)))
        assertTrue(TownRim.candidates(listOf(wellHidden)).isEmpty())
    }

    @Test
    fun theRankingPutsCitiesFirstThenTownsThenVillagesNearerBreakingTies() {
        val ranked = TownRim.rank(TownRim.candidates(views()))
        assertEquals(listOf("West City", "South Town", "East Village"), ranked.map { it.label.name })
        assertTrue(ranked.all { it.label.kind == LabelKind.TOWN })
        // Nearness counts within a class: a town 2 km out outranks one 20 km out.
        val sight = views().first { it.town.name == "South Town" }
        val near = sight.copy(view = sight.view.copy(distanceM = 2000.0))
        val far = sight.copy(town = sight.town.copy(name = "Far Town"), view = sight.view.copy(distanceM = 20_000.0))
        assertTrue(TownRim.score(near) > TownRim.score(far))
        // A capital outranks a plain town at the same distance; a village never outranks a town at the same distance.
        assertTrue(TownRim.score(near.copy(town = near.town.copy(capital = 4))) > TownRim.score(near))
        assertTrue(TownRim.score(near.copy(town = near.town.copy(kind = "village"))) < TownRim.score(near))
    }

    @Test
    fun townNamesAreCappedAndNeverOverAPeakName() {
        val rim = RimGeometry(500.0, 500.0, 400.0, 0.0, 1.0)
        fun label(name: String, kind: LabelKind, bearing: Double, d: Double) = HorizonLabel(name, kind, bearing, 2.0, d, 1.0, 1000.0)
        // A peak and a town at the same bearing: the town's name must keep off the peak's (or not be drawn).
        val peaks = HorizonLabels.rank(listOf(label("Test Peak", LabelKind.PEAK, 90.0, 3000.0)))
        val townLabels = (0 until 12).map { i -> label("Town $i", LabelKind.TOWN, 90.0 + i * 25.0, 5000.0 + i * 100) }
        val townRanked = townLabels.map { HorizonLabels.Scored(it, 0.0, 0.0, 0.0, 0.0, 0.0, 10.0 - it.distanceM / 1000) }
        val width = { s: String -> 7.0 * s.length }
        val layers = HorizonLabels.placeLayers(rim, peaks, emptyList(), width, -10.0, 3.0, towns = townRanked)
        assertEquals(1, layers.peaks.size, "the peak is named as before")
        assertTrue(layers.towns.size <= TownRim.MAX_NAMED, "capped: ${layers.towns.size}")
        assertTrue(layers.towns.isNotEmpty())
        for (t in layers.towns) for (p in layers.peaks) {
            assertFalse(t.box.overlaps(p.box), "${t.label.name} over ${p.label.name}")
            assertFalse(t.box.overlaps(p.mark), "${t.label.name} over the peak's triangle")
        }
        for ((i, a) in layers.towns.withIndex()) for (b in layers.towns.drop(i + 1)) assertFalse(a.box.overlaps(b.box))
        // The peaks pass is unchanged by the towns.
        val alone = HorizonLabels.placeLayers(rim, peaks, emptyList(), width, -10.0, 3.0)
        assertEquals(alone.peaks.map { it.box }, layers.peaks.map { it.box })
        assertTrue(alone.towns.isEmpty())
    }
}
