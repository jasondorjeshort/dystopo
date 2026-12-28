package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.tiles.ArgbImage
import io.github.jasondorjeshort.dystopo.tiles.ImageDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T568: how often the elevation is looked at for one tile, what it is noted with and which tag it gets ([TileAnswers]). */
class TileAnswersTest {
    private val z = 14
    private val x = 2650
    private val y = 5776

    private var size = 100L
    private var moves = 0L
    private var downloading = true
    private var looks = 0
    private var again = 0

    /** What the phone holds. */
    private var holds = { _: Int, _: Int, _: Int -> true }
    private var how = HeldTile.How.PICK

    private fun look(): PickedElevation = PickedElevation.of(listOf(PickedElevation.Window(z, x * 256, y * 256, 256)), 13, { "${it.copy}~$size" }) { tz, tx, ty ->
        if (!holds(tz, tx, ty)) null else HeldTile(Holdings.Role.DEM, how, 0, "src/dem@$size", tz, tx, ty, setOf("h"), { MapSchema.UNKNOWN }, { byteArrayOf(1) }, { null })
    }

    private val served = ServedTiles()

    /** What answers a vector or an elevation tile itself. */
    private var own = ServedTiles.Copy("map:x", ServedTiles.Of.MAP)

    /** As [TileService] lists them: a vector tile's own copy, then its ticks'; an elevation tile's own. */
    private fun copies(t: ServedTiles.Tile, e: PickedElevation): List<ServedTiles.Copy> = when (t.kind) {
        "osm" -> listOf(own) + e.copies(served::copyOf).map { it.copy(ticks = true) }
        "dem" -> listOf(own)
        else -> e.copies(served::copyOf)
    }
    private val answers = TileAnswers(
        served, { moves }, { downloading }, { looks++; look() }, { t, e -> copies(t, e!!) }, { _, e -> ServedTiles.tag(e!!.name, emptyList()) }, { again++ },
    )
    private val tile = ServedTiles.Tile("contours", z, x, y)
    private fun ask(has: String? = null, kind: String = "contours", make: () -> Unit = {}) = answers.answer(kind, z, x, y, has) { make(); TileResult(200, "application/x-protobuf", byteArrayOf(1)) }
    private fun stale(kind: String? = null) = served.stale({ kind == null || it.kind == kind }) { copies(it, look()) }

    /** The area's tiles are stored anew under another version. */
    private fun landed() {
        size++
        moves++
    }

    private fun pick(): PickedTile = PickedTile(look(), false, 13, DecodedTiles(ImageDecoder { ArgbImage(256, 256, IntArray(256 * 256)) }), { "${it.copy}~$size" }, ::look, { false }, { true })

    @Test
    fun aTileFromTheMapsOrOnlineAloneIsLookedUpOnceWhileNothingChanges() {
        ask()
        assertEquals(1, looks)
        downloading = false
        ask()
        assertEquals(2, looks)
        ask { landed() }
        assertEquals(4, looks, "something came while it was made")
        assertEquals(1, again, "and it is looked at again")
        assertEquals(listOf(tile), stale(), "noted as before the change: it may not be in it")
    }

    @Test
    fun aPickedTileIsNotedWithWhatItWasMadeFrom() {
        ask { answers.asked("contours", z, x, y)!!.pick = pick().also { it.found = true }; landed() }
        assertEquals(1, looks, "the stored tile of its name: nothing is looked up again")
        assertEquals(listOf(tile), stale())
        ask { answers.asked("contours", z, x, y)!!.pick = pick().also { it.keepAs() } }
        assertEquals(2, looks, "the look after the making is the tile's own")
        assertEquals(emptyList(), stale())
        assertNull(answers.asked("contours", z, x, y), "no tile is being answered")
    }

    /** Tile z/x/y at the zoom read comes, where none was. */
    private fun came() {
        holds = { _, _, _ -> true }
        moves++
    }

    private fun lacking() {
        holds = { tz, tx, ty -> !(tz == z && tx == x && ty == y) }
        again = 0
    }

    /** Elevation lands under a tile that is being made: the tile was made without it and is drawn again. By the pick, and by the maps alone. */
    @Test
    fun whatLandsWhereNothingWasWhileATileIsMadeIsNotInIt() {
        for (kind in listOf("contours", "shade")) for (picked in listOf(true, false)) {
            lacking()
            ask(kind = kind) {
                val p = pick()
                came()
                if (picked) answers.asked(kind, z, x, y)!!.pick = p.also { assertNull(it.keepAs()) }
            }
            assertEquals(1, again, "$kind $picked: looked at again")
            assertEquals(listOf(ServedTiles.Tile(kind, z, x, y)), stale(), "$kind $picked")
            ask(kind = kind) { if (picked) answers.asked(kind, z, x, y)!!.pick = pick().also { it.keepAs() } }
            assertEquals(emptyList(), stale(), "$kind $picked: made with it, and told no more")
        }
    }

    /** A tile that asks the network for what it lacks has what it fetched: that landed by its own doing. */
    @Test
    fun whatATileFetchedForItselfIsInIt() {
        how = HeldTile.How.BROWSED
        lacking()
        ask { answers.asked("contours", z, x, y)!!.online = true; came() }
        assertEquals(emptyList(), stale())
    }

    /** A vector tile is noted with the elevation its ticks were turned by, and looked at again where something came meanwhile. */
    @Test
    fun aVectorTileIsNotedWithWhatItsTicksWereTurnedBy() {
        lacking()
        ask(kind = "osm") { came() }
        assertEquals(1, again)
        assertEquals(listOf(ServedTiles.Tile("osm", z, x, y)), stale(), "turned by the look before")
        lacking()
        ask(kind = "osm") { came(); answers.asked("osm", z, x, y)!!.cliffs = look() }
        assertEquals(emptyList(), stale(), "turned by the look after")
    }

    /**
     * An area's own tile lands while the map is given a wider zoom in its place, or elevation made of one: it is not in what was given, and
     * the tile is drawn again. A viewed tile that landed meanwhile was fetched by the ask itself (T602).
     */
    @Test
    fun anAreasTileThatLandsWhileAWiderZoomIsGivenIsNotInIt() {
        val none = ServedTiles.Copy(null, ServedTiles.Of.NOTHING)
        for (kind in listOf("osm", "dem")) {
            val told = listOf(ServedTiles.Tile(kind, z, x, y))
            own = none
            again = 0
            ask(kind = kind) { own = ServedTiles.Copy("s/$kind", ServedTiles.Of.AREA); moves++ }
            assertEquals(1, again, "$kind: looked at again")
            assertEquals(told, stale(kind), kind)
            ask(kind = kind)
            assertEquals(emptyList(), stale(kind), "$kind: given now, and told no more")
            own = none
            ask(kind = kind) { own = ServedTiles.Copy("t/$kind", ServedTiles.Of.BROWSED); moves++ }
            assertEquals(emptyList(), stale(kind), "$kind: fetched by the ask itself")
        }
    }

    /** What the map keeps of one tile, as its store on the phone does: an answer without a tag leaves the tag of the answer before beside the new bytes. */
    private inner class MapStore {
        var tag: String? = null
        var shows: Long? = null

        fun ask(status: Int = 200, wider: Int? = null, meanwhile: () -> Unit = {}): Int {
            val r = answers.answer("contours", z, x, y, tag) {
                val made = size
                meanwhile()
                TileResult(status, "application/x-protobuf", if (status == 200) made.toString().toByteArray() else ByteArray(0), wider)
            }
            if (r.status != 304) shows = if (r.status == 200) r.body.decodeToString().toLong() else null
            r.headers["ETag"]?.let { tag = it }
            return r.status
        }
    }

    private fun holdsNow(what: Long, download: Boolean) {
        size = what
        moves++
        downloading = download
    }

    /** An area comes, goes and comes again with the same tiles: the map is given them again, whatever it was given in between. */
    private fun comesAgain(between: MapStore.() -> Unit) {
        val map = MapStore()
        holdsNow(100, download = true)
        map.ask()
        assertEquals(100L, map.shows)
        map.between()
        assertTrue(map.shows != 100L, "the area is gone")
        holdsNow(100, download = true)
        assertEquals(200, map.ask(), "what the map has is not the area's")
        assertEquals(100L, map.shows)
        assertEquals(304, map.ask(), "and now it is")
    }

    @Test
    fun anAreaThatComesAgainIsDrawnAfterAnAnswerWithoutADownload() = comesAgain {
        holdsNow(7, download = false)
        ask()
    }

    @Test
    fun anAreaThatComesAgainIsDrawnWhereNothingWasMeanwhile() = comesAgain {
        holdsNow(7, download = false)
        ask(status = 404)
    }

    @Test
    fun anAreaThatComesAgainIsDrawnOverAWiderZoom() = comesAgain {
        holdsNow(7, download = true)
        ask(wider = 12)
    }

    @Test
    fun anAreaThatComesAgainIsDrawnOverATileWhoseCopyChangedWhileItWasMade() = comesAgain {
        holdsNow(7, download = true)
        ask { landed() }
    }

    /** An answer without a tag of its own tells an ask that brought one so, with a tag no copy has; an ask that brought none, and an error, get none. */
    @Test
    fun anAnswerWithoutATagOfItsOwnTakesTheMapsTagAway() {
        val none = "\"none\""
        val tag = assertNotNull(ask().headers["ETag"])
        assertTrue(Regex("\"[0-9a-f]{8}\"").matches(tag), "no copy's tag is $none")
        downloading = false
        landed()
        assertNull(ask().headers["ETag"])
        assertEquals(none, ask(has = tag).headers["ETag"])
        ask(has = none).let { assertEquals(200 to none, it.status to it.headers["ETag"]) }
        assertNull(answers.answer("contours", z, x, y, tag) { TileResult(503, "text/plain", ByteArray(0)) }.headers["ETag"], "the map keeps its bytes, and their tag is right")
        downloading = true
        val now = ask(has = none)
        assertEquals(200, now.status)
        assertEquals(304, ask(has = assertNotNull(now.headers["ETag"])).status)
    }

    @Test
    fun theTagIsGivenDuringADownloadAndOnlyForATileThatDidNotChangeMeanwhile() {
        val tag = assertNotNull(ask().headers["ETag"])
        val same = ask(has = tag) { error("not made") }
        assertEquals(304, same.status)
        assertEquals(tag, same.headers["ETag"])
        assertEquals(1L, served.unchanged)
        landed()
        val other = ask(has = tag)
        assertEquals(200, other.status)
        assertTrue(assertNotNull(other.headers["ETag"]) != tag)
        assertNull(ask { landed() }.headers["ETag"], "which of the two it shows is not known")
        downloading = false
        assertNull(ask().headers["ETag"])
    }
}
