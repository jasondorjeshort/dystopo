package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantFlags
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.areas.ZoomTriple
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * T460 (proposal 0081's search part, as adopted; ADR 0079 item 6 as amended 2026-12-05): the search shard planner and the
 * two-pass merge. Public places only: Rainier, Mont Blanc, Bonneville (Wendover), and synthetic shards for the timing.
 */
class SearchShardsTest {
    private val src = "10.0.2.2_8765"
    private val u = WantUnion(src, demMinZoom = 6)

    private fun ring(s: Double, w: Double, n: Double, e: Double) = listOf(AreaPoint(s, w), AreaPoint(s, e), AreaPoint(n, e), AreaPoint(n, w))
    private fun area(name: String, s: Double, w: Double, n: Double, e: Double, minZoom: Int = 8, maxZoom: Int = 14) =
        AreaOfInterest(AreaShape.Polygon(listOf(ring(s, w, n, e))), minZoom, maxZoom, name)
    private fun want(id: String, a: AreaOfInterest, flags: WantFlags = WantFlags()) = Want(id, a.name ?: id, 0L, listOf(Ask.USER), a.shape, ZoomTriple.of(a), flags = flags)

    private val rainier = want("w0000000000000001", area("Rainier", 46.80, -121.80, 46.88, -121.70))
    private val montBlanc = want("w0000000000000002", area("Mont Blanc", 45.80, 6.82, 45.88, 6.92))
    private val rainierLess = want("w0000000000000003", area("Rainier south", 46.70, -121.80, 46.76, -121.70, maxZoom = 13))
    private val bonnevilleRoads = want("w0000000000000004", area("Bonneville roads", 40.70, -114.10, 40.90, -113.80, minZoom = 7, maxZoom = 7))

    /** Bytes of a held cell: its tiles (whole cells: the cell's side squared) at a per-tile figure by zoom, times [scale]. */
    private fun bytes(scale: Double = 1.0): (CellKey) -> Long = { k -> (k.side * k.side * perTile(k.z) * scale).toLong() }
    private fun perTile(z: Int): Double = when {
        z >= 14 -> 20_000.0
        z == 13 -> 30_000.0
        else -> 40_000.0
    }

    private fun plan(vararg wants: Want, budget: Long = SearchShards.DEFAULT_BUDGET, scale: Double = 1.0, previous: Collection<ShardKey> = emptyList()): SearchShardPlan {
        val all = wants.toList()
        return SearchShards.plan(SearchShards.searchCells(u, all, u.wanted(all)), bytes(scale), previous, budget)
    }

    @Test
    fun twoSeparateWantsHaveTheirOwnShards() {
        val a = plan(rainier)
        val b = plan(montBlanc)
        assertEquals(1, a.shards.size, "Rainier fits one z8 shard: ${a.shards}")
        assertEquals(1, b.shards.size, "Mont Blanc too: ${b.shards}")
        val both = plan(rainier, montBlanc)
        assertEquals(a.keys + b.keys, both.keys)
        assertNull(both.overview, "no want holds z6 or z7")
        val s = both[a.keys.single()]!!
        assertEquals(8, s.key.z)
        assertEquals(listOf(10, 12, 14), s.zooms)
        assertFalse(s.fewerZooms)
        assertEquals("8/${s.key.x}/${s.key.y}", s.key.toString())
        assertEquals(s.key, ShardKey.parse(s.key.fileName))
        assertTrue(s.key.fileName.endsWith("-search.idx"))
        // Its tiles: the want's z14 cells whole, and the z12 and z10 tiles that hold them (not the whole z10 to z12 cells).
        val tiles = both.tiles(s.key)
        assertEquals(setOf(10, 12, 14), tiles.keys)
        val z14 = u.cellsOf(rainier).tiles(src, AreaManifest.ROUTE_OSM, 14)
        assertEquals(z14.size, tiles.getValue(14).size)
        assertTrue(tiles.getValue(12).size < u.cellsOf(rainier).tiles(src, AreaManifest.ROUTE_OSM, 12).size)
        assertTrue(tiles.getValue(10).size < u.cellsOf(rainier).tiles(src, AreaManifest.ROUTE_OSM, 10).size)
        assertEquals(s.tiles, tiles.values.sumOf { it.size })
        assertEquals(s.bytes, (tiles.getValue(14).size * 20_000.0 + (tiles.getValue(12).size + tiles.getValue(10).size) * 40_000.0).toLong())
        // A want without search asks no shard; nor does `keep` false.
        val off = want("w0000000000000005", area("Mont Blanc", 45.80, 6.82, 45.88, 6.92), WantFlags(search = false))
        assertEquals(a.keys, plan(rainier, off).keys)
        assertEquals(a.keys, plan(rainier, montBlanc.copy(flags = WantFlags(keep = false))).keys)
    }

    @Test
    fun aDeeperWantWinsAndALessPartScansItsOwnZooms() {
        val p = plan(rainier, rainierLess)
        val zooms = p.shards.flatMap { it.zooms }.toSet()
        assertEquals(setOf(9, 10, 11, 12, 13, 14), zooms)
        // Where both hold, the z13 tile of the Less want is not scanned: no scanned z13 tile has a z14 tile inside it.
        val all = p.shards.flatMap { s -> p.tiles(s.key).flatMap { (z, ids) -> ids.map { TileIds.toZxy(it) }.filter { it.z == z } } }
        val z14 = all.filter { it.z == 14 }.map { (it.x shr 1) to (it.y shr 1) }.toSet()
        assertTrue(all.filter { it.z == 13 }.none { (it.x to it.y) in z14 })
        assertTrue(all.any { it.z == 13 })
    }

    @Test
    fun oneChangedCellDirtiesOneShard() {
        for (budget in listOf(SearchShards.DEFAULT_BUDGET, 2_000_000L)) {
            val p = plan(rainier, montBlanc, budget = budget)
            val cell = u.cellsOf(rainier).walk().first { it.key.route == AreaManifest.ROUTE_OSM && it.key.z == 14 }
            val changed = CellSet.Builder().add(cell).build()
            val d = p.dirtied(changed)
            assertEquals(1, d.size, "budget $budget: $d of ${p.keys}")
            var x = 0
            var y = 0
            cell.forEachTile { tx, ty -> x = tx; y = ty }
            assertTrue(d.single().contains(14, x, y))
            // An elevation cell, or a z13 cell of the Full want's (not scanned there), dirties nothing.
            val dem = u.cellsOf(rainier).walk().first { it.key.route == AreaManifest.ROUTE_DEM }
            assertTrue(p.dirtied(CellSet.Builder().add(dem).build()).isEmpty())
            val z13 = u.cellsOf(rainier).walk().first { it.key.route == AreaManifest.ROUTE_OSM && it.key.z == 13 }
            assertTrue(p.dirtied(CellSet.Builder().add(z13).build()).isEmpty())
        }
        // Split to z10, a changed z10 tile every z10 shard of it reads dirties that one shard (z10 is the floor).
        val split = plan(rainier, budget = 2_000_000L)
        assertTrue(split.shards.all { it.key.z == SearchShards.FLOOR_ZOOM }, "${split.shards}")
        val z10 = u.cellsOf(rainier).walk().first { c -> c.key.route == AreaManifest.ROUTE_OSM && c.key.z == 10 && split.dirtied(CellSet.Builder().add(c).build()).isNotEmpty() }
        assertTrue(split.dirtied(CellSet.Builder().add(z10).build()).isNotEmpty())
    }

    @Test
    fun theOverviewShardHoldsTheRowsZ7Names() {
        val p = plan(rainier, bonnevilleRoads)
        val ov = assertNotNull(p.overview)
        assertEquals(ShardKey.OVERVIEW, ov.key)
        assertEquals("overview-search.idx", ov.key.fileName)
        assertEquals(ShardKey.OVERVIEW, ShardKey.parse("overview-search.idx"))
        assertNull(ShardKey.parse("overview-search.idx.tmp"))
        assertEquals(listOf(7), ov.zooms)
        assertEquals(2, p.shards.size, "Rainier's shard and the overview: ${p.shards}")
        val present = p.tiles(ov.key)
        assertEquals(setOf(7), present.keys)
        // A z7 tile holding a town's name, read through the overview's tiles: the name is found.
        val wendover = xy(7, -114.0372, 40.7369)
        val tile = VectorTile(
            listOf(Layer("place", listOf(Feature(null, mapOf("class" to Value.StringValue("town"), "name" to Value.StringValue("Wendover")), Geometry.Points(listOf(TilePoint(wendover[2], wendover[3]))))), EXTENT)),
        ).encode()
        assertTrue(TileIds.fromZxy(7, wendover[0], wendover[1]) in present.getValue(7))
        val source = TileListSource("overview", ov.zooms.min(), ov.zooms.max(), ov.midLat, present, ov.zooms) { z, x, y ->
            if (z == 7 && x == wendover[0] && y == wendover[1]) tile else null
        }
        val idx = SearchIndexBuilder(source, ov.key.fileName).build()
        assertEquals(listOf("Wendover"), idx.search("wendover").map { it.entry.name })
        // A changed z7 tile dirties the overview alone.
        val z7 = u.cellsOf(bonnevilleRoads).walk().first { it.key.route == AreaManifest.ROUTE_OSM }
        assertEquals(setOf(ShardKey.OVERVIEW), p.dirtied(CellSet.Builder().add(z7).build()))
    }

    @Test
    fun aDenseShardSplits() {
        val whole = plan(rainier).shards.single()
        // Over the budget: the z8 shard splits towards z10, each child kept only where it holds tiles; the bytes are kept.
        val p = plan(rainier, budget = whole.bytes / 2)
        assertTrue(p.shards.size > 1)
        assertTrue(p.shards.all { it.key.z > 8 && whole.key.contains(it.key.z, it.key.x, it.key.y) }, "${p.shards}")
        assertTrue(abs(whole.bytes - p.shards.sumOf { it.bytes }) <= 4)
        assertEquals(whole.tiles, p.shards.sumOf { it.tiles })
        assertTrue(p.shards.none { it.bytes > whole.bytes / 2 && it.key.z < SearchShards.FLOOR_ZOOM })
        assertEquals(p.shards.sumOf { it.bytes }, p.json()["bytes"])
    }

    @Test
    fun aRefreshedShardDoesNotFlap() {
        val whole = plan(rainier).shards.single()
        val budget = (whole.bytes / 1.1).toLong() // the shard is 10% over: it splits
        val split = plan(rainier, budget = budget)
        assertTrue(split.shards.all { it.key.z > 8 })
        // Refreshed to 80% of the budget: under it, but over half, so it stays split, with the same keys.
        val refreshed = plan(rainier, budget = budget, scale = 0.8 / 1.1, previous = split.keys)
        assertEquals(split.keys, refreshed.keys)
        // Under half the budget: the children merge back into the z8 shard.
        val small = plan(rainier, budget = budget, scale = 0.45 / 1.1, previous = split.keys)
        assertEquals(setOf(whole.key), small.keys)
        // And the other way: a shard never split stays whole up to the budget, whatever the previous plan.
        assertEquals(setOf(whole.key), plan(rainier, budget = budget, scale = 0.99 / 1.1, previous = small.keys).keys)
        assertEquals(setOf(whole.key), plan(rainier, budget = budget, scale = 0.99 / 1.1).keys)
    }

    @Test
    fun aFloorShardOverTheBudgetIsMarkedFewerZooms() {
        val p = plan(rainier, budget = 1_000_000L)
        assertTrue(p.shards.all { it.key.z == SearchShards.FLOOR_ZOOM })
        val over = p.shards.filter { it.bytes > 1_000_000L }
        assertTrue(over.isNotEmpty())
        assertTrue(over.all { it.fewerZooms })
        assertTrue(p.shards.filter { it.bytes <= 1_000_000L }.none { it.fewerZooms })
        assertEquals(over.size, p.json()["fewerZooms"])
        // Its file name reads back as its key.
        assertEquals(over.first().key, ShardKey.parse(over.first().key.fileName))
    }

    @Test
    fun theMergesTwoPasses() {
        val chamonix = SearchEntry("Chamonix", null, PlaceKind.TOWN, 6.8696, 45.9237, 90, 10, null)
        val near = SearchEntry("Chamonia", null, PlaceKind.HAMLET, 6.9, 45.9, 40, 12, null)
        val a = "8/133/89" to index(chamonix)
        val b = "8/133/90" to index(near)
        // The first pass: exact and prefix only; an index that does not hold the name answers nothing.
        assertTrue(b.second.search("chamonix", fuzzy = false).isEmpty())
        assertEquals("fuzzy", b.second.search("chamonix").single().match)
        assertEquals(listOf("Chamonix"), MultiPackSearch.search(listOf(b, a), "chamonix").map { it.hit.entry.name })
        // The second pass runs only when no shard matched as typed.
        val typo = MultiPackSearch.search(listOf(b, a), "chamonixx")
        assertEquals(setOf("Chamonix"), typo.map { it.hit.entry.name }.toSet())
        assertTrue(typo.all { it.hit.match == "fuzzy" })
        assertTrue(MultiPackSearch.search(listOf(a, b), "xyzzy").isEmpty())
    }

    @Test
    fun aLineTwoShardsCutIsListedOnce() {
        // A river across two adjacent z14 tiles, each tile in its own shard: one entry each, at each part's middle.
        val left = xy(14, -121.80, 46.80)
        val parts = (0..1).map { dx ->
            val x = left[0] + dx
            val tile = VectorTile(
                listOf(Layer("waterway", listOf(Feature(null, mapOf("class" to Value.StringValue("river"), "name" to Value.StringValue("Nisqually River")),
                    Geometry.Lines(listOf(listOf(TilePoint(0, 2000), TilePoint(EXTENT / 2, 2048), TilePoint(EXTENT, 2100)))))), EXTENT)),
            ).encode()
            val present = mapOf(14 to listOf(TileIds.fromZxy(14, x, left[1])))
            val source = TileListSource("part$dx", 14, 14, 46.8, present) { z, tx, ty -> if (z == 14 && tx == x && ty == left[1]) tile else null }
            "14/$x/${left[1]}" to SearchIndexBuilder(source, "part$dx").build()
        }
        val e0 = parts[0].second.entries.single()
        val e1 = parts[1].second.entries.single()
        assertNotNull(e0.box)
        assertTrue(SearchIndex.distanceKm(e0.lat, e0.lon, e1.lat, e1.lon) > MultiPackSearch.DUPLICATE_KM)
        assertEquals(1, MultiPackSearch.search(parts, "nisqually").size)
        // Read back from version 2 files: the boxes survive, and the line is still listed once.
        val v2 = parts.map { (k, idx) -> k to SearchIndex.decode(idx.encode()) }
        assertEquals(1, MultiPackSearch.search(v2, "nisqually").size)
        // Version 1 files have no boxes: points 1.7 km apart, listed twice (as two areas listed it before).
        val v1 = parts.map { (k, idx) -> k to SearchIndex.decode(idx.encode(1)) }
        assertNull(v1[0].second.entries.single().box)
        assertEquals(2, MultiPackSearch.search(v1, "nisqually").size)
        // A river of the same name far away is another place.
        val far = SearchEntry("Nisqually River", null, PlaceKind.RIVER, -122.40, 47.05, 42, 12, null, EntryBox(-122.45, 47.0, -122.35, 47.1))
        assertEquals(2, MultiPackSearch.search(parts + ("8/40/90" to index(far)), "nisqually").size)
    }

    @Test
    fun versionTwoReadsVersionOne() {
        val box = EntryBox(-121.80, 46.76, -121.70, 46.78)
        val river = SearchEntry("Paradise River", null, PlaceKind.RIVER, -121.74, 46.77, 42, 10, null, box)
        val peak = SearchEntry("Panorama Point", null, PlaceKind.PEAK, -121.727, 46.802, 80, 12, 2097)
        val idx = index(river, peak)
        assertEquals(2, idx.encode()[4].toInt())
        val v2 = SearchIndex.decode(idx.encode()).entries.first { it.name == "Paradise River" }
        val b = assertNotNull(v2.box)
        assertTrue(b.minLon <= box.minLon && b.minLon > box.minLon - 2e-5 && b.maxLat >= box.maxLat && b.maxLat < box.maxLat + 2e-5, "$b")
        assertNull(SearchIndex.decode(idx.encode()).entries.first { it.name == "Panorama Point" }.box)
        val v1bytes = idx.encode(1)
        assertEquals(1, v1bytes[4].toInt())
        val v1 = SearchIndex.decode(v1bytes)
        assertEquals(idx.entries.map { it.copy(box = null).name }, v1.entries.map { it.name })
        assertTrue(v1.entries.all { it.box == null })
        assertEquals(idx.search("pa").map { it.entry.name }, v1.search("pa").map { it.entry.name })
        assertTrue(v1bytes.size < idx.encode().size)
    }

    /**
     * Proposal 0081's trigger: the merge over N = 1,000 shards with the query present in one of them, under 50 ms a query on the
     * JVM (the median of 21 queries after a warm-up). The other figures are printed for the report, not asserted.
     */
    @Test
    fun aMergeOverAThousandShardsTakesUnder50Ms() {
        val rnd = Random(460)
        val syllables = listOf("ka", "lo", "mi", "ra", "te", "no", "su", "vi", "da", "pe", "ri", "go", "ha", "ze", "bu", "ty")
        val suffixes = listOf("Creek", "Lake", "Peak", "Ridge", "Trail", "Road", "Falls", "Camp", "Butte", "Spring")
        val kinds = listOf(PlaceKind.STREAM, PlaceKind.LAKE, PlaceKind.PEAK, PlaceKind.RIDGE, PlaceKind.TRAIL, PlaceKind.ROAD, PlaceKind.WATERFALL, PlaceKind.HUT, PlaceKind.PEAK, PlaceKind.SPRING)
        val n = 1_000
        val perShard = 300
        val target = 617
        val shards = (0 until n).map { i ->
            val x = 40 + i % 40
            val y = 80 + i / 40
            val lon0 = x / 256.0 * 360 - 180
            val entries = (0 until perShard).map {
                val word = (0 until 2 + rnd.nextInt(3)).joinToString("") { syllables[rnd.nextInt(syllables.size)] }.replaceFirstChar { c -> c.uppercaseChar() }
                val s = rnd.nextInt(suffixes.size)
                SearchEntry("$word ${suffixes[s]}", null, kinds[s], lon0 + rnd.nextDouble() * 1.4, 47.0 - (y - 80) * 0.9 - rnd.nextDouble() * 0.9, 20 + rnd.nextInt(60), 12, null)
            } + if (i == target) listOf(SearchEntry("Tipsoo Lake", null, PlaceKind.LAKE, lon0 + 0.7, 46.87, 60, 12, null)) else emptyList()
            "8/$x/$y" to SearchIndex.of(entries, SearchSource("8-$x-$y-search.idx", "f$i", listOf(10, 12, 14), 0L))
        }
        fun median(query: String, check: (List<PackHit>) -> Unit): Double {
            repeat(5) { check(MultiPackSearch.search(shards, query, 46.87, -121.5)) }
            val ms = (0 until 21).map {
                val t0 = TimeSource.Monotonic.markNow()
                val hits = MultiPackSearch.search(shards, query, 46.87, -121.5)
                val e = t0.elapsedNow().inWholeMicroseconds / 1000.0
                check(hits)
                e
            }.sorted()
            return ms[ms.size / 2]
        }
        val present = median("tipsoo lake") { assertEquals("Tipsoo Lake", it.first().hit.entry.name) }
        val prefix = median("ka") { assertEquals(20, it.size) }
        val typo = median("tipsoe lake") { assertEquals("Tipsoo Lake", it.first().hit.entry.name) }
        println("T460-timing shards=$n entriesPerShard=$perShard presentMs=$present commonPrefixMs=$prefix typoPassMs=$typo")
        assertTrue(present < 50.0, "the merge over $n shards took $present ms")
    }

    private fun index(vararg e: SearchEntry) = SearchIndex.of(e.toList(), SearchSource("t-search.idx", "f", listOf(10, 12, 14), 0L))

    private fun xy(z: Int, lon: Double, lat: Double): IntArray {
        val n = 1 shl z
        val fx = (lon + 180) / 360 * n
        val r = lat * PI / 180
        val fy = (1 - ln(tan(r) + 1 / kotlin.math.cos(r)) / PI) / 2 * n
        val x = floor(fx).toInt()
        val y = floor(fy).toInt()
        return intArrayOf(x, y, ((fx - x) * EXTENT).toInt(), ((fy - y) * EXTENT).toInt())
    }

    private companion object {
        const val EXTENT = 4096
    }
}
