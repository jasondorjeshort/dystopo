package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.mvt.LineLabels
import java.util.zip.CRC32

/**
 * T565b: which copy answered each tile the map drew lately, so that a copy that comes to the phone (a download running, an
 * update) redraws the tiles it changes and no others.
 *
 * MapLibre asks for a tile once and keeps it. [stale] finds the tiles in view whose copy is another now, and the caller makes
 * their source again at the same address: MapLibre then draws what it stored of each tile at once, asks with the tag it got
 * ([TileService.answer]), and draws again only the tiles that are not answered 304. (An answer's `max-age` does nothing: MapLibre
 * 11.13 did not ask again when it had passed, seen on the emulator.) While a download runs over the view this is done at most
 * every [REDRAW_MS]. Pure, thread-safe, tested (`ServedTilesTest`).
 */
class ServedTiles(private val keep: Int = 400) {
    data class Tile(val kind: String, val z: Int, val x: Int, val y: Int)
    private class Answer(val copy: String?)

    private val answers = object : LinkedHashMap<Tile, Answer>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Tile, Answer>?) = size > keep
    }

    /** Tiles answered 304, and tiles [stale] found, since the start (`GET /holdings` `picks`). */
    var unchanged = 0L
        private set
    var redrawn = 0L
        private set

    /** [tile] was answered from [copy] (null: from no copy that holds it, so cut from a wider one or not on the phone). */
    @Synchronized
    fun note(tile: Tile, copy: String?) {
        answers[tile] = Answer(copy)
    }

    @Synchronized
    fun same() {
        unchanged++
    }

    /** The tiles [inView] that [copyOf] answers from another copy now; each is told once. */
    fun stale(inView: (Tile) -> Boolean, copyOf: (Tile) -> String?): List<Tile> {
        val asked = synchronized(this) { answers.map { it.key to it.value } }
        val found = asked.filter { (t, a) -> inView(t) && copyOf(t).let { it != null && it != a.copy } }.map { it.first }
        synchronized(this) {
            for (t in found) answers.remove(t)
            redrawn += found.size
        }
        return found
    }

    @Synchronized
    fun json(): Map<String, Any?> = linkedMapOf("kept" to answers.size, "unchanged" to unchanged, "redrawn" to redrawn)

    companion object {
        /** The least time between two redraws while a download runs over the view. */
        const val REDRAW_MS = 8_000L

        /** The `ETag` of a tile answered from [copy] whose stored tiles have [sizes]; T600: at a map's edge both copies' names and sizes, each apart. */
        fun tag(copy: String, sizes: List<Long>): String = "\"%08x\"".format(CRC32().apply { update("$copy ${sizes.joinToString(" ")}".toByteArray()) }.value)

        /** T600: a tile's answer as MapLibre is given it: a vector tile's lake names on lines as points (T601), any other as it is. */
        fun body(kind: String, status: Int, bytes: ByteArray): ByteArray = if (kind == "osm" && status == 200) LineLabels.asPoints(bytes) else bytes
    }
}
