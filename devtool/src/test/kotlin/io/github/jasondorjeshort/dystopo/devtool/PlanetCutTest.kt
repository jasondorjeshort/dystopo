package io.github.jasondorjeshort.dystopo.devtool

import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.Directory
import io.github.jasondorjeshort.dystopo.pmtiles.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T442: `planet-cut`'s planner over a small archive in memory (no network), its MVT comparison, and `seam-bias`. */
class PlanetCutTest {
    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** An archive of all 16 tiles at z2 in one leaf: tile i's contents are i + 1 bytes long, the last four share one. */
    private fun archive(lengths: (Int) -> Int = { it + 1 }): ByteArray {
        val ids = (0 until 4).flatMap { x -> (0 until 4).map { y -> TileIds.fromZxy(2, x, y) } }.sorted()
        val entries = ArrayList<Entry>()
        var off = 0L
        for ((i, id) in ids.withIndex()) {
            if (i >= 13) continue
            val run = if (i == 12) 4 else 1
            entries += Entry(id, off, lengths(i), run)
            off += lengths(i)
        }
        val data = off
        val leaf = gzip(Directory.encode(entries))
        val root = gzip(Directory.encode(listOf(Entry(ids.first(), 0, leaf.size, 0))))
        val h = PmtilesHeader(
            rootDirectoryOffset = PmtilesHeader.SIZE.toLong(), rootDirectoryLength = root.size.toLong(),
            metadataOffset = PmtilesHeader.SIZE.toLong() + root.size, metadataLength = 0,
            leafDirectoriesOffset = PmtilesHeader.SIZE.toLong() + root.size, leafDirectoriesLength = leaf.size.toLong(),
            tileDataOffset = PmtilesHeader.SIZE.toLong() + root.size + leaf.size, tileDataLength = data,
            addressedTiles = 16, tileEntries = entries.size.toLong(), tileContents = entries.size.toLong(), clustered = true,
            internalCompression = Compression.GZIP, tileCompression = Compression.GZIP, tileType = TileType.MVT,
            minZoom = 2, maxZoom = 2, minLon = -180.0, minLat = -85.0, maxLon = 180.0, maxLat = 85.0,
            centerZoom = 2, centerLon = 0.0, centerLat = 0.0,
        )
        return h.encode() + root + leaf + ByteArray(data.toInt())
    }

    private class MemoryReader(val bytes: ByteArray) : RangeReader {
        var reads = 0
        override fun read(start: Long, length: Int, purpose: String): ByteArray {
            reads++
            return bytes.copyOfRange(start.toInt(), minOf(bytes.size, (start + length).toInt()))
        }
    }

    private fun all(z: Int) = TileSet(z).also { s -> for (y in 0 until (1 shl z)) s.addRow(y, 0, (1 shl z) - 1) }

    @Test
    fun mergesRangesWithinTheGap() {
        val iv = listOf(0L to 10L, 10L to 20L, 30L to 40L, 30L to 40L)
        assertEquals(listOf(0L to 20L, 30L to 40L), PlanetCut.merge(iv, 0))
        assertEquals(listOf(0L to 40L), PlanetCut.merge(iv, 10))
        assertEquals(3L, PlanetCut.requestsInBlocks(listOf(0L to 25L, 30L to 31L), 16))
    }

    @Test
    fun plansFromTheDirectoriesOnly() {
        val bytes = archive()
        val reader = MemoryReader(bytes)
        val arc = PlanetArchive(reader)
        val report = PlanetCut.plan(arc, mapOf(2 to all(2)), listOf(2))
        @Suppress("UNCHECKED_CAST")
        val z2 = (report["perZoom"] as Map<String, Map<String, Any?>>).getValue("2")
        assertEquals(16, z2["tilesPresent"])
        assertEquals(13, z2["distinctContents"])
        assertEquals((1..13).sum().toLong(), z2["bytes"])
        @Suppress("UNCHECKED_CAST")
        val cut = (report["cuts"] as Map<String, Map<String, Any?>>).getValue("z0-2")
        @Suppress("UNCHECKED_CAST")
        assertEquals(1, (cut["gap0"] as Map<String, Any?>)["ranges"], "clustered contents are one run")
        assertEquals(2, report["directoryRequests"])
        assertEquals(2, reader.reads, "the header with the root, then the one leaf; never tile data")
    }

    @Test
    fun diffCountsCellsWhoseStoredLengthChanged() {
        val a = PlanetArchive(MemoryReader(archive()))
        val b = PlanetArchive(MemoryReader(archive { if (it == 3) 100 else it + 1 }))
        val r = PlanetCut.directoryDiff(a, b, all(2))
        assertEquals(1, r["cellsLengthOrPresenceDiffers"])
        assertEquals(1, r["tilesLengthOrPresenceDiffers"])
        assertEquals(16, r["tilesPresentEitherRun"])
    }

    private fun varint(v: Long): ByteArray {
        val o = ByteArrayOutputStream()
        var x = v
        while (true) {
            if (x < 0x80) {
                o.write(x.toInt())
                return o.toByteArray()
            }
            o.write(((x and 0x7f) or 0x80).toInt())
            x = x ushr 7
        }
    }

    private fun field(n: Int, b: ByteArray) = varint((n shl 3 or 2).toLong()) + varint(b.size.toLong()) + b
    private fun field(n: Int, v: Long) = varint((n shl 3).toLong()) + varint(v)

    private fun feature(id: Long, geom: ByteArray) =
        field(1, id) + field(2, byteArrayOf(0, 0)) + field(3, 1L) + field(4, geom)

    private fun tile(vararg feats: ByteArray) =
        field(3, field(1, "poi".toByteArray()) + feats.fold(ByteArray(0)) { acc, f -> acc + field(2, f) } +
            field(3, "class".toByteArray()) + field(4, field(1, "peak".toByteArray())))

    @Test
    fun comparesDecodedTilesWithoutOrderOrIds() {
        val a = tile(feature(1, byteArrayOf(9, 2, 2)), feature(2, byteArrayOf(9, 4, 4)))
        assertEquals(0, PlanetCut.compare(a, a.copyOf()))
        assertEquals(1, PlanetCut.compare(a, tile(feature(2, byteArrayOf(9, 4, 4)), feature(1, byteArrayOf(9, 2, 2)))), "order only")
        assertEquals(1, PlanetCut.compare(a, tile(feature(7, byteArrayOf(9, 2, 2)), feature(8, byteArrayOf(9, 4, 4)))), "ids only")
        assertEquals(2, PlanetCut.compare(a, tile(feature(1, byteArrayOf(9, 2, 6)), feature(2, byteArrayOf(9, 4, 4)))), "a moved point")
    }

    @Test
    fun readsAnOsmosisPoly() {
        val rings = PlanetCut.polyRings("none\n1\n   -1.2E+02   4.6E+01\n   -1.1E+02   4.6E+01\n   -1.1E+02   4.7E+01\nEND\nEND\n")
        assertEquals(listOf("46.0,-120.0;46.0,-110.0;47.0,-110.0"), rings)
    }

    @Test
    fun aConstantStepIsTakenOutByThePerimeterBias() {
        // The top covers the left half; the fill lies 10 m above it everywhere (a canopy on flat ground).
        val w = 60
        val h = 40
        val t = ElevationGrid(w, h, 10.0, FloatArray(w * h) { if (it % w < 30) 100f else Float.NaN })
        val c = ElevationGrid(w, h, 10.0, FloatArray(w * h) { 110f })
        val r = SeamBias.measure(t, c, 100.0, 200.0, 200.0, 1200.0, 1800.0)
        @Suppress("UNCHECKED_CAST")
        val hard = (r.report["hardStepM"] as Map<String, Map<String, Any?>>).getValue("all")
        assertEquals(10.0, hard["median"])
        @Suppress("UNCHECKED_CAST")
        val residual = (r.report["residualStepWithBiasM"] as Map<String, Map<String, Any?>>).getValue("all")
        assertEquals(0.0, residual["absMax"])
        for (k in 0 until w * h) if (k % w < 30) assertTrue(kotlin.math.abs(r.corrected.values[k] - 100f) < 1e-3, "the corrected band is flat")
    }
}
