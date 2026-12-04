package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.server.RenderFonts
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.min

/**
 * T446: a mask drawn over a basemap of the bundled country outlines (Natural Earth 1:50m, offline): sea blue, land
 * beige, borders grey, the mask's tiles orange at half opacity, the edge areas as boxes (green when the expectation
 * holds, red when not) with their names. A window of z10 tiles at [pxPerTile].
 */
object MaskPng {
    class Marker(val name: String, val bbox: List<Double>, val ok: Boolean)

    /** The window of [set]'s tiles, grown by [margin] tiles, as x0, y0, x1, y1 (inclusive). */
    fun window(set: TileSet, margin: Int): IntArray {
        var x0 = Int.MAX_VALUE
        var x1 = Int.MIN_VALUE
        var y0 = Int.MAX_VALUE
        var y1 = Int.MIN_VALUE
        set.forEachRow { y, a, b -> x0 = min(x0, a); x1 = max(x1, b); y0 = min(y0, y); y1 = max(y1, y) }
        val n = (1 shl set.z) - 1
        return intArrayOf(max(0, x0 - margin), max(0, y0 - margin), min(n, x1 + margin), min(n, y1 + margin))
    }

    /** A window of [radius] tiles around ([lon], [lat]) at zoom [z]. */
    fun windowAround(lon: Double, lat: Double, z: Int, radius: Int): IntArray {
        val n = (1 shl z) - 1
        val x = WebMercator.lonToX(lon, z).toInt()
        val y = WebMercator.latToY(lat, z).toInt()
        return intArrayOf(max(0, x - radius), max(0, y - radius), min(n, x + radius), min(n, y + radius))
    }

    fun write(set: TileSet, win: IntArray, pxPerTile: Int, markers: List<Marker>, title: String, out: File, outline: List<List<AreaPoint>> = emptyList()) {
        val z = set.z
        val (wx0, wy0, wx1, wy1) = listOf(win[0], win[1], win[2], win[3])
        val w = (wx1 - wx0 + 1) * pxPerTile
        val h = (wy1 - wy0 + 1) * pxPerTile
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        fun px(lon: Double) = (WebMercator.lonToX(lon, z) - wx0) * pxPerTile
        fun py(lat: Double) = (WebMercator.latToY(lat, z) - wy0) * pxPerTile
        g.color = Color(0xC8DCEB)
        g.fillRect(0, 0, w, h)
        val land = Path2D.Double(Path2D.WIND_EVEN_ODD)
        for (c in Countries.all) for (r in c.rings) {
            r.forEachIndexed { i, p -> if (i == 0) land.moveTo(px(p.lon), py(p.lat)) else land.lineTo(px(p.lon), py(p.lat)) }
            land.closePath()
        }
        g.color = Color(0xF2EBDA)
        g.fill(land)
        g.color = Color(255, 140, 0, 128)
        set.forEachRow { y, a, b ->
            if (y in wy0..wy1) {
                val lo = max(a, wx0)
                val hi = min(b, wx1)
                if (lo <= hi) g.fillRect((lo - wx0) * pxPerTile, (y - wy0) * pxPerTile, (hi - lo + 1) * pxPerTile, pxPerTile)
            }
        }
        g.color = Color(0x8A8A8A)
        g.stroke = BasicStroke(if (pxPerTile >= 8) 1.2f else 0.6f)
        for (c in Countries.all) for (r in c.rings) {
            val p = Path2D.Double()
            r.forEachIndexed { i, q -> if (i == 0) p.moveTo(px(q.lon), py(q.lat)) else p.lineTo(px(q.lon), py(q.lat)) }
            g.draw(p)
        }
        if (pxPerTile >= 8) { // the tile grid, where a tile is big enough to see
            g.color = Color(0, 0, 0, 40)
            g.stroke = BasicStroke(0.5f)
            for (x in 0..(wx1 - wx0 + 1)) g.drawLine(x * pxPerTile, 0, x * pxPerTile, h)
            for (y in 0..(wy1 - wy0 + 1)) g.drawLine(0, y * pxPerTile, w, y * pxPerTile)
        }
        if (outline.isNotEmpty()) { // T447: a region's drawn outline over its mask
            g.color = Color(0x7A1FA2)
            g.stroke = BasicStroke(2f)
            for (r in outline) {
                val p = Path2D.Double()
                r.forEachIndexed { i, q -> if (i == 0) p.moveTo(px(q.lon), py(q.lat)) else p.lineTo(px(q.lon), py(q.lat)) }
                g.draw(p)
            }
        }
        g.font = RenderFonts.regular(max(11.0, min(16.0, w / 80.0)))
        g.stroke = BasicStroke(2f)
        for (m in markers) {
            val x0 = px(m.bbox[0])
            val x1 = px(m.bbox[2])
            val y0 = py(m.bbox[3])
            val y1 = py(m.bbox[1])
            g.color = if (m.ok) Color(0x1B7F2A) else Color(0xD01010)
            val rx = min(x0, x1) - 2
            val ry = y0 - 2
            g.drawRect(rx.toInt(), ry.toInt(), (max(x1 - x0, 1.0) + 4).toInt(), (y1 - y0 + 4).toInt())
            g.drawString(m.name, (max(x0, x1) + 6).toFloat(), (y0 + 4).toFloat())
        }
        g.color = Color.BLACK
        g.font = RenderFonts.bold(14.0)
        g.drawString(title, 8f, 20f)
        g.dispose()
        out.absoluteFile.parentFile.mkdirs()
        ImageIO.write(img, "png", out)
    }
}
