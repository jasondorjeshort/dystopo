package io.github.jasondorjeshort.dystopo.mvt

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** T600: a map's edge tile: the next copy's whole tile, plus what it lacks of the clipped one. Made-up tiles. */
class EdgeTileTest {
    private fun s(v: String): Value = Value.StringValue(v)
    private fun line(cls: String, vararg xy: Int, id: Long? = null, more: Map<String, Value> = emptyMap()) =
        Feature(id, mapOf("class" to s(cls)) + more, Geometry.Lines(listOf(List(xy.size / 2) { TilePoint(xy[2 * it], xy[2 * it + 1]) })))
    private fun roads(vararg f: Feature) = Layer("transportation", f.toList())
    private fun tile(vararg l: Layer) = VectorTile(l.toList()).encode()
    private fun classes(tile: ByteArray, layer: String) = VectorTile.decode(tile).layer(layer)?.features?.map { it.properties.getValue("class").asText() }

    @Test
    fun aClassTheWholeTileHasNoneOfIsAddedAndNoOther() {
        val whole = tile(roads(line("primary", 0, 0, 4096, 4096), line("minor", 0, 9, 90, 9)), Layer("waterway", listOf(line("river", 0, 50, 4096, 50))), Layer("water", emptyList()))
        val clipped = tile(
            Layer("waterway", listOf(line("river", 0, 51, 2000, 51), line("stream", 7, 7, 8, 80))),
            roads(line("primary", 0, 1, 2000, 2001), line("path", 5, 5, 60, 70, id = 9, more = mapOf("sac_scale" to s("hiking"), "informal" to Value.IntValue(1))), line("track", 1, 2, 3, 4)),
            Layer("landcover", listOf(line("wood", 0, 0, 1, 1))), Layer("outdoor_poi", listOf(line("hut", 0, 0, 1, 1))),
        )
        val made = EdgeTile.make(whole, clipped)
        val t = VectorTile.decode(made)
        assertEquals(listOf("transportation", "waterway", "water", "landcover", "outdoor_poi"), t.layers.map { it.name }, "no layer twice")
        assertEquals(listOf("primary", "minor", "path", "track"), classes(made, "transportation"))
        assertEquals(listOf("river", "stream"), classes(made, "waterway"))
        // What was there is as it was, and what came kept its id, properties and line.
        assertEquals(VectorTile.decode(whole).layer("transportation")!!.features, t.layer("transportation")!!.features.take(2))
        assertEquals(VectorTile.decode(clipped).layer("transportation")!!.features[1], t.layer("transportation")!!.features[2])
    }

    @Test
    fun theKeysAndValuesOfTheWholeTileAreUsedAgain() {
        // A key twice in one layer's table would hide the property from a reader that looks a key up once.
        val made = EdgeTile.make(tile(roads(line("primary", 0, 0, 9, 9, more = mapOf("ref" to s("1"))))), tile(roads(line("path", 0, 0, 9, 9, more = mapOf("ref" to s("2"), "name" to s("Trail"))))))
        val r = ProtoReader(made).run { readKey(); readMessage() }
        val keys = ArrayList<String>()
        while (r.hasMore) r.readKey().let { k -> if (ProtoReader.fieldNumber(k) == 3) keys += r.readString() else r.skip(ProtoReader.wireType(k)) }
        assertEquals(listOf("class", "ref", "name"), keys)
    }

    @Test
    fun nothingToAddGivesTheWholeTilesBytes() {
        val whole = tile(roads(line("path", 0, 0, 9, 9)), Layer("water", emptyList()))
        assertContentEquals(whole, EdgeTile.make(whole, tile(roads(line("path", 0, 0, 5, 5)))))
        assertSame(whole, EdgeTile.addLayers(whole, tile(roads(line("track", 0, 0, 5, 5)))))
        val bad = byteArrayOf(26, 99, 1)
        assertSame(whole, EdgeTile.make(whole, bad))
        assertSame(whole, EdgeTile.addLayers(whole, bad))
        assertSame(bad, EdgeTile.make(bad, whole))
    }

    @Test
    fun aLayerInOtherUnitsAddsNoLines() {
        val whole = tile(roads(line("primary", 0, 0, 9, 9)))
        assertEquals(listOf("primary"), classes(EdgeTile.make(whole, tile(Layer("transportation", listOf(line("path", 0, 0, 9, 9)), extent = 8192))), "transportation"))
    }

    // ---- lakes ----

    private fun lake(id: Long?, name: String, vararg xy: Int): Feature {
        val pts = List(xy.size / 2) { TilePoint(xy[2 * it], xy[2 * it + 1]) }
        return Feature(id, mapOf("class" to s("lake"), "name" to s(name)), if (pts.size == 1) Geometry.Points(pts) else Geometry.Lines(listOf(pts)))
    }
    private fun names(vararg f: Feature) = tile(Layer(LineLabels.LAYER, f.toList()))

    /** The names the tile draws: those whose point lies in it, a line's as the phone serves it. */
    private fun drawn(tile: ByteArray) = VectorTile.decode(LineLabels.asPoints(tile)).layer(LineLabels.LAYER)?.features.orEmpty()
        .filter { f -> (f.geometry as Geometry.Points).points.any { LineLabels.inTile(it, 4096) } }.map { it.properties.getValue("name").asText() }

    /** The tile to the east is drawn from the clipped copy, the others are not. */
    private val east = { dx: Int, dy: Int -> dx == 1 && dy == 0 }

    @Test
    fun aLakeAcrossTheEdgeHasOneName() {
        // The public line's middle is here, the map's point in its own tile to the east: that one names it.
        val here = names(lake(1, "Long Lake", 3000, 500, 4600, 500), lake(2, "Other Lake", 100, 100, 300, 100))
        assertEquals(listOf("Other Lake"), drawn(EdgeTile.make(here, names(lake(1, "Long Lake", 4200, 500)), east)))
        // The same where the ids differ, by the name; to the west the next copy draws, so this tile keeps its name.
        assertEquals(listOf("Other Lake"), drawn(EdgeTile.make(here, names(lake(77, "Long Lake", 4200, 500)), east)))
        assertEquals(listOf("Long Lake", "Other Lake"), drawn(EdgeTile.make(here, names(lake(1, "Long Lake", 4200, 500))) { dx, _ -> dx == -1 }))
        // Both points here: the public one alone.
        assertEquals(listOf("Long Lake", "Other Lake"), drawn(EdgeTile.make(here, names(lake(1, "Long Lake", 4000, 500)), east)))
    }

    @Test
    fun aLakeNeitherSideWouldNameIsNamedHere() {
        // The public middle lies in the map's own tile, which does not draw it; the map's point lies here.
        val whole = names(lake(1, "Long Lake", 3800, 500, 5400, 500))
        assertEquals(emptyList(), drawn(whole))
        val map = names(lake(1, "Long Lake", 4000, 500), lake(5, "Small Lake", 3500, 900))
        assertEquals(listOf("Long Lake", "Small Lake"), drawn(EdgeTile.make(whole, map, east)))
        // Where the next copy draws that neighbour it names the lake there.
        assertEquals(listOf("Small Lake"), drawn(EdgeTile.make(whole, map)))
    }
}
