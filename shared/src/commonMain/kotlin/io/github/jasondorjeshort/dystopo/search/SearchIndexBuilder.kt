package io.github.jasondorjeshort.dystopo.search

import io.github.jasondorjeshort.dystopo.mvt.Feature
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.LineLabels
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.mvt.TilePoint
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesHeader
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesReader
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Counters from one index build, for reports. */
data class SearchBuildStats(
    val zooms: List<Int>,
    val tiles: Int,
    val tileErrors: Int,
    val features: Int,
    val occurrences: Int,
    val entries: Int,
    val tokens: Int,
)

/**
 * Builds a [SearchIndex] from a vector PMTiles pack (Dystopo outdoors or OpenMapTiles schema; see
 * [PlaceClassifier]) by decoding every tile at the archive's max zoom (capped at 14), which holds every
 * named feature, and at two and four zooms lower, which only say which places the map already shows
 * when zoomed out (a ranking signal: [SearchEntry.minZoom]); those add 1/4 + 1/16 to the tile count.
 *
 * The same place appears in many tiles (tile buffers repeat points; a river or trail is cut into one
 * piece per tile), so occurrences with the same folded name and kind are merged by single-linkage
 * clustering: points within [POINT_MERGE_KM], line and polygon pieces within 2.5 max-zoom tile widths
 * of each other; a cluster only the lower zooms have joins the nearest max-zoom one ([LOW_ZOOM_ATTACH_KM]). Each cluster becomes one entry placed at its max-zoom occurrence nearest the cluster's centre.
 * Lines are placed at their middle vertex, polygons (OpenMapTiles parks) at the centre of the exterior's
 * bounding box. T580: a lake's name line of the public tiles ([LineLabels.LAYER]) is a point: the one place every tile
 * that carries a piece of it agrees on ([LineLabels.point]), taken from the tile that holds it. Where that tile is not read (the
 * edge of what is held, a neighbouring shard's), or the line is too long for a tile to see its end, a tile that is read lists the
 * lake at the point of its line nearest to its own middle; what was seen of one line touches, and is one place.
 *
 * Rivers and streams with one name merge as one family (the stronger kind wins), and a point mapped
 * twice as different kinds within [SAME_PLACE_KM] (a summit that is also a viewpoint) keeps the
 * higher-ranked one.
 *
 * Rank (0..255) = kind weight + for point kinds 5 per zoom the place shows below max zoom (up to 20) +
 * for peaks and volcanoes 1 per 250 m of elevation (up to 20).
 *
 * T377: the tiles come from a [TileSetSource]: a pack's archive ([PmtilesTileSource], the constructor that takes a reader)
 * or an area kept as tiles in the online cache ([TileListSource]).
 */
class SearchIndexBuilder(
    private val source: TileSetSource,
    private val fileName: String,
    /** Called after each tile: (done, total). */
    private val progress: (Int, Int) -> Unit = { _, _ -> },
) {
    /** A pack's vector archive (throws IllegalArgumentException for a raster one). */
    constructor(reader: PmtilesReader, fileName: String, progress: (Int, Int) -> Unit = { _, _ -> }) : this(PmtilesTileSource(reader), fileName, progress)

    private class Occurrence(
        val name: String, val alt: String?, val kind: PlaceKind,
        val lon: Double, val lat: Double, val zoom: Int, val ele: Int?,
        /** From a line or polygon: one feature cut into a piece per tile, merged over tile distances. */
        val spread: Boolean,
        /** From a tile that says what is there ([TileSetSource.leaf]). */
        val leaf: Boolean,
        /** T580: what the tile sees of a lake's name line; null for all else. */
        val seen: EntryBox? = null,
        /** T580: such a line whose label another tile holds: a place of its own only where no such tile is read. */
        val elsewhere: Boolean = false,
    ) {
        val box: EntryBox get() = seen ?: EntryBox(lon, lat, lon, lat)
    }

    var stats: SearchBuildStats? = null
        private set

    fun build(builtAtMs: Long = 0L): SearchIndex {
        val zooms = source.scanZooms // T405: a set may scan fewer zooms than zoomsFor gives
        require(zooms.isNotEmpty()) { "no zoom to scan (zooms ${source.minZoom} to ${source.maxZoom})" }
        val ids = zooms.flatMap { z -> source.tileIds(z) }
        val read = ids.toHashSet()
        val occurrences = ArrayList<Occurrence>()
        var features = 0
        var errors = 0
        ids.forEachIndexed { i, id ->
            val t = TileIds.toZxy(id)
            try {
                val bytes = source.tile(t.z, t.x, t.y)
                if (bytes != null) {
                    val leaf = source.leaf(t.z, t.x, t.y)
                    val tile = MvtDecoder.decode(LayerFilter.filter(bytes, PlaceClassifier.LAYERS))
                    for (layer in tile.layers) {
                        if (layer.name !in PlaceClassifier.LAYERS) continue
                        for (f in layer.features) {
                            features++
                            occurrences += occurrencesOf(layer.name, f, t.z, t.x, t.y, layer.extent, leaf, read)
                        }
                    }
                }
            } catch (e: IllegalArgumentException) {
                errors++ // one bad tile must not sink the index
            }
            progress(i + 1, ids.size)
        }
        val maxZ = zooms.last()
        val entries = merge(occurrences, maxZ, source.midLat)
        val index = SearchIndex.of(entries, SearchSource(fileName, source.fingerprint, zooms, builtAtMs))
        stats = SearchBuildStats(zooms, ids.size, errors, features, occurrences.size, entries.size, index.tokenCount)
        return index
    }

    private fun occurrencesOf(layer: String, f: Feature, z: Int, x: Int, y: Int, extent: Int, leaf: Boolean, read: Set<Long>): List<Occurrence> {
        val props = f.properties
        val names = (PlaceClassifier.nameKeys(layer) ?: NAME_KEYS).mapNotNull { (props[it] as? Value.StringValue)?.value?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
        // Outdoors packs: the hiking routes a trail piece belongs to ("Wonderland Trail;...") are places of their own.
        val routes = if (layer == "transportation") {
            (props["route_name"] as? Value.StringValue)?.value?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        } else emptyList()
        if (names.isEmpty() && routes.isEmpty()) return emptyList()
        val cls = (props["class"] as? Value.StringValue)?.value
        val sub = (props["subclass"] as? Value.StringValue)?.value
        val kind = PlaceClassifier.classify(layer, cls, sub) ?: return emptyList()
        val label = (f.geometry as? Geometry.Lines)?.takeIf { layer == LineLabels.LAYER } // T580: every tile agrees on its point
        val point = label != null || f.geometry is Geometry.Points
        val at = if (label != null) LineLabels.point(label, extent) else anchor(f.geometry)
        val elsewhere = label != null && (at == null || !LineLabels.inTile(at, extent))
        if (elsewhere && leaf && at != null && holder(at, z, x, y, extent).let { it in read && TileIds.toZxy(it).let { t -> source.leaf(t.z, t.x, t.y) } }) return emptyList()
        val p = (if (elsewhere) nearest(label!!, extent) else at) ?: return emptyList()
        // Points in the tile buffer belong to the neighbouring tile, which has them too.
        if (label == null && point && !LineLabels.inTile(p, extent)) return emptyList()
        val n = (1 shl z).toDouble()
        fun lonOf(px: Double) = (x + px / extent) / n * 360.0 - 180.0
        fun latOf(py: Double) = atan(sinh(PI * (1 - 2 * ((y + py / extent) / n)))) * 180.0 / PI
        val lon = lonOf(p.x.toDouble())
        val lat = latOf(p.y.toDouble())
        val seen = label?.lines?.flatten()?.let { l -> EntryBox(lonOf(l.minOf { it.x }.toDouble()), latOf(l.maxOf { it.y }.toDouble()), lonOf(l.maxOf { it.x }.toDouble()), latOf(l.minOf { it.y }.toDouble())) }
        val ele = props["ele"]?.asDouble()?.roundToInt()
        val out = ArrayList<Occurrence>(1 + routes.size)
        if (names.isNotEmpty()) out += Occurrence(names[0].take(MAX_NAME), names.getOrNull(1)?.take(MAX_NAME), kind, lon, lat, z, ele, !point, leaf, seen, elsewhere)
        for (r in routes) if (r !in names) out += Occurrence(r.take(MAX_NAME), null, PlaceKind.ROUTE, lon, lat, z, null, !point, leaf)
        return out
    }

    private fun merge(occurrences: List<Occurrence>, maxZ: Int, midLat: Double): List<SearchEntry> {
        // Rivers and streams are one family, and so are trails and the hiking routes that share their name (SearchIndex.family).
        val groups = occurrences.groupBy { TextFold.normalized(it.name) + "\u0000" + SearchIndex.family(it.kind) }
        val merged = ArrayList<SearchEntry>()
        for ((_, group) in groups) {
            // T580: over the tiles of the shallowest part that has the name: a z13 part's pieces are twice a z14 one's
            val deep = group.filter { it.leaf }.minOfOrNull { it.zoom } ?: maxZ
            val limit = if (group.any { it.spread }) spreadLinkKm(deep, midLat) else POINT_MERGE_KM
            for (cluster in attachLowZoom(attachSeen(clusters(group.filter { !it.elsewhere }, limit), group.filter { it.elsewhere && it.leaf }, group.filter { !it.leaf && it.seen != null }))) merged += entry(cluster, maxZ)
        }
        // One place mapped twice as different point kinds (a summit that is also a viewpoint) keeps the stronger kind.
        merged.sortByDescending { it.rank }
        val out = ArrayList<SearchEntry>(merged.size)
        val kept = HashMap<String, MutableList<SearchEntry>>()
        for (e in merged) {
            if (!e.kind.line) {
                val same = kept.getOrPut(TextFold.normalized(e.name)) { ArrayList(1) }
                if (same.any { SearchIndex.distanceKm(it.lat, it.lon, e.lat, e.lon) <= SAME_PLACE_KM }) continue
                same += e
            }
            out += e
        }
        // Stable order: most important first, so a truncated listing still shows the big names.
        out.sortWith(compareByDescending<SearchEntry> { it.rank }.thenBy { it.name }.thenBy { it.lat })
        return out
    }

    /**
     * T580: the lakes [seen] from tiles that do not hold their label: those parts that touch are one line, and one that touches a
     * place of the name that is known ([clusters], from a leaf) is that place. A tile that is no leaf sees more of a line: such a
     * view ([links]) joins what it touches and is no place itself.
     */
    private fun attachSeen(clusters: List<List<Occurrence>>, seen: List<Occurrence>, links: List<Occurrence>): List<List<Occurrence>> {
        if (seen.isEmpty()) return clusters
        fun touch(a: List<Occurrence>, b: List<Occurrence>) = a.any { o -> b.any { it.box.gapKm(o.box) <= 0.0 } }
        val lines = ArrayList<List<Occurrence>>()
        for (o in seen + links) {
            val same = lines.filter { touch(it, listOf(o)) }
            lines.removeAll(same)
            lines += same.flatten() + o
        }
        val out = clusters.map { it.toMutableList() }.toMutableList()
        for (l in lines) {
            val own = l.filter { it.leaf }
            if (own.isNotEmpty()) (out.firstOrNull { c -> c.any { it.leaf } && touch(c, l) } ?: ArrayList<Occurrence>().also { out += it }) += own
        }
        return out
    }

    /**
     * A cluster seen only at the lower scanned zooms, next to one that the max zoom has, is the same
     * place drawn generalised (a polygon piece's centre moves with the tiling): it only contributes its
     * zoom. Far from any max-zoom cluster it stays a place of its own (packs whose top zoom misses an area).
     */
    private fun attachLowZoom(clusters: List<List<Occurrence>>): List<List<Occurrence>> {
        if (clusters.size == 1) return clusters
        val (top, low) = clusters.partition { c -> c.any { it.leaf } }
        if (top.isEmpty() || low.isEmpty()) return clusters
        val out = top.map { it.toMutableList() }
        val alone = ArrayList<List<Occurrence>>()
        for (c in low) {
            val o = c.first()
            val (best, d) = out.map { t -> t to t.minOf { SearchIndex.distanceKm(o.lat, o.lon, it.lat, it.lon) } }.minBy { it.second }
            if (d <= LOW_ZOOM_ATTACH_KM) best += c else alone += c
        }
        return out + alone
    }

    /** Single-linkage clusters of [group] with link distance [limitKm] (union-find over a coarse grid). */
    private fun clusters(group: List<Occurrence>, limitKm: Double): List<List<Occurrence>> {
        if (group.size == 1) return listOf(group)
        val parent = IntArray(group.size) { it }
        fun find(i: Int): Int {
            var r = i
            while (parent[r] != r) r = parent[r]
            var j = i
            while (parent[j] != r) { val n = parent[j]; parent[j] = r; j = n }
            return r
        }
        val cellDeg = limitKm / 111.0
        val grid = HashMap<Long, MutableList<Int>>()
        fun cell(cx: Long, cy: Long) = (cx shl 32) xor (cy and 0xFFFFFFFFL)
        group.forEachIndexed { i, o ->
            val cx = kotlin.math.floor(o.lon * cos(o.lat * PI / 180) / cellDeg).toLong()
            val cy = kotlin.math.floor(o.lat / cellDeg).toLong()
            for (dx in -1L..1L) for (dy in -1L..1L) {
                grid[cell(cx + dx, cy + dy)]?.forEach { j ->
                    val p = group[j]
                    if (SearchIndex.distanceKm(o.lat, o.lon, p.lat, p.lon) <= limitKm) parent[find(i)] = find(j)
                }
            }
            grid.getOrPut(cell(cx, cy)) { ArrayList(2) } += i
        }
        return group.indices.groupBy { find(it) }.values.map { idx -> idx.map { group[it] } }
    }

    private fun entry(cluster: List<Occurrence>, maxZ: Int): SearchEntry {
        val leaves = cluster.filter { it.leaf }
        val top = leaves.filter { !it.elsewhere }.ifEmpty { leaves }.ifEmpty { cluster }
        val deep = if (top[0].leaf) top.maxOf { it.zoom } else maxZ
        val cLat = top.sumOf { it.lat } / top.size
        val cLon = top.sumOf { it.lon } / top.size
        val rep = top.minBy { SearchIndex.distanceKm(cLat, cLon, it.lat, it.lon) }
        // The strongest kind among the pieces (a waterway that is a river somewhere is a river).
        val kind = cluster.maxBy { it.kind.weight }.kind
        val minZoom = cluster.minOf { it.zoom }
        val ele = cluster.mapNotNull { it.ele }.maxOrNull()
        val alt = cluster.firstNotNullOfOrNull { it.alt }?.takeIf { TextFold.normalized(it) != TextFold.normalized(rep.name) }
        // Lines (rivers, roads) show at low zooms because of their length, not their importance.
        val zoomBonus = if (kind.line) 0 else min(20, 5 * (deep - minZoom))
        val eleBonus = if ((kind == PlaceKind.PEAK || kind == PlaceKind.VOLCANO) && ele != null) (ele / 250).coerceIn(0, 20) else 0
        val rank = (kind.weight + zoomBonus + eleBonus).coerceIn(0, 255)
        // T460: a line's or a polygon's pieces keep their box, so a search across shards lists a line two shards cut once.
        val parts = leaves.ifEmpty { cluster }.map { it.box }
        val box = if (cluster.any { it.spread || it.seen != null }) EntryBox(parts.minOf { it.minLon }, parts.minOf { it.minLat }, parts.maxOf { it.maxLon }, parts.maxOf { it.maxLat }) else null
        return SearchEntry(rep.name, alt, kind, rep.lon, rep.lat, rank, minZoom, ele, box)
    }

    companion object {
        /** Name attributes in order of preference; the first is the display name, the next one found the alternate. */
        val NAME_KEYS = listOf("name", "name_en", "name:en", "name:latin", "name_int")
        const val POINT_MERGE_KM = 1.0
        const val SPREAD_MIN_MERGE_KM = 1.0
        /** How far a low-zoom-only cluster may be from a max-zoom one of the same name to count as the same place. */
        const val LOW_ZOOM_ATTACH_KM = 30.0
        /** Same name, different point kinds, this close: one place. */
        const val SAME_PLACE_KM = 0.5
        const val MAX_NAME = 120

        /** The link distance of line and polygon pieces: 2.5 widths of a tile at [maxZ] at [lat], at least [SPREAD_MIN_MERGE_KM]. */
        fun spreadLinkKm(maxZ: Int, lat: Double): Double = max(SPREAD_MIN_MERGE_KM, 2.5 * 40075.0 * cos(lat * PI / 180) / (1 shl maxZ))

        /** Max zoom scanned (z14 holds every feature in both schemas), plus two and four zooms lower for prominence. */
        fun zoomsFor(h: PmtilesHeader): List<Int> = zoomsFor(h.minZoom, h.maxZoom)

        /** T377: the same for any tile set from [minZoom] to [maxZoom] (an area at less detail, to z13, scans 9, 11 and 13). */
        fun zoomsFor(minZoom: Int, maxZoom: Int): List<Int> {
            val hi = min(maxZoom, 14)
            return listOf(hi - 4, hi - 2, hi).filter { it >= minZoom && it >= 0 }.distinct()
        }

        /** Identifies the archive's content: the index is rebuilt when this changes. */
        fun fingerprint(h: PmtilesHeader): String =
            "v1:${h.tileDataLength}:${h.addressedTiles}:${h.tileContents}:${h.rootDirectoryOffset}:${h.metadataLength}:${h.minZoom}-${h.maxZoom}"

        private fun sinh(x: Double) = (exp(x) - exp(-x)) / 2

        /** The tile of zoom [z] that [p], seen from tile [x]/[y], lies in. */
        private fun holder(p: TilePoint, z: Int, x: Int, y: Int, extent: Int): Long {
            val n = 1 shl z
            return TileIds.fromZxy(z, (x + p.x.floorDiv(extent)).mod(n), (y + p.y.floorDiv(extent)).coerceIn(0, n - 1))
        }

        /** The point of [lines] nearest to the middle of the tile. */
        private fun nearest(lines: Geometry.Lines, extent: Int): TilePoint? {
            val m = extent / 2.0
            var best: TilePoint? = null
            var least = Double.MAX_VALUE
            for (l in lines.lines) for (i in l.indices) {
                val a = l[maxOf(0, i - 1)]
                val b = l[i]
                val dx = (b.x - a.x).toDouble()
                val dy = (b.y - a.y).toDouble()
                val t = if (dx == 0.0 && dy == 0.0) 0.0 else (((m - a.x) * dx + (m - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
                val x = a.x + dx * t
                val y = a.y + dy * t
                val d = (x - m) * (x - m) + (y - m) * (y - m)
                if (d < least) { least = d; best = TilePoint(x.roundToInt(), y.roundToInt()) }
            }
            return best
        }

        /** The point a feature is found at: the point itself, a line's middle vertex, a polygon's box centre. */
        private fun anchor(g: Geometry): TilePoint? = when (g) {
            is Geometry.Points -> g.points.firstOrNull()
            is Geometry.Lines -> g.lines.maxByOrNull { it.size }?.let { it[it.size / 2] }
            is Geometry.Polygons -> g.polygons.maxByOrNull { it.exterior.size }?.exterior?.let { ring ->
                TilePoint((ring.minOf { it.x } + ring.maxOf { it.x }) / 2, (ring.minOf { it.y } + ring.maxOf { it.y }) / 2)
            }
            is Geometry.Unknown -> null
        }
    }
}
