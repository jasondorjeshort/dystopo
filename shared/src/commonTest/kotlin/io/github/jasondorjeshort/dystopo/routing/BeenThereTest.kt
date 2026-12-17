package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T506: [BeenThere] over a synthetic fixture: Columbia Crest (Mount Rainier's summit, `rainier`) as a cone of terrain falling
 * 0.6 m per metre, with an east-west ridge crest 122 m north of it standing 12 m below the summit. Synthetic tracks only.
 */
class BeenThereTest {
    private val crestLat = 46.8529
    private val crestLon = -121.7604
    private val crestEle = 4392.0
    private val my = 6_371_008.8 * PI / 180
    private val mx = my * cos(crestLat * PI / 180)
    private val crest = Peak("Columbia Crest", "volcano", crestLat, crestLon, crestEle)

    /** Metres east and north of the crest to a fix [minutes] after 2026-08-01 16:00 UTC (09:00 at UTC-7). */
    private fun at(eastM: Double, northM: Double, minutes: Int? = null) =
        BeenThere.Fix(crestLat + northM / my, crestLon + eastM / mx, minutes?.let { T0 + it * 60_000L })

    /** The cone and the ridge: the higher of the two. */
    private val dem = ElevationSampler { lat, lon ->
        val e = (lon - crestLon) * mx
        val n = (lat - crestLat) * my
        val cone = crestEle - 0.6 * sqrt(e * e + n * n)
        val ridge = RIDGE_M - 0.6 * abs(n - RIDGE_NORTH_M)
        max(cone, ridge)
    }

    private val utcMinus7: (Long) -> Long = { -7 * 3_600_000L }

    private fun match(vararg segments: List<BeenThere.Fix>, peaks: List<Peak> = listOf(crest)) =
        BeenThere.match(segments.toList(), peaks, dem, utcMinus7, START)

    @Test
    fun aTrackUpToTheCrestReachesIt() {
        // From 600 m south up to 8 m from the crest, fixes 50 m apart, a minute each.
        val up = (0..12).map { i -> at(3.0, -600.0 + i * 50.6, i) }
        val r = match(up)
        assertEquals(1, r.size)
        val reach = r[0]
        assertEquals("Columbia Crest", reach.summit.name)
        assertEquals("tag", reach.summit.heightFrom)
        assertTrue(reach.distanceM < 10, "closest ${reach.distanceM}")
        assertTrue(reach.belowM in 0.0..BeenThere.HEIGHT_M, "below ${reach.belowM}")
        assertEquals("2026-08-01", reach.date)
        assertEquals(BeenThere.key("Columbia Crest", crestLat, crestLon), reach.summit.key)
    }

    @Test
    fun aTraverseBelowTheCrestDoesNotReachIt() {
        // West to east 60 m south of the crest: within 75 m, but the DEM there is 36 m below the summit.
        val traverse = (0..20).map { i -> at(-500.0 + i * 50, -60.0, i) }
        assertEquals(60.0, BeenThere.closest(listOf(traverse), crestLat, crestLon)!!.distanceM, 0.5)
        assertTrue(match(traverse).isEmpty())
    }

    @Test
    fun aRidgeWalkPastTheCrestDoesNotReachIt() {
        // Along the ridge crest 122 m north: 12 m below the summit (within 25 m), but never within 75 m of it.
        val ridge = (0..20).map { i -> at(-500.0 + i * 50, RIDGE_NORTH_M, i) }
        assertEquals(RIDGE_M, dem.elevation(ridge[10].lat, ridge[10].lon), 0.01)
        assertTrue(match(ridge).isEmpty())
    }

    @Test
    fun anOutAndBackCountsOnceWithOneDate() {
        // Up from 09:00 local to the top at 09:12, down over it again at 10:00: one track, one reach, one date.
        val up = (0..12).map { i -> at(0.0, -600.0 + i * 50.0, i) } // the last fix on the crest at 09:12
        val down = (0..12).map { i -> at(5.0, 0.0 - i * 50.0, 60 + i) } // back over it at 10:00
        val r = match(up + down)
        assertEquals(1, r.size, "one reach per summit per track")
        assertEquals(T0 + 12 * 60_000L, r[0].atMs, "the closest approach's moment")
        assertEquals("2026-08-01", r[0].date)
    }

    @Test
    fun aGapBetweenSegmentsIsNotBridged() {
        // Two segments that stop 100 m either side of the crest: the straight line between them would cross it.
        val south = (0..5).map { i -> at(0.0, -600.0 + i * 100, i) }
        val north = (0..5).map { i -> at(0.0, 100.0 + i * 100, 30 + i) }
        assertTrue(match(south, north).isEmpty())
        assertEquals(1, match(south + north).size, "joined, the line crosses the crest")
    }

    @Test
    fun theDateIsLocalAndFallsBackToTheStart() {
        // 06:30 UTC on 2 August is 23:30 on 1 August at UTC-7.
        val late = BeenThere.Fix(crestLat, crestLon, T0 + 14 * 3_600_000L + 30 * 60_000L)
        assertEquals("2026-08-01", match(listOf(late))[0].date)
        val untimed = listOf(BeenThere.Fix(crestLat, crestLon))
        val r = match(untimed)
        assertNull(r[0].atMs)
        assertEquals(BeenThere.localDate(START, -7 * 3_600_000L), r[0].date)
        assertEquals("1970-01-01", BeenThere.localDate(0, 0))
        assertEquals("2000-02-29", BeenThere.localDate(951_782_400_000L, 0))
        assertEquals("1969-12-31", BeenThere.localDate(0, -1))
    }

    @Test
    fun theHeightIsTheTagsUnlessTheDemDisagrees() {
        assertEquals(crestEle to "tag", BeenThere.summitHeightM(crest, dem))
        val wrong = crest.copy(eleM = 4000.0)
        assertEquals(crestEle to "dem", BeenThere.summitHeightM(wrong, dem))
        assertEquals(crestEle to "dem", BeenThere.summitHeightM(crest.copy(eleM = null), dem))
        assertNull(BeenThere.summitHeightM(crest.copy(eleM = null), ElevationSampler { _, _ -> Double.NaN }))
        // Unnamed or other classes are never summits.
        val top = listOf(at(0.0, 0.0, 0))
        assertTrue(match(top, peaks = listOf(crest.copy(kind = "saddle"))).isEmpty())
        assertTrue(match(top, peaks = listOf(crest.copy(name = ""))).isEmpty())
        // A flight over a summit is never matched; every other way of travel is, and an unsaid one.
        assertTrue(!BeenThere.counts(io.github.jasondorjeshort.dystopo.model.Activity.AIR))
        assertTrue(BeenThere.counts(io.github.jasondorjeshort.dystopo.model.Activity.FOOT) && BeenThere.counts(null))
    }

    @Test
    fun theLogListsEachSummitWithItsFirstAndLastDates() {
        val top = listOf(at(0.0, 0.0, 0))
        val a = match(top)
        val b = BeenThere.match(listOf(listOf(BeenThere.Fix(crestLat, crestLon, T0 + 400L * 86_400_000L))), listOf(crest), dem, utcMinus7, START)
        val log = BeenThere.log(linkedMapOf("t1" to a, "t2" to b, "t3" to emptyList()))
        assertEquals(1, log.size)
        assertEquals("2026-08-01", log[0].first)
        assertEquals("2027-09-05", log[0].last)
        assertEquals(2, log[0].count)
        assertEquals(listOf("t2", "t1"), log[0].trackIds)
    }

    @Test
    fun theKeyRoundsToAboutTenMetres() {
        assertEquals("Columbia Crest@46.8529,-121.7604", BeenThere.key("Columbia Crest", 46.85291, -121.76038))
        assertEquals(BeenThere.key("X", 46.85290, -121.7604), BeenThere.key("X", 46.852904, -121.760396))
    }

    @Test
    fun peaksAreReadAlongTheTrackFromZ14DownToZ12() {
        val extent = 4096
        val tiles = HashMap<Triple<Int, Int, Int>, MutableList<Feature>>()
        fun point(name: String, kind: String, plat: Double, plon: Double, z: Int) {
            val fx = WebMercator.lonToX(plon, z)
            val fy = WebMercator.latToY(plat, z)
            val x = floor(fx).toInt()
            val y = floor(fy).toInt()
            tiles.getOrPut(Triple(z, x, y)) { ArrayList() } += Feature(
                null, mapOf("class" to Value.StringValue(kind), "name" to Value.StringValue(name), "ele" to Value.IntValue(4392L)),
                Geometry.Points(listOf(TilePoint(((fx - x) * extent).toInt(), ((fy - y) * extent).toInt()))),
            )
        }
        point("Columbia Crest", "volcano", crestLat, crestLon, 14) // only at z14
        point("Columbia Crest", "volcano", crestLat, crestLon, 12) // and thinned z12: the same peak
        val zwei = at(800.0, -800.0)
        point("A Z12 Knob", "peak", zwei.lat, zwei.lon, 12) // only at z12 (a pack that stops there)
        point("A Saddle", "saddle", crestLat - 0.001, crestLon, 14) // not a summit class
        val encoded = tiles.mapValues { (_, fs) -> VectorTile(listOf(Layer("mountain_peak", fs, extent))).encode() }
        val reads = HashMap<Triple<Int, Int, Int>, Int>()
        val track = listOf((0..60).map { i -> at(0.0, -6000.0 + i * 100.0, i) })
        val peaks = BeenThere.peaksAlong({ z, x, y -> reads.merge(Triple(z, x, y), 1, Int::plus); encoded[Triple(z, x, y)] }, track)
        assertEquals(listOf("A Z12 Knob", "Columbia Crest"), peaks.map { it.name }.sorted())
        assertTrue(reads.values.all { it == 1 }, "each tile read once")
        assertTrue(reads.keys.any { it.first == 14 } && reads.keys.any { it.first == 13 } && reads.keys.any { it.first == 12 })
        assertEquals(1, match(*track.toTypedArray(), peaks = peaks).size)
    }

    @Test
    fun theWorkLineSaysWhereTheBackfillIs() {
        assertEquals("Summits: not checked yet", BeenThere.workLine(BeenThere.Work(checked = false)))
        assertEquals("Summits: matching tracks, 3 of 12", BeenThere.workLine(BeenThere.Work(checked = false, running = true, done = 3, total = 12)))
        assertEquals(
            "Summits: matching tracks, 3 of 12, paused until Dystopo is open",
            BeenThere.workLine(BeenThere.Work(checked = true, running = true, paused = true, done = 3, total = 12)),
        )
        assertEquals("Summits: no tracks yet", BeenThere.workLine(BeenThere.Work(checked = true)))
        assertEquals("Summits: 1 reached in 1 track", BeenThere.workLine(BeenThere.Work(checked = true, summits = 1, tracks = 1)))
        assertEquals(
            "Summits: 4 reached in 12 tracks, 2 tracks outside your offline maps",
            BeenThere.workLine(BeenThere.Work(checked = true, summits = 4, tracks = 12, outside = 2)),
        )
    }

    companion object {
        /** 2026-08-01 16:00 UTC. */
        const val T0 = 1_785_600_000_000L
        /** The track's start when its fixes carry no time: 2026-07-31 12:00 UTC. */
        const val START = 1_785_499_200_000L
        const val RIDGE_NORTH_M = 122.0
        const val RIDGE_M = 4380.0
    }
}
