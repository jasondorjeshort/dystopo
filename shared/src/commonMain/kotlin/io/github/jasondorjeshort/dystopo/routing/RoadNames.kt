package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.mvt.Value
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * T476: what a road is called where the map's label layer names it: its [name], its number ([ref], written as a sign
 * reads: "I 90", "US 12"), or both. [label] is what directions say: the name, else the number.
 */
data class RoadName(val name: String?, val ref: String?) {
    val label: String? get() = name ?: ref
}

/**
 * T476: a road's name at a point of a route, looking along [bearingDeg] (degrees clockwise from north) on a way of
 * class [wayClass] (null: any); null where the map names no such line there. [Directions.of] asks it for every way
 * at a junction the graph leaves unnamed.
 */
fun interface RoadNameLookup {
    fun at(lat: Double, lon: Double, bearingDeg: Double, wayClass: WayClass?): RoadName?
}

/** T476: the bytes of vector tile ([z], [x], [y]) (unpacked MVT), or null where none is held. */
fun interface RoadNameTiles {
    fun tile(z: Int, x: Int, y: Int): ByteArray?
}

/**
 * T476 (way b of the idea "directions without road names", 2026-12-10): road names for turn directions from the held
 * vector tiles. OpenMapTiles archives (OpenFreeMap: the phone's areas and its tile cache) keep names and numbers in the
 * `transportation_name` layer, not on the `transportation` lines the routing graph is built from ([WayAttrs.of]), so a
 * graph built from them has no names and every step read "the road". This reads the label layer at the step instead.
 *
 * - **The line**: the nearest `transportation_name` line within [toleranceM] of a probe point [PROBE_M] along the way
 *   (so the road that starts at a junction wins over the one that ends there), whose direction agrees with the way's
 *   within [MAX_ANGLE_DEG] either way round, in the way's group (paths, tracks or roads, [group]).
 * - **The tile**: the deepest zoom from [maxZoom] down to [minZoom] whose tile at the point is held; a held tile
 *   answers for its point, named or not, so the coarse middle of a long drive, where only low zooms are held, reads the
 *   motorway and trunk numbers those zooms carry. The tolerance doubles with each zoom below [maxZoom] (the lines are
 *   simplified there).
 * - **Bounded**: at most [maxReads] tile reads (held or not) per instance, one instance per route; a tile is read and
 *   decoded once, cut to the one layer ([LayerFilter]) first. Past the bound a lookup answers from the tiles already read.
 * - **The number** as signs read it ([refOf]): OpenMapTiles' bare numbers get their network's prefix ("I", "US"); a ref
 *   that already has letters ("SR 410", "A 40", "D 1506") is kept as it is.
 *
 * Pure: tiles come in as a function; the phone passes its packs, areas and tile cache, devtool the pack.
 */
class RoadNames(
    private val tiles: RoadNameTiles,
    val maxZoom: Int = 14,
    val minZoom: Int = MIN_ZOOM,
    val maxReads: Int = MAX_READS,
    val toleranceM: Double = TOLERANCE_M,
) : RoadNameLookup {
    /** Tile reads so far (held or not), at most [maxReads]. */
    var reads = 0
        private set

    /** Tiles read that held data. */
    var held = 0
        private set

    /** Lookups asked, and those answered with a name or number. */
    var lookups = 0
        private set
    var named = 0
        private set

    /** Lookups that met the read bound with no tile read for their point. */
    var overBudget = 0
        private set

    private val cache = HashMap<Long, Lines?>()

    override fun at(lat: Double, lon: Double, bearingDeg: Double, wayClass: WayClass?): RoadName? {
        lookups++
        val rad = bearingDeg * PI / 180.0
        val dLat = PROBE_M * cos(rad) / M_PER_DEG
        val dLon = PROBE_M * sin(rad) / (M_PER_DEG * cos(lat * PI / 180.0).coerceAtLeast(0.01))
        val pLat = lat + dLat
        val pLon = lon + dLon
        for (z in maxZoom downTo minZoom) {
            val x = floor(WebMercator.lonToX(pLon, z)).toInt()
            val y = floor(WebMercator.latToY(pLat, z)).toInt()
            val id = TileIds.fromZxy(z, x, y)
            val lines = if (cache.containsKey(id)) cache[id] else {
                if (reads >= maxReads) { overBudget++; return null }
                reads++
                read(z, x, y).also { cache[id] = it; if (it != null) held++ }
            } ?: continue
            val tol = toleranceM * (1 shl (maxZoom - z).coerceIn(0, 10))
            return lines.nearest(pLat, pLon, bearingDeg, wayClass, tol)?.also { named++ }
        }
        return null
    }

    /** The counters as JSON (devtool's `directions.names`). */
    fun json(): Map<String, Any?> = linkedMapOf("lookups" to lookups, "named" to named, "tileReads" to reads, "tilesHeld" to held, "overBudget" to overBudget, "maxReads" to maxReads)

    private fun read(z: Int, x: Int, y: Int): Lines? {
        val bytes = try { tiles.tile(z, x, y) } catch (e: Exception) { null } ?: return null
        if (bytes.isEmpty()) return null
        return try {
            Lines.of(MvtDecoder.decode(LayerFilter.filter(bytes, setOf(LAYER))).layer(LAYER), z, x, y)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** One tile's named lines: each segment in world units of its zoom (tile x and y as fractions), with its name. */
    internal class Lines(private val z: Int, private val segs: DoubleArray, private val names: List<RoadName>, private val groups: IntArray, private val nameOf: IntArray) {
        fun nearest(lat: Double, lon: Double, bearingDeg: Double, wayClass: WayClass?, tolM: Double): RoadName? {
            val px = WebMercator.lonToX(lon, z)
            val py = WebMercator.latToY(lat, z)
            val mPerUnit = WebMercator.EARTH_CIRCUMFERENCE_M * cos(lat * PI / 180.0) / (1L shl z).toDouble()
            val g = wayClass?.let { group(it) }
            var best = -1
            var bestD = tolM
            for (s in 0 until segs.size / 4) {
                val n = nameOf[s]
                if (g != null && groups[n] != g) continue
                val ax = segs[4 * s]; val ay = segs[4 * s + 1]; val bx = segs[4 * s + 2]; val by = segs[4 * s + 3]
                val dx = bx - ax; val dy = by - ay
                val len2 = dx * dx + dy * dy
                if (len2 == 0.0) continue
                val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
                val ex = ax + t * dx - px; val ey = ay + t * dy - py
                val d = sqrt(ex * ex + ey * ey) * mPerUnit
                if (d > bestD) continue
                val segBearing = atan2(dx, -dy) * 180.0 / PI // y grows south
                val off = abs(Directions.norm(segBearing - bearingDeg))
                if (minOf(off, 180.0 - off) > MAX_ANGLE_DEG) continue
                best = n
                bestD = d
            }
            return if (best < 0) null else names[best]
        }

        companion object {
            fun of(layer: io.github.jasondorjeshort.dystopo.mvt.Layer?, z: Int, x: Int, y: Int): Lines {
                val segs = ArrayList<Double>()
                val names = ArrayList<RoadName>()
                val groups = ArrayList<Int>()
                val nameOf = ArrayList<Int>()
                val index = HashMap<Pair<RoadName, Int>, Int>()
                if (layer != null) {
                    val ext = layer.extent.toDouble()
                    for (f in layer.features) {
                        val geom = f.geometry as? Geometry.Lines ?: continue
                        val rn = nameOf(f.properties) ?: continue
                        val cls = classOf(f.properties)
                        val grp = cls?.let { group(it) } ?: ROADS
                        val k = index.getOrPut(rn to grp) { names += rn; groups += grp; names.size - 1 }
                        for (line in geom.lines) for (i in 1 until line.size) {
                            segs += x + line[i - 1].x / ext; segs += y + line[i - 1].y / ext
                            segs += x + line[i].x / ext; segs += y + line[i].y / ext
                            nameOf += k
                        }
                    }
                }
                return Lines(z, segs.toDoubleArray(), names, groups.toIntArray(), nameOf.toIntArray())
            }
        }
    }

    companion object {
        /** The label layer of the OpenMapTiles schema. */
        const val LAYER = "transportation_name"

        /** Tile reads per route ([maxReads]): a long drive's junctions fall in a few dozen z14 tiles, its middle in a few low-zoom ones. */
        const val MAX_READS = 400

        /** The lowest zoom read: OpenMapTiles carries motorway and trunk numbers from about z6. */
        const val MIN_ZOOM = 6

        /** How far (m) the named line may be from the probe at [maxZoom]. */
        const val TOLERANCE_M = 20.0

        /** How far along the way (m) the probe stands from the junction. */
        const val PROBE_M = 12.0

        /** How far (degrees) the named line's direction may be from the way's, either way round. */
        const val MAX_ANGLE_DEG = 30.0

        private const val M_PER_DEG = 111_195.0

        private const val PATHS = 0
        private const val TRACKS = 1
        private const val ROADS = 2

        /** Paths and steps, tracks, or roads (service and up): a name is only taken from a line of the way's own group. */
        fun group(c: WayClass): Int = when {
            c.code >= WayClass.SERVICE.code -> ROADS
            c == WayClass.TRACK -> TRACKS
            else -> PATHS
        }

        private fun s(props: Map<String, Value>, k: String) = (props[k] as? Value.StringValue)?.value?.trim()?.ifEmpty { null }

        /** The class of a label line: its `class` (a `_link` suffix dropped) and `subclass`, as [WayClass.classify] reads them. */
        fun classOf(props: Map<String, Value>): WayClass? = WayClass.classify(s(props, "class")?.removeSuffix("_link"), s(props, "subclass"))

        /** The name and number of a label line, or null when it has neither. */
        fun nameOf(props: Map<String, Value>): RoadName? {
            val name = s(props, "name")
            val ref = s(props, "ref")?.substringBefore(';')?.trim()?.ifEmpty { null }?.let { refOf(it, s(props, "network")) }
            if (name == null && ref == null) return null
            return RoadName(name, ref)
        }

        /**
         * A number as its sign reads it: OpenMapTiles' bare US numbers get their network's prefix ("90" on `us-interstate`
         * is "I 90", on `us-highway` "US 12"); a ref with letters is kept ("SR 410", "A 40"); a bare number elsewhere is
         * "Route 7".
         */
        fun refOf(ref: String, network: String?): String {
            if (ref.any { it.isLetter() }) return ref
            return when (network) {
                "us-interstate" -> "I $ref"
                "us-highway" -> "US $ref"
                "us-state" -> "SR $ref"
                "ca-transcanada" -> "Highway $ref"
                else -> "Route $ref"
            }
        }
    }
}
