package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse

/** T577: the hash does not see how a tile was compressed. */
class TileHashGzipTest {
    private val tile = VectorTile(listOf(Layer("water", (0 until 500).map { Feature(it.toLong(), emptyMap(), Geometry.Points(listOf(TilePoint(it, it * 7 % 4096)))) }))).encode()

    @Test
    fun aGzipTileHasThePlainOnesHash() {
        for (level in listOf(1, 9)) {
            val gz = ByteArrayOutputStream().also { o -> object : GZIPOutputStream(o) { init { def.setLevel(level) } }.use { it.write(tile) } }.toByteArray()
            assertContentEquals(TileHash.map(tile), TileHash.map(gz), "level $level")
        }
        // Every optional part of the header: extra field, name, comment, header checksum.
        val deflated = Deflater(6, true).run { setInput(tile); finish(); val b = ByteArray(tile.size + 100); b.copyOf(deflate(b)).also { end() } }
        fun le(v: Long) = ByteArray(4) { (v shr (8 * it)).toByte() }
        val gz = byteArrayOf(0x1f, 0x8b.toByte(), 8, 30, 0, 0, 0, 0, 0, 3, 3, 0, 1, 2, 3) + "name".encodeToByteArray() + 0 + "comment".encodeToByteArray() + 0 + 9 + 9 +
            deflated + le(CRC32().apply { update(tile) }.value) + le(tile.size.toLong())
        assertContentEquals(TileHash.map(tile), TileHash.map(gz))
    }

    @Test
    fun anElevationTileIsItsColoursWhateverThePngsFiltersAndAlpha() {
        fun png(type: Int, blue: Int = 0): ByteArray {
            val img = BufferedImage(64, 64, type)
            for (y in 0 until 64) for (x in 0 until 64) img.setRGB(x, y, (0xFF shl 24) or (0x83 shl 16) or (y shl 8) or (x * 3 + if (x == 63 && y == 63) blue else 0))
            return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
        }
        val rgb = png(BufferedImage.TYPE_INT_RGB)
        val rgba = png(BufferedImage.TYPE_INT_ARGB)
        assertFalse(rgb.contentEquals(rgba))
        assertContentEquals(TileHash.elevation(rgb), TileHash.elevation(rgba))
        assertFalse(TileHash.elevation(rgb).contentEquals(TileHash.elevation(png(BufferedImage.TYPE_INT_RGB, blue = 1))), "one pixel by 4 mm")
    }
}
