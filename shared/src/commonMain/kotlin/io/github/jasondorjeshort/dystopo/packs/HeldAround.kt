package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.max
import kotlin.math.min

/**
 * T475: whether the phone already holds every cell a "Download around <place>" would fetch, so the search box offers it only
 * where it would add something (`app/search/SearchOverlay.kt`, the offer under a chosen result).
 *
 * The cells are the around area's own tiles ([TileCover.of], no margin: what a held area counts as its own) at the deepest zoom
 * of the detail asked ([HeldHere.zoomOf]); each is asked of [HeldHere.held] over its part inside the area's box, so a cell is
 * held exactly when T343's rule (the status chip's, the map's "Download this area" button's and the Download card's) says
 * the phone holds it at the detail or finer: an offline map (a pack) or a downloaded area, one that is off holding nothing.
 * Held but old still counts as held (stale cells are T443c's). The download brings map tiles only, so routing is not asked.
 * Pure, tested (`HeldAroundTest`).
 */
object HeldAround {
    /** The answer: [held] when every one of [cells] (at [zoom], for [detail]) is held at the detail; [heldCells] how many are. */
    class Result(val detail: String, val zoom: Int, val cells: Int, val heldCells: Int) {
        val held: Boolean get() = cells > 0 && heldCells == cells

        fun json(): Map<String, Any?> = linkedMapOf("held" to held, "detail" to detail, "zoom" to zoom, "cells" to cells, "heldCells" to heldCells)
    }

    /** Degrees a cell's box is drawn in by, so [HeldHere.held] cuts it into that one cell (its edges are the next cell's). */
    private const val INSET = 1e-9

    /** Whether [holdings] hold every cell of [area] at [detail] (`full`, `medium`, `less`). */
    fun held(area: AreaOfInterest, detail: String, holdings: List<HeldHere.Holding>): Result {
        val z = HeldHere.zoomOf(detail)
        val box = area.bounds
        val ask = HeldHere.Ask(detail, routing = false)
        val near = holdings.filter { !it.off && it.bounds.minLon < box.maxLon && box.minLon < it.bounds.maxLon && it.bounds.minLat < box.maxLat && box.minLat < it.bounds.maxLat }
        var cells = 0
        var held = 0
        TileCover.of(area, z).forEachRow { y, x0, x1 ->
            val north = min(WebMercator.yToLat(y.toDouble(), z), box.maxLat) - INSET
            val south = max(WebMercator.yToLat((y + 1).toDouble(), z), box.minLat) + INSET
            for (x in x0..x1) {
                val west = max(WebMercator.xToLon(x.toDouble(), z), box.minLon) + INSET
                val east = min(WebMercator.xToLon((x + 1).toDouble(), z), box.maxLon) - INSET
                if (east <= west || north <= south) continue // a cell of the cover just outside the box (a buffer's rounding)
                cells++
                if (near.isNotEmpty() && HeldHere.held(PackBounds(west, south, east, north), ask, near).verdict == HeldHere.Verdict.ALL) held++
            }
        }
        return Result(detail, z, cells, held)
    }
}
