package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.PickStep
import io.github.jasondorjeshort.dystopo.packs.Holdings.Holding
import io.github.jasondorjeshort.dystopo.packs.Holdings.How
import io.github.jasondorjeshort.dystopo.packs.Holdings.Kind
import io.github.jasondorjeshort.dystopo.packs.Holdings.Online
import io.github.jasondorjeshort.dystopo.packs.Holdings.Overview
import io.github.jasondorjeshort.dystopo.packs.Holdings.Role
import io.github.jasondorjeshort.dystopo.packs.Holdings.Source
import io.github.jasondorjeshort.dystopo.packs.Holdings.Stored
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T341: [Holdings.vectorTile], the world overview (z0 to z5) against the online vector source (stored to z14). T354: the
 * lookup ([Holdings.tile], [Holdings.point]) on the two-maps fixture's pair, areas' cells, the cache, a map that is off, the
 * network's member; T565b: the pick of a block ([Holdings.block]) and the order it gives; [Holdings.pointZoom].
 */
class HoldingsTest {
    private val overview = Overview(0, 5)
    private fun online(allowed: Boolean = true, detail: Boolean = true, stored: Int = 14) = Online(stored, allowed, detail, if (allowed) null else "offline")

    private fun answer(z: Int, map: Boolean = false, ov: Overview? = overview, on: Online? = online(), cached: Boolean = false) =
        Holdings.vectorTile(z, map, ov, on, cached).let { Triple(it.serves, it.fetchBehind, it.cause) }

    @Test
    fun aMapAtItsOwnZoomsAnswersWhateverTheNetwork() {
        assertEquals(Triple(Source.MAP, false, "map"), answer(9, map = true))
        assertEquals(Triple(Source.MAP, false, "map"), answer(4, map = true, cached = true))
    }

    @Test
    fun atTheOverviewsZoomsTheNetworkGoesAheadUnderTheSetting() {
        // Not on the phone yet: the overview answers at once and the fetch runs behind it.
        assertEquals(Triple(Source.OVERVIEW, true, "online-fetching"), answer(3))
        // Fetched earlier: the kept online tile answers.
        assertEquals(Triple(Source.CACHE, false, "online-kept"), answer(5, cached = true))
        // The overview's own zoom range is the edge: z0 and z5 included.
        assertEquals(Source.OVERVIEW, answer(0).first)
        assertEquals(true, answer(0).second)
    }

    @Test
    fun withTheSettingOffNothingIsFetchedButTheKeptTileStillAnswers() {
        assertEquals(Triple(Source.OVERVIEW, false, "overview-online-off"), answer(4, on = online(detail = false)))
        // T356 (ADR 0066 decision 2): the kept tile is held by the phone, ranked by depth whatever the setting says.
        assertEquals(Triple(Source.CACHE, false, "online-kept"), answer(4, on = online(detail = false), cached = true))
    }

    @Test
    fun offlineTheOverviewAnswersAtOnceAndAKeptTileStillWins() {
        assertEquals(Triple(Source.OVERVIEW, false, "overview-not-allowed"), answer(4, on = online(allowed = false)))
        assertEquals(Triple(Source.CACHE, false, "online-kept"), answer(4, on = online(allowed = false), cached = true))
    }

    @Test
    fun theNetworkGoesAheadOnlyWhereItStoresDeeper() {
        // A source storing no deeper than the overview never goes ahead of it.
        assertEquals(Triple(Source.OVERVIEW, false, "overview"), answer(4, on = online(stored = 5)))
        assertEquals(Triple(Source.OVERVIEW, false, "overview"), answer(4, on = online(stored = 5), cached = true))
        assertEquals(Triple(Source.OVERVIEW, true, "online-fetching"), answer(4, on = online(stored = 6)))
    }

    @Test
    fun aboveTheOverviewTheNetworkAnswersAndWithoutASourceNothingDoes() {
        assertEquals(Triple(Source.NETWORK, false, "online"), answer(6))
        assertEquals(Triple(Source.NETWORK, false, "online"), answer(7, on = online(allowed = false)))
        assertEquals(Triple(Source.NONE, false, "no-source"), answer(6, on = null))
        assertEquals(Triple(Source.OVERVIEW, false, "overview"), answer(5, on = null))
        assertEquals(Triple(Source.NETWORK, false, "online"), answer(3, ov = null))
    }

    // ---- T354: the lookup ----

    private val wideBox = PackBounds(-121.95, 46.68, -121.45, 46.98)
    private val fineBox = PackBounds(-121.82, 46.80, -121.68, 46.90)
    private val summit = 46.8529 to -121.7604
    private val wideOnly = 46.73 to -121.56

    private fun map(name: String, box: PackBounds, vector: Int, dem: Int, chosen: Boolean = false, off: Boolean = false, profile: VectorProfile = VectorProfile.OUTDOORS, dateMs: Long = 0) =
        Holding(name, Kind.MAP, Stored(8, vector, box), Stored(8, dem, box), profile, chosen, off, dateMs = dateMs)

    /** The two-maps fixture's pair: the wide map's vector to z13 and elevation to z11, the fine one's both to z14. */
    private fun pair(chosenWide: Boolean) = listOf(map("wide", wideBox, 13, 11, chosen = chosenWide), map("fine", fineBox, 14, 14, chosen = !chosenWide))

    private fun serves(role: Role, at: Pair<Double, Double>, z: Int, holdings: List<Holding>, online: Online? = null) =
        Holdings.point(role, at.first, at.second, z, holdings, online).serving?.holding?.name

    @Test
    fun aFineMapInsideACoarseOneServesWhereItHoldsTheBlockWhicheverWasChosenLast() {
        for (chosenWide in listOf(true, false)) {
            val h = pair(chosenWide)
            // An elevation block (a z13 tile) lies inside the fine box: complete to z14 there, the wide map's to z11 at most.
            for (z in 12..15) assertEquals("fine", serves(Role.DEM, summit, z, h), "dem z$z chosenWide=$chosenWide")
            // A map block (a z11 tile) is wider than the fine box, so the fine map's is never complete: the wide map's z11 to z13,
            // and at z14, which the wide one lacks, the fine one's.
            for (z in 11..13) assertEquals("wide", serves(Role.VECTOR, summit, z, h), "vector z$z chosenWide=$chosenWide")
            assertEquals("fine", serves(Role.VECTOR, summit, 14, h), "vector z14 chosenWide=$chosenWide")
            for (z in 12..15) assertEquals("wide", serves(Role.DEM, wideOnly, z, h))
            val here = Holdings.point(Role.DEM, summit.first, summit.second, 13, h, null)
            assertEquals(listOf("fine", "wide"), here.members.map { it.holding.name })
            assertEquals(listOf(How.STORES, How.SYNTHESISES), here.members.map { it.how }, "the wide map's elevation stops at z11")
        }
    }

    @Test
    fun ofTwoMapsOfEqualDepthTheNewerServesWhicheverWasChosenLast() {
        for (newer in listOf("a", "b")) for (chosen in listOf("a", "b")) {
            val h = listOf("a", "b").map { map(it, wideBox, 14, 14, chosen = it == chosen, dateMs = if (it == newer) 2 else 1) }
            assertEquals(newer, serves(Role.DEM, summit, 13, h))
            assertEquals(newer, serves(Role.VECTOR, summit, 13, h))
            val here = Holdings.point(Role.VECTOR, summit.first, summit.second, 13, h, null)
            assertEquals(PickStep.NEWER, here.block?.step)
            assertEquals("map:$newer", here.block?.pick?.copy?.id)
        }
    }

    @Test
    fun theOutdoorsProfileIsAheadAtEqualDepthOnly() {
        val day = 5L
        val omt = map("omt", wideBox, 14, 14, profile = VectorProfile.OPENMAPTILES, dateMs = day)
        assertEquals("outdoors", serves(Role.VECTOR, summit, 13, listOf(omt, map("outdoors", wideBox, 14, 11))))
        assertEquals("omt", serves(Role.VECTOR, summit, 13, listOf(omt, map("outdoors", wideBox, 13, 11))), "the deeper one is complete to z14")
        assertEquals("omt", serves(Role.DEM, summit, 13, listOf(omt, map("outdoors", wideBox, 14, 11))), "elevation has no profile")
    }

    /** A cell holding: an area or the cache, holding exactly the tiles of [held]. */
    private fun cells(name: String, kind: Kind, vector: Int, dem: Int, held: Set<Triple<Int, Int, Int>>) =
        Holding(name, kind, Stored(8, vector), Stored(8, dem), VectorProfile.OPENMAPTILES, cells = { _, z, x, y -> Triple(z, x, y) in held })

    private fun tileOf(at: Pair<Double, Double>, z: Int): Triple<Int, Int, Int> =
        Holdings.point(Role.DEM, at.first, at.second, z, emptyList(), null).let { Triple(it.z, it.x, it.y) }

    @Test
    fun anAreasTileThenAMapsThenABrowsedOne() {
        val t13 = tileOf(wideOnly, 13)
        val area = cells("area", Kind.AREA, 15, 15, setOf(t13))
        val cache = cells("cache", Kind.CACHE, 14, 12, setOf(t13))
        val wide = map("wide", wideBox, 13, 11, chosen = true)
        // Elevation at z13: the area holds the tile; the browsed one is asked after it, and as the wide map stops at z11, before that.
        val here = Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 13, listOf(wide, cache, area), null)
        assertEquals(listOf("area", "cache", "wide"), here.members.map { it.holding.name })
        assertEquals("area", here.serving?.holding?.name)
        // Without the area the cached tile (z12 source) is deeper than the map's z11 elevation.
        assertEquals("cache", serves(Role.DEM, wideOnly, 13, listOf(wide, cache)))
        // A map that stores the tile itself goes before a browsed one, however deep that one's source is.
        assertEquals("deep", serves(Role.DEM, wideOnly, 13, listOf(map("deep", wideBox, 14, 14), cache)))
        assertEquals("even", serves(Role.DEM, wideOnly, 13, listOf(cells("cache", Kind.CACHE, 14, 15, setOf(t13)), map("even", wideBox, 13, 13))))
        // An area holds only its cells: a tile next to them is the map's.
        assertEquals("wide", serves(Role.DEM, wideOnly, 13, listOf(wide, cells("area", Kind.AREA, 15, 15, setOf(Triple(13, t13.second + 1, t13.third))))))
        // An area answers only at its own zooms.
        assertEquals("wide", Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 16, listOf(wide, area), null).serving?.holding?.name)
    }

    @Test
    fun aMapThatIsOffIsListedOffAndHoldsNothing() {
        val h = listOf(map("wide", wideBox, 13, 11), map("fine", fineBox, 14, 14, chosen = true, off = true))
        val here = Holdings.point(Role.DEM, summit.first, summit.second, 13, h, null)
        assertEquals("wide", here.serving?.holding?.name)
        assertEquals(listOf("wide"), here.members.map { it.holding.name })
        assertEquals(listOf("fine"), here.off.map { it.name })
        val alone = Holdings.point(Role.VECTOR, summit.first, summit.second, 13, h.drop(1), null)
        assertEquals(null, alone.serving)
        assertEquals(listOf("fine"), alone.off.map { it.name })
        assertEquals(emptyList(), Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 13, h, null).off.map { it.name }, "off only where it would hold the tile")
    }

    @Test
    fun theWorldOverviewIsLastAndAnEdgeTileGoesToTheHoldingThatHasAllOfIt() {
        val world = Holding("world", Kind.OVERVIEW, Stored(0, 5, PackBounds(-180.0, -85.0, 180.0, 85.0)), null, VectorProfile.OUTDOORS)
        val h = listOf(world, map("wide", wideBox, 13, 11))
        assertEquals("world", serves(Role.VECTOR, summit, 4, h))
        assertEquals("wide", serves(Role.VECTOR, summit, 12, h))
        // At z5 the wide map is not at its zooms (z8 up): the overview.
        assertEquals("world", serves(Role.VECTOR, summit, 5, h))
    }

    /** T565b: a map starts at z0 with the part of the tile inside its box: the overview draws the world, unless the map holds the tile whole. */
    @Test
    fun theOverviewComesBeforeATileClippedAtAMapsBox() {
        val world = Holding("world", Kind.OVERVIEW, Stored(0, 5, PackBounds(-180.0, -85.0, 180.0, 85.0)), null, VectorProfile.OUTDOORS)
        fun fromZ0(whole: Boolean) = Holding("map", Kind.MAP, Stored(0, 14, fineBox, whole), null, VectorProfile.OUTDOORS)
        for (z in 0..5) {
            val (_, x, y) = tileOf(summit, z)
            fun names(whole: Boolean) = Holdings.ranked(Role.VECTOR, z, x, y, listOf(fromZ0(whole), world)).first.map { it.holding.name }
            assertEquals(listOf("world", "map"), names(whole = false), "z$z")
            assertEquals(listOf("map", "world"), names(whole = true), "z$z")
        }
    }

    @Test
    fun theNetworkAddsWhereItStoresDeeper() {
        val h = pair(chosenWide = true)
        val on = Online(14, allowed = true, detail = true, demMaxZoom = 12)
        // Inside the wide map only: its elevation stops at z11, the source stores to z12.
        val wide = Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 13, h, on).network!!
        assertEquals(12, wide.adds)
        assertEquals(true, wide.ahead)
        assertEquals(false, Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 13, h, Online(14, true, detail = false, demMaxZoom = 12)).network!!.ahead)
        // Inside the fine map: nothing to add.
        assertEquals(null, Holdings.point(Role.DEM, summit.first, summit.second, 13, h, on).network!!.adds)
        // Outside both: the network is all there is (adds its depth; not "ahead" of anything).
        val outside = Holdings.point(Role.DEM, 46.0, -121.7, 13, h, on)
        assertEquals(null, outside.serving)
        assertEquals(12, outside.network!!.adds)
        assertEquals(false, outside.network!!.ahead)
        // Vector: z14 stored against the wide map's z13.
        assertEquals(14, Holdings.point(Role.VECTOR, wideOnly.first, wideOnly.second, 12, h, on).network!!.adds)
        assertEquals(null, Holdings.point(Role.DEM, summit.first, summit.second, 13, h, null).network)
    }

    @Test
    fun theHolderOfAWholeTileIsNeverBehindAnAncestorAClippedTileOrTheOverview() {
        // Every tile of z8 to z15 over three overlapping maps: the order is whole tiles in the pick's order, made ones, clipped ones.
        val third = PackBounds(-121.9, 46.85, -121.6, 47.0)
        val maps = listOf(map("wide", wideBox, 13, 11), map("fine", fineBox, 14, 14), map("plain", third, 14, 13, profile = VectorProfile.OPENMAPTILES))
        for (role in Role.entries) for (z in 8..15) {
            val t0 = tileOf(46.99 to -121.96, z)
            val t1 = tileOf(46.67 to -121.44, z)
            val step = maxOf(1, (t1.second - t0.second) / 8)
            for (x in t0.second..t1.second step step) for (y in t0.third..t1.third step step) {
                val here = Holdings.tile(role, z, x, y, maps, null)
                assertEquals(here.members.map { it.how.ordinal }.sorted(), here.members.map { it.how.ordinal }, "$role $z/$x/$y")
                val whole = here.members.filter { it.how == How.STORES }.map { "map:${it.holding.name}" }
                if (whole.size > 1) assertEquals(here.block!!.holders(z, x, y).map { it.copy.id }, whole, "$role $z/$x/$y")
            }
        }
    }

    // ---- T565b: the pick of a block ----

    /** An area whose copies hold the tiles of [held] in block [key]. */
    private fun areaOf(id: String, key: BlockKey, vararg held: Pair<String, (Int, Int, Int) -> Boolean>, dates: Map<String, Long> = emptyMap()) = Holding(
        id, Kind.AREA, Stored(8, 14, wideBox), Stored(8, 15, wideBox), cells = { _, z, x, y -> held.any { it.second(z, x, y) } }, id = "area:$id",
        parts = { k ->
            if (k != key) emptyList() else held.map { (copy, has) ->
                var t = BlockTiles()
                BlockTiles.forEach(key) { z, x, y -> if (has(z, x, y)) t = t.plus(BlockTiles.index(key, z, x, y)) }
                HeldPart(BlockCopy(copy, copy.substringBefore('@'), t.depth(key), BlockPick.RANK_PUBLIC, fetchedAtMs = dates[copy] ?: 0), t, setOf("area:$id"))
            }
        },
    )

    private val block = tileOf(summit, 11).let { (z, x, y) -> BlockKey.of(BlockLayer.MAP, z, x, y)!! }

    @Test
    fun anUnfinishedAreaTakesABlockOverOnlyOnceItIsComplete() {
        val t = tileOf(summit, 13)
        val m = map("wide", wideBox, 13, 11)
        val part = areaOf("a", block, "s/osm" to { z, x, y -> z < 14 || x % 2 == 0 })
        val here = Holdings.tile(Role.VECTOR, t.first, t.second, t.third, listOf(m, part), null)
        assertEquals("wide", here.serving?.holding?.name, "both complete to z13: the outdoors one")
        assertEquals(PickStep.RANK, here.block?.step)
        val t14 = tileOf(summit, 14)
        val at14 = Holdings.tile(Role.VECTOR, 14, t14.second and -2, t14.third, listOf(m, part), null)
        assertEquals("a", at14.serving?.holding?.name, "a tile only the unfinished area holds is drawn")
        val whole = areaOf("a", block, "s/osm" to { _, _, _ -> true })
        val after = Holdings.tile(Role.VECTOR, t.first, t.second, t.third, listOf(m, whole), null)
        assertEquals("a", after.serving?.holding?.name)
        assertEquals(PickStep.DEEPER, after.block?.step)
    }

    @Test
    fun aMapWhoseArchiveLacksTheTileComesAfterWhoHasIt() {
        val t = tileOf(summit, 13)
        // Newer and outdoors, so it is the block's pick; its directory has no such tile (a hole in the archive).
        val holed = Holding(
            "holed", Kind.MAP, Stored(0, 14, wideBox), Stored(8, 14, wideBox), VectorProfile.OUTDOORS, dateMs = 9,
            parts = { k ->
                var tiles = BlockTiles()
                BlockTiles.forEach(k, 14) { z, x, y -> if (Triple(z, x, y) != t) tiles = tiles.plus(BlockTiles.index(k, z, x, y)) }
                listOf(HeldPart(BlockCopy("map:holed", "holed", 14, BlockPick.RANK_OUTDOORS), tiles, setOf("map:holed")))
            },
        )
        val a = areaOf("a", block, "s/osm" to { z, _, _ -> z < 14 })
        val here = Holdings.tile(Role.VECTOR, t.first, t.second, t.third, listOf(holed, a), null)
        assertEquals("map:holed", here.block?.pick?.copy?.id)
        assertEquals(listOf("a" to How.STORES, "holed" to How.LACKS), here.members.map { it.holding.name to it.how })
        assertEquals("a", here.serving?.holding?.name)
        // The tile beside it is the pick's.
        val beside = Holdings.tile(Role.VECTOR, t.first, t.second xor 1, t.third, listOf(holed, a), null)
        assertEquals("holed", beside.serving?.holding?.name)
        // A browsed tile answers before it too; alone it is all there is.
        val browsed = Holding("cache", Kind.CACHE, Stored(0, 14), null, cells = { _, z, x, y -> Triple(z, x, y) == t })
        assertEquals("cache", Holdings.tile(Role.VECTOR, t.first, t.second, t.third, listOf(holed, browsed), null).serving?.holding?.name)
        assertEquals("holed", Holdings.tile(Role.VECTOR, t.first, t.second, t.third, listOf(holed), null).serving?.holding?.name)
    }

    @Test
    fun theBlocksNameTellsACopyFetchedAgainUnderItsNameFromTheOneBefore() {
        fun at(ms: Long, version: BlockVersion) = HeldBlock.of(block, listOf(HeldPart(BlockCopy("s/osm", "s", 11, 1, version, ms), BlockTiles().plus(BlockTiles.index(block, 11, block.x, block.y)), setOf("a")))).id
        assertTrue(at(1, BlockVersion()) != at(2, BlockVersion()))
        assertEquals(at(1, BlockVersion("v1")), at(2, BlockVersion("v1")), "a version's tiles do not change")
    }

    @Test
    fun theBlocksNameTellsOutdoorsTilesFromTheSameTilesUnmarked() {
        fun at(rank: Int, key: BlockKey = block, origin: BlockOrigin = BlockOrigin.SOURCE) =
            HeldBlock.of(key, listOf(HeldPart(BlockCopy("s/osm@1", "s", 11, rank, BlockVersion("1"), 1, origin), BlockTiles().plus(0), setOf("a")))).id
        // T564's mark comes after the tile: what was read as the public schema until then is read another way.
        assertTrue(at(BlockPick.RANK_UNKNOWN) != at(BlockPick.RANK_OUTDOORS))
        assertEquals(at(BlockPick.RANK_UNKNOWN), at(BlockPick.RANK_PUBLIC), "both are read as the public schema")
        assertEquals(at(BlockPick.RANK_PUBLIC, origin = BlockOrigin.PACK), at(BlockPick.RANK_OUTDOORS, origin = BlockOrigin.PACK), "a map's never changes")
        val heights = BlockKey(BlockLayer.ELEVATION, 13, block.x shl 2, block.y shl 2)
        assertEquals(at(13, heights), at(2, heights), "elevation has no schema")
    }

    @Test
    fun aTileThatMovesFromOneStoreToTheOtherChangesNoName() {
        // A source without versions: the loose tiles have their cell's date, the block's file its own.
        fun part(date: Long, from: Int, to: Int): HeldPart {
            var t = BlockTiles()
            for (i in from until to) t = t.plus(i)
            return HeldPart(BlockCopy("s/osm", "s", t.depth(block), 1, fetchedAtMs = date), t, setOf("area:a"))
        }
        val before = HeldBlock.of(block, listOf(part(5, 0, 85))).id
        for (moved in 1..84) assertEquals(before, HeldBlock.of(block, listOf(part(9, 0, moved), part(5, moved, 85))).id, "$moved in a file fetched later")
    }

    @Test
    fun anUpdateRunningIsACopyOfItsOwnAndTwoAreasOfOneCopyAreJoined() {
        val old = "s/osm@1" to { _: Int, _: Int, _: Int -> true }
        val dates = mapOf("s/osm@1" to 1L, "s/osm@2" to 2L)
        val running = Holdings.block(block, listOf(areaOf("a", block, old, "s/osm@2" to { z, _, _ -> z < 14 }, dates = dates)))
        assertEquals(listOf("s/osm@1", "s/osm@2"), running.parts.map { it.copy.id }, "the old one until the new is complete")
        val done = Holdings.block(block, listOf(areaOf("a", block, old, "s/osm@2" to { _, _, _ -> true }, dates = dates)))
        assertEquals("s/osm@2", done.pick?.copy?.id)
        assertEquals(PickStep.NEWER, done.step)
        assertTrue(running.id != done.id)
        // Two areas, each with half of the block's z14 tiles under the same copy: whole together.
        val halves = Holdings.block(block, listOf(0, 1).map { n -> areaOf("h$n", block, "s/osm" to { z, x, _ -> z < 14 || x % 2 == n }) })
        assertEquals(14, halves.parts.single().copy.depth)
        assertEquals(setOf("area:h0", "area:h1"), halves.pick?.holders)
    }

    @Test
    fun theDepthWantedNamesTheStepAndNeverChangesTheOrder() {
        val copies = listOf(
            areaOf("a", block, "a/osm" to { z, _, _ -> z < 14 }), areaOf("b", block, "b/osm" to { _, _, _ -> true }),
            areaOf("c", block, "c/osm" to { z, x, _ -> z < 13 || x % 2 == 0 }), map("m", wideBox, 13, 11),
        ).flatMap { it.partsOf(block) }
        val order = HeldBlock.of(block, copies).parts.map { it.copy.id }
        assertEquals(listOf("b/osm", "map:m", "a/osm", "c/osm"), order)
        for (depth in 11..15) assertEquals(order, HeldBlock.of(block, copies, depth).parts.map { it.copy.id }, "wanted $depth")
        assertEquals(PickStep.COMPLETE, HeldBlock.of(block, copies, 14).step)
        assertEquals(PickStep.DEEPER, HeldBlock.of(block, copies).step)
        assertEquals(null, HeldBlock.of(block, emptyList()).pick)
    }

    @Test
    fun aBrowsedTileComesAfterEveryWholeTileAndBeforeAClippedOne() {
        val t = tileOf(46.90 to -121.75, 13) // across the fine map's north edge
        val cache = cells("cache", Kind.CACHE, 14, 12, setOf(t))
        fun names(h: List<Holding>) = Holdings.tile(Role.VECTOR, t.first, t.second, t.third, h, null).members.map { it.holding.name }
        assertEquals(listOf("cache", "fine"), names(listOf(map("fine", fineBox, 14, 14), cache)))
        assertEquals(listOf("wide", "cache", "fine"), names(listOf(map("fine", fineBox, 14, 14), cache, map("wide", wideBox, 13, 11))))
    }

    // T572d
    @Test
    fun theDepthAtAPointIsTheDeepestZoomAtWhichAHeldTileCountsThere() {
        fun depth(vararg tiles: Pair<Int, Holdings.PointTile>, inBox: Int? = null, viewedTo: Int = 15, cap: Int = 15) = Holdings.pointDepth(cap, inBox, viewedTo) { tiles.toMap()[it] }
        val (area, viewed, map, cut) = Holdings.PointTile.entries
        assertEquals(null, depth())
        assertEquals(14, depth(inBox = 14))
        assertEquals(12, depth(inBox = 14, cap = 12))
        // Past a map's box: the zoom of its tile that reaches the point, and a tile viewed there where it is the deeper.
        assertEquals(9, depth(9 to map, 8 to map))
        assertEquals(13, depth(13 to viewed, 9 to map))
        assertEquals(9, depth(9 to map, 8 to viewed))
        assertEquals(11, depth(12 to map, inBox = 11), "inside another map: the two are joined at the finer's box")
        // One its box cuts may hold nothing there: after every other, and only then.
        assertEquals(8, depth(9 to cut, 8 to viewed))
        assertEquals(9, depth(9 to cut, 8 to cut))
        // Inside a coarse map.
        assertEquals(13, depth(13 to viewed, inBox = 11))
        assertEquals(15, depth(15 to area, 13 to viewed, inBox = 14))
        assertEquals(12, depth(13 to viewed, 12 to viewed, inBox = 11, viewedTo = 12))
        assertEquals(11, depth(13 to viewed, inBox = 11, viewedTo = 12))
    }

    @Test
    fun thePointZoomIsTheDeepestMapHoldingItAndTheOnlineSourceBehindItsInput() {
        assertEquals(14, Holdings.pointZoom(listOf(11, 14), listOf(11, 14), 15, onlineByDepth = false, cap = 14))
        assertEquals(11, Holdings.pointZoom(listOf(11), listOf(11, 14), 12, onlineByDepth = false, cap = 14), "inside the wide map only: the online source waits")
        assertEquals(12, Holdings.pointZoom(listOf(11), listOf(11, 14), 12, onlineByDepth = true, cap = 14), "with the input on the deeper online source counts")
        assertEquals(14, Holdings.pointZoom(emptyList(), listOf(14), 12, onlineByDepth = false, cap = 14), "past the boxes, inside a map's tiles")
        assertEquals(12, Holdings.pointZoom(emptyList(), emptyList(), 12, onlineByDepth = false, cap = 14))
        assertEquals(null, Holdings.pointZoom(emptyList(), emptyList(), null, onlineByDepth = false, cap = 14))
        assertEquals(13, Holdings.pointZoom(listOf(11), listOf(11, 14), 12, onlineByDepth = false, cap = 14, held = 13), "T572d: no coarser than what is held at the point")
        assertEquals(14, Holdings.pointZoom(emptyList(), listOf(14), null, onlineByDepth = false, cap = 14, held = 9), "past the box the windows reach into the map")
        assertEquals(14, Holdings.pointZoom(emptyList(), emptyList(), null, onlineByDepth = false, cap = 14, held = 15))
        val h = pair(chosenWide = true)
        val on = Online(14, true, true, demMaxZoom = 12)
        assertEquals(14, Holdings.readZoom(h, on, summit.first, summit.second, 14))
        assertEquals(11, Holdings.readZoom(h, on, wideOnly.first, wideOnly.second, 14))
        assertEquals(12, Holdings.readZoom(h, on, wideOnly.first, wideOnly.second, 14, onlineByDepth = true))
        assertEquals(11, Holdings.readZoom(h.map { if (it.name == "fine") Holding("fine", Kind.MAP, it.vector, it.dem, off = true) else it }, on, summit.first, summit.second, 14), "an off map is not read")
    }

    // T360
    @Test
    fun pastAMapsDeepestVectorZoomTheMapIsListedAsShallowerNotAsAMember() {
        val h = pair(chosenWide = true)
        // Inside the wide map only, at z14: the wide map stores vector to z13, so no member serves; it is the one shallower.
        val here = Holdings.point(Role.VECTOR, wideOnly.first, wideOnly.second, 14, h, null)
        assertEquals(emptyList(), here.members.map { it.holding.name })
        assertEquals(listOf("wide"), here.shallower.map { it.holding.name })
        assertEquals(listOf(13), here.shallower.map { it.depth })
        assertEquals(false, here.shallower.single().serves)
        // At its own zooms it is a member, and nothing is shallower.
        assertEquals(emptyList(), Holdings.point(Role.VECTOR, wideOnly.first, wideOnly.second, 13, h, null).shallower)
        // Inside both at z15: the fine map (z14) and the wide one (z13), deepest first.
        assertEquals(listOf("fine", "wide"), Holdings.point(Role.VECTOR, summit.first, summit.second, 15, h, null).shallower.map { it.holding.name })
        // A map that is off is not listed; elevation never lists any (a map past its depth is a member).
        assertEquals(emptyList(), Holdings.point(Role.VECTOR, wideOnly.first, wideOnly.second, 14, listOf(map("wide", wideBox, 13, 11, off = true)), null).shallower)
        assertEquals(emptyList(), Holdings.point(Role.DEM, wideOnly.first, wideOnly.second, 14, h, null).shallower)
        // The world overview (z0 to z5) is listed past its zooms too, after the maps.
        val world = Holding("world", Kind.OVERVIEW, Stored(0, 5, PackBounds(-180.0, -85.0, 180.0, 85.0)), null, VectorProfile.OPENMAPTILES)
        assertEquals(listOf("world"), Holdings.point(Role.VECTOR, summit.first, summit.second, 6, h + world, null).shallower.map { it.holding.name })
        assertEquals(listOf("wide", "world"), Holdings.point(Role.VECTOR, wideOnly.first, wideOnly.second, 14, h + world, null).shallower.map { it.holding.name })
        // Who serves is unchanged.
        assertEquals(null, here.serving)
    }
    // end T360

    // ---- T430: the source resolver and the cross-check (ADR 0077 decisions 3 and 4) ----

    @Test
    fun theNamesAskTheCacheAndTheNetworkOnlineAndOffline() {
        val on = Holdings.resolve(Holdings.Purpose.NAMES, online())
        assertEquals(listOf("map", "area", "overview", "cache", "network"), on.members.map { it.word })
        assertEquals(true, on.cache)
        assertEquals(true, on.policy.allowed)
        // Offline the cache is still a member; the network stays one, refused by its policy (the read says why).
        val off = Holdings.resolve(Holdings.Purpose.NAMES, online(allowed = false))
        assertEquals(true, off.cache)
        assertEquals(true, off.network)
        assertEquals(false, off.policy.allowed)
        assertEquals("offline", off.policy.reason)
        // No source set: no network member, the cache still asked.
        val none = Holdings.resolve(Holdings.Purpose.NAMES, null)
        assertEquals(listOf("map", "area", "overview", "cache"), none.members.map { it.word })
        assertEquals(false, none.policy.member)
    }

    @Test
    fun aloftTheNamesReadNoNetworkAndSayWhy() {
        assertEquals(Holdings.Purpose.NAMES_ALOFT, Holdings.Purpose.names(aloft = true))
        assertEquals(Holdings.Purpose.NAMES, Holdings.Purpose.names(aloft = false))
        val r = Holdings.resolve(Holdings.Purpose.NAMES_ALOFT, online())
        assertEquals(false, r.network)
        assertEquals(true, r.cache)
        assertEquals(true, r.purpose.record!!.contains("ADR 0060"))
        assertEquals(null, Holdings.Purpose.NAMES.record)
        assertEquals(null, Holdings.Purpose.TERRAIN.record)
    }

    @Test
    fun theTerrainGoesAheadByDepthOnlyUnderTheSettingWhileAllowed() {
        assertEquals(true, Holdings.resolve(Holdings.Purpose.TERRAIN, online()).policy.ahead)
        assertEquals(false, Holdings.resolve(Holdings.Purpose.TERRAIN, online(detail = false)).policy.ahead)
        assertEquals(false, Holdings.resolve(Holdings.Purpose.TERRAIN, online(allowed = false)).policy.ahead)
        // The names never go "ahead": what no source answered is read, nothing is fetched over a held tile.
        assertEquals(false, Holdings.resolve(Holdings.Purpose.NAMES, online()).policy.ahead)
    }

    @Test
    fun searchAndRoutingAreNamedPurposesWithTheirRecords() {
        val routing = Holdings.resolve(Holdings.Purpose.ROUTING, online())
        assertEquals(listOf("map", "area"), routing.members.map { it.word })
        assertEquals(true, Holdings.Purpose.ROUTING.record != null)
        // T434: layer B reads the roads rows the areas hold, never the cache nor the network, online or not.
        for (o in listOf(online(), online(allowed = false), null)) {
            val r = Holdings.resolve(Holdings.Purpose.ROUTING, o)
            assertEquals(false, r.cache)
            assertEquals(false, r.network)
        }
        assertEquals(true, Holdings.Purpose.ROUTING.record!!.contains("T434"))
        // T439: search reads the map viewed earlier (the tile cache) after the maps and areas, online or not, never the network.
        for (o in listOf(online(), online(allowed = false), null)) {
            val search = Holdings.resolve(Holdings.Purpose.SEARCH, o)
            assertEquals(listOf("map", "area", "cache"), search.members.map { it.word })
            assertEquals(true, search.cache)
            assertEquals(false, search.network)
            assertEquals(false, search.policy.member)
        }
        assertEquals(true, Holdings.Purpose.SEARCH.record!!.contains("T439"))
    }

    private fun rd(view: String, field: String, value: Any?, record: String? = null) = Holdings.Reading(view, field, value, record)

    @Test
    fun readingsThatAgreeGiveNoDisagreement() {
        val d = Holdings.agree(listOf(rd("horizon", "rangeM", 100_000.0), rd("panorama", "rangeM", 100_000.0), rd("viewshed", "rangeM", 100_000.0)))
        assertEquals(0, d.size)
    }

    @Test
    fun aDisagreementBetweenTwoRuledReadersHasNoReason() {
        // The bug of 2026-12-02: the Horizon view stopped at 30 km while the Panorama read to the view range.
        val d = Holdings.agree(listOf(rd("horizon", "rangeM", 30_000.0), rd("panorama", "rangeM", 100_000.0)))
        assertEquals(1, d.size)
        assertEquals(Holdings.NO_REASON, d[0].reason)
        assertEquals(false, d[0].documented)
        assertEquals(mapOf("horizon" to 30_000.0, "panorama" to 100_000.0), d[0].values)
    }

    @Test
    fun aRecordedReaderDepartsWithItsReason() {
        val d = Holdings.agree(
            listOf(
                rd("horizon", "namesNetwork", false, "ADR 0060"), rd("panorama", "namesNetwork", true), rd("viewshed", "namesNetwork", true),
                rd("search", "namesNetwork", false, "T39"),
            ),
        )
        assertEquals(1, d.size)
        assertEquals("ADR 0060; T39", d[0].reason)
        assertEquals(true, d[0].documented)
    }

    @Test
    fun aRecordDoesNotExcuseTwoRuledReadersThatDiffer() {
        val d = Holdings.agree(listOf(rd("a", "f", 1), rd("b", "f", 2), rd("c", "f", 3, "ADR x")))
        assertEquals(Holdings.NO_REASON, d.single().reason)
    }

    @Test
    fun numbersAgreeWithinTheFieldsTolerance() {
        val rs = listOf(rd("horizon", "elevationM", 1647.0), rd("panorama", "elevationM", 1651.0), rd("readout", "elevationM", 1649.5))
        assertEquals(0, Holdings.agree(rs, mapOf("elevationM" to 5.0)).size)
        assertEquals(1, Holdings.agree(rs).size)
    }
    // end T430

    @Test
    fun aMapsElevationGoesByItsOwnDateNotItsMapDatas() {
        // T569: past the depth both store, the last tie of the lookup; and the pick of a holding with no parts of its own.
        fun map(name: String, dataMs: Long, demMs: Long) = Holding(name, Kind.MAP, Stored(8, 12, box), Stored(8, 12, box), dateMs = dataMs, demDateMs = demMs)
        val maps = listOf(map("a", 9, 1), map("b", 3, 2))
        fun first(role: Role, z: Int): String? = Holdings.point(role, 46.85, -121.75, z, maps, null).serving?.holding?.name
        assertEquals("a", first(Role.VECTOR, 12))
        for (z in listOf(12, 14)) assertEquals("b", first(Role.DEM, z), "z$z")
    }

    private val box = PackBounds(-122.5, 46.0, -121.0, 47.5)
}
