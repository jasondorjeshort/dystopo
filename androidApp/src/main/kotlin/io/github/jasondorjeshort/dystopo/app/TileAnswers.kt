package io.github.jasondorjeshort.dystopo.app

/**
 * T565b, T602, T568: how one tile the map asks for is answered: 304 where the copy the map has a tag of still answers it, else as it is
 * made, noted for the redraws ([ServedTiles]) with what it was made from. [look] says what elevation a contour or shade tile is made
 * over, and what decides the ticks of a vector tile that has cliffs (null: none); [copies] and [tag] name the tile's copies with it.
 * It is looked at once for a tile, and again after the making only where something the phone holds changed meanwhile ([generation]).
 */
class TileAnswers(
    private val served: ServedTiles,
    private val generation: () -> Long,
    private val downloading: () -> Boolean,
    private val look: (ServedTiles.Tile) -> PickedElevation?,
    private val copies: (ServedTiles.Tile, PickedElevation?) -> List<ServedTiles.Copy>,
    private val tag: (ServedTiles.Tile, PickedElevation?) -> String?,
    private val lookAgain: () -> Unit,
) {
    /** A tile being answered on this thread: the elevation it was asked over ([from]) and what the making found. */
    class Asked(val tile: ServedTiles.Tile, val from: PickedElevation?) {
        var pick: PickedTile? = null

        /** What the cliffs' ticks were turned by. */
        var cliffs: PickedElevation? = from

        /** It went the online path, which asks for the elevation it needs itself. */
        var online = false
    }

    private val asking = ThreadLocal<Asked?>()

    /** Tile z/x/y of [kind] if that is what is answered on this thread. */
    fun asked(kind: String, z: Int, x: Int, y: Int): Asked? = asking.get()?.takeIf { it.tile == ServedTiles.Tile(kind, z, x, y) }

    /** Tile z/x/y of [kind] as [make] answers it, or 304 where [has] (the map's `If-None-Match`) names the copy that still answers it. */
    fun answer(kind: String, z: Int, x: Int, y: Int, has: String?, make: () -> TileResult): TileResult {
        val t = ServedTiles.Tile(kind, z, x, y)
        val gen = generation()
        val over = look(t)
        if (has != null && has == tag(t, over)) {
            served.note(t, copies(t, over))
            served.same()
            return TileResult(304, "text/plain", ByteArray(0), more = mapOf("ETag" to has))
        }
        val before = if (downloading()) tag(t, over) else null
        val a = Asked(t, over)
        val was = copies(t, over)
        asking.set(a)
        val r = try { make() } finally { asking.remove() }
        val still = generation() == gen
        val pick = a.pick
        val then = when {
            kind == "osm" -> a.cliffs // with what the ticks were turned by: a later look finds what came since
            pick?.found == true -> over
            pick?.after != null -> pick.after
            still -> over
            else -> look(t)
        }
        if (r.status == 200 || r.status == 404) {
            val now = copies(t, then)
            val fetched = a.online && !r.partial
            val sure = when {
                pick?.sure == true -> now // looked at after the making, and found to be what it was made from
                // T568: lines and shade that did not fetch their elevation themselves are made from what was held as they were asked for,
                // and what landed under them meanwhile, where nothing was or another copy, is not in them.
                (kind == "contours" || kind == "shade") && (pick != null || !fetched) -> was
                // A copy that took another's place while the tile was made may not be in it, nor an area's that came where none was; a browsed one there the tile fetched itself.
                else -> ServedTiles.sure(was, now)
            }
            // T602: lines and shade made on the online path ask the network themselves for the elevation they read ([ServedTiles.note]).
            served.note(t, sure, fetched)
            if (sure != now || !still) lookAgain() // a look at the view may have come between, and found no note
        }
        val etag = before?.takeIf { r.status == 200 && r.widerZoom == null && it == tag(t, then) } // the same copy before and after the bytes were read
            // T568: MapLibre keeps the tag it has beside the bytes of an answer that brings none, and that tag's copy may come back.
            ?: ServedTiles.NO_TAG.takeIf { has != null && (r.status == 200 || r.status == 404) } ?: return r
        return TileResult(r.status, r.contentType, r.body, r.widerZoom, mapOf("ETag" to etag), r.partial)
    }
}
