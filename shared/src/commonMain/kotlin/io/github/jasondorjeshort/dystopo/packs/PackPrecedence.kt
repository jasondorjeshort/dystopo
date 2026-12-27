package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.attribution.PackAttribution
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.nav.Sun

/** The schema of a vector pack, as its metadata states it. */
enum class VectorProfile(val label: String) {
    /** tilebuild's outdoors profile: wilderness, cliff ticks, climbing routes, huts. */
    OUTDOORS("outdoors"),

    /** Plain OpenMapTiles schema (tilebuild default, or a server build from OpenFreeMap tiles). */
    OPENMAPTILES("openmaptiles"),

    /** Metadata says nothing we recognise (and DEM archives, which have no profile). */
    UNKNOWN("unknown"),
}

/** Which tiles an archive answers. */
enum class PackRoleZooms {
    /** Terrarium DEM: from its lowest zoom down, deeper tiles synthesized from ancestors. */
    DEM,

    /** Vector tiles: only the zooms the archive has (MapLibre overzooms past the source's max). */
    VECTOR,

    /** Contour tiles (512 px, so one level above the DEM tiles they sample): from min zoom - 1 down. */
    CONTOUR,
}

/** One opened archive's coverage: its zooms, its box and what its metadata says of its tiles. */
data class PackCoverage(
    val pack: String,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: PackBounds,
    val profile: VectorProfile = VectorProfile.UNKNOWN,
    /** The archive stores whole upstream tiles even at its edges (built from OpenFreeMap), so an edge tile is complete. */
    val wholeTiles: Boolean = false,
    /** T569: a vector archive that has the peak layer ([PackPrecedence.hasPeaks]). */
    val peaks: Boolean = true,
)

/**
 * Which tiles a pack answers and which of them it holds whole (T41). T565b (ADR 0089 item 5): which of several packs answers is
 * no longer decided here but by the pick over the tiles each holds ([Holdings.ranked]).
 */
object PackPrecedence {
    /** Bounds are stored in 1e-7 degrees; a tile edge this close counts as inside. */
    const val EDGE_EPS_DEG = 1e-6

    /** The vector profile a pack's metadata declares (`dystopo:profile`, else `dystopo:schema`, else provenance). */
    fun vectorProfile(metadata: Map<String, Any?>): VectorProfile {
        when ((metadata["dystopo:profile"] as? String)?.trim()?.lowercase()) {
            "outdoors" -> return VectorProfile.OUTDOORS
            "openmaptiles" -> return VectorProfile.OPENMAPTILES
        }
        val schema = (metadata["dystopo:schema"] as? String)?.trim()?.lowercase().orEmpty()
        if (schema.startsWith("dystopo outdoors")) return VectorProfile.OUTDOORS
        if (schema.startsWith("openmaptiles")) return VectorProfile.OPENMAPTILES
        val ids = PackAttribution.registryIds(metadata)
        if ("openfreemap" in ids || "openmaptiles" in ids) return VectorProfile.OPENMAPTILES
        return VectorProfile.UNKNOWN
    }

    /** Whether the archive keeps whole upstream tiles at its edges (an OpenFreeMap build). */
    fun wholeTiles(metadata: Map<String, Any?>): Boolean = "openfreemap" in PackAttribution.registryIds(metadata)

    /**
     * T569: whether a vector archive has the `mountain_peak` layer, so that a tile of it without peaks says there are none.
     * Its `vector_layers` say so; an archive without that list has the layer when its profile is one we know. A map of another
     * schema (an import checks the tile type alone) has none, and nor has a built map of ground without a single peak: the
     * list names only the layers with something in them.
     */
    fun hasPeaks(metadata: Map<String, Any?>): Boolean {
        val layers = (metadata["vector_layers"] as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.get("id") as? String }.orEmpty()
        return if (layers.isEmpty()) vectorProfile(metadata) != VectorProfile.UNKNOWN else "mountain_peak" in layers
    }

    /**
     * T602: whether an elevation map holds its edge tiles whole, so that nothing is missing in them that a source could add. An
     * elevation tile cannot say it itself: Terrarium has no value for "no data", and a cell without any is written as 0 m, like the
     * sea. The file says it (`wholeTiles`), true only where no cell was left without data. Our own writers' files from before that key are
     * known by `noDataMeters` beside the source `best` ([PHONE_SOURCE]: a phone's own), which they rendered whole; how many cells had no
     * data they do not say, but `best` has none only where no source of ours has ground. Any other file (one made elsewhere, one from a single survey) may be cut at its box.
     */
    fun wholeElevation(metadata: Map<String, Any?>): Boolean =
        metadata["wholeTiles"] as? Boolean ?: (metadata["noDataMeters"] is Number && metadata["source"] in OUR_SOURCES)

    /** T602: `source` in the metadata of an elevation map a phone rendered for itself. */
    const val PHONE_SOURCE = "best (built on the phone)"
    private val OUR_SOURCES = listOf("best", PHONE_SOURCE)

    /** T602: tile z/x/y crosses the edge of [box]. */
    fun atEdge(box: PackBounds, z: Int, x: Int, y: Int): Boolean = !contains(PackCoverage("", 0, z, box), z, x, y, PackRoleZooms.DEM)

    private val DATE = Regex("(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d):(\\d\\d)Z")
    private val STAMP = Regex("(\\d{4})(\\d\\d)(\\d\\d)_(\\d\\d)(\\d\\d)(\\d\\d)(?:_.*)?")

    /** When a pack's map data was current (epoch ms), as its metadata says; null when it does not. */
    fun dataMs(metadata: Map<String, Any?>): Long? = (metadata["planetiler:osm:osmosisreplicationtime"] as? String)?.let { ms(DATE.matchEntire(it)) }

    /** T565b: the date in a source's version name (`20261220_080001_pt`, epoch ms); null for a name without one. */
    fun versionMs(name: String): Long? = ms(STAMP.matchEntire(name))

    private fun ms(m: MatchResult?): Long? {
        val t = m?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
        if (t[0] < 1970 || t[1] !in 1..12 || t[2] !in 1..31) return null
        return (((Sun.epochDay(t[0], t[1], t[2]) * 24 + t[3]) * 60 + t[4]) * 60 + t[5]) * 1000
    }

    private fun zoomOk(c: PackCoverage, z: Int, role: PackRoleZooms) = when (role) {
        PackRoleZooms.DEM -> z >= c.minZoom
        PackRoleZooms.VECTOR -> z in c.minZoom..c.maxZoom
        PackRoleZooms.CONTOUR -> z >= c.minZoom - 1
    }

    /** West, south, east, north of tile z/x/y in degrees. */
    fun tileBounds(z: Int, x: Int, y: Int): PackBounds = PackBounds(
        WebMercator.xToLon(x.toDouble(), z), WebMercator.yToLat(y + 1.0, z),
        WebMercator.xToLon(x + 1.0, z), WebMercator.yToLat(y.toDouble(), z),
    )

    fun overlaps(c: PackCoverage, z: Int, x: Int, y: Int, role: PackRoleZooms): Boolean {
        if (!zoomOk(c, z, role)) return false
        val t = tileBounds(z, x, y)
        val b = c.bounds
        return t.maxLon > b.minLon && t.minLon < b.maxLon && t.maxLat > b.minLat && t.minLat < b.maxLat
    }

    /**
     * The archive's copy of the tile is complete: the tile lies inside its box (or it keeps whole tiles and overlaps; T572d: elevation
     * ones too, [wholeElevation]). The lines and shades made over a map's elevation ([PackRoleZooms.CONTOUR]) end at its box all the same.
     */
    fun contains(c: PackCoverage, z: Int, x: Int, y: Int, role: PackRoleZooms): Boolean {
        if (!overlaps(c, z, x, y, role)) return false
        if (c.wholeTiles && role != PackRoleZooms.CONTOUR) return true
        val t = tileBounds(z, x, y)
        val b = c.bounds
        val e = EDGE_EPS_DEG
        return t.minLon >= b.minLon - e && t.maxLon <= b.maxLon + e && t.minLat >= b.minLat - e && t.maxLat <= b.maxLat + e
    }
}
