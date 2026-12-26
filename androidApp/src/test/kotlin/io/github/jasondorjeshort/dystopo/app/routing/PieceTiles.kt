package io.github.jasondorjeshort.dystopo.app.routing

import io.github.jasondorjeshort.dystopo.dem.Terrarium
import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** The tiles of the server test's synthetic pack (`PieceRoutesTest.pack`): a road across each and a path down it, and sloping ground. */
internal object PieceTiles {
    fun road(x: Int, y: Int, name: String = "Road"): ByteArray {
        fun line(cls: String, name: String, vararg p: Pair<Int, Int>) =
            Feature(null, mapOf("class" to Value.StringValue(cls), "name" to Value.StringValue(name)), Geometry.Lines(listOf(p.map { TilePoint(it.first, it.second) })))
        return VectorTile(listOf(Layer("transportation", listOf(
            line("minor", "$name $y", 0 to 2048, 2048 to 2048 + x % 7 * 40, 4096 to 2048),
            line("path", "Trail $x", 2048 to 0, 2048 to 2048 + x % 7 * 40, 2048 to 4096),
        )))).encode()
    }

    fun height(x: Int, y: Int): ByteArray {
        val raw = ByteArray(256 * (1 + 256 * 3))
        var i = 0
        for (j in 0 until 256) { i++; for (k in 0 until 256) { val c = Terrarium.encode(1600f + (x % 8) * 20 + (y % 8) * 10 + k / 4f); raw[i++] = (c shr 16).toByte(); raw[i++] = (c shr 8).toByte(); raw[i++] = c.toByte() } }
        val d = Deflater().apply { setInput(raw); finish() }
        val z = ByteArrayOutputStream().also { o -> val b = ByteArray(8192); while (!d.finished()) o.write(b, 0, d.deflate(b)) }.toByteArray()
        val out = ByteArrayOutputStream()
        val w = DataOutputStream(out)
        fun chunk(type: String, body: ByteArray) {
            val t = type.toByteArray()
            w.writeInt(body.size); w.write(t); w.write(body)
            w.writeInt(CRC32().apply { update(t); update(body) }.value.toInt())
        }
        w.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk("IHDR", ByteArrayOutputStream().also { DataOutputStream(it).run { writeInt(256); writeInt(256); write(byteArrayOf(8, 2, 0, 0, 0)) } }.toByteArray())
        chunk("IDAT", z); chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
}
