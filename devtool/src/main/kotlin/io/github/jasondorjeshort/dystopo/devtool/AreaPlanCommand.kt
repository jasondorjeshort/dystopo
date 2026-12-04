package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.CellLedgerFormat
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.PolygonRings
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import io.github.jasondorjeshort.dystopo.server.reportJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * T140 (ADR 0041): plans an area of interest without the network: a polygon from `--ring` (repeat it for holes and
 * further parts, even-odd) or the area within `--radius` of `--around` (the one-point corridor up to 20 km, a 48-vertex
 * polygon circle beyond), and prints, per zoom range, the tile counts and estimated bytes of the manifest the server's
 * `POST /area` makes (DEM tiles from z6, vector tiles to z14, one tile of margin), with the outer rings' boxes' upper bound.
 * T152: every range is planned at any size (the tile sets are rows): the estimate (tiles times `AreaManifest.estimate`,
 * `estimated` true), the rows a download walks, and `pastHeapLimit` when the tiles pass what the phone's tile cache index
 * holds comfortably on a 576 MB heap (`AreaLimit`; said, never a refusal).
 * T157: a range may cap the DEM below its top (`8-14/13`: elevation to z13, vector to z14), and the default ranges are the
 * three details (`8-13`, `8-14/13`, `8-15`: less, medium, full; `detail` names each, with the area's `id` and
 * `manifestVersion` at that range).
 * T443: `--area <name>` plans a named area of `areas.json` (its box drawn as a polygon, the kind cells serve; a box area
 * itself is a region pack, ADR 0060); `--cells` adds a `cells` block for the last range: the area's tiles as ADR 0060's
 * cells ([Cells]), per route and zoom the cells, whole cells, tiles and bytes per cell, the bytes measured from the tile
 * cache where it holds the tile (`live/<version>` for the DEM, `openfreemap/<build>` for vector) and estimated where not,
 * the journal's size for one record per cell, and `withinSizes` (proposal 0060's "what would change": false when a whole
 * DEM cell passes 8 MB or a typical whole vector cell is under 50 kB, [sizeFailures]).
 *
 * ```
 * devtool area-plan --around 46.786,-121.735 --radius 5km
 * devtool area-plan --ring "46.77,-121.76;46.77,-121.71;46.80,-121.71;46.80,-121.76" --ranges 8-13,8-15
 * devtool area-plan --area rainier --cells
 * ```
 */
class AreaPlanCommand : CliktCommand(name = "area-plan") {
    override fun help(context: Context) =
        "Plan a drawn area (--ring) or the area around a point (--around, --radius): tile counts and bytes per zoom range, as JSON."

    private val rings by option("--ring", help = "a ring as lat,lon;lat,lon;lat,lon (repeat for holes and further parts)").multiple()
    private val around by option("--around", help = "lat,lon of the centre of a disc")
    private val radius by option("--radius", help = "the disc's radius: metres, or with km or mi (5km, 3mi)")
    private val buffer by option("--buffer", help = "a polygon's buffer in metres").double().default(0.0)
    private val ranges by option("--ranges", help = "zoom ranges to plan, min-max[/demMax],... (8-14/13: elevation to z13, vector to z14)").default("8-13,8-14/13,8-15")
    private val demMinZoom by option("--dem-min-zoom", help = "the lowest DEM zoom (contours sample coarser zooms than they show)").int().default(LiveTiles.LIVE_MIN_ZOOM)
    private val margin by option("--margin", help = "tiles of margin at every zoom").int().default(1)
    private val name by option("--name", help = "the area's name")
    private val areaName by option("--area", help = "a named area from areas.json (its box planned as a drawn polygon)")
    private val cells by option("--cells", help = "add the last range's cells (ADR 0060): cells, tiles and bytes per cell per route and zoom, measured from the tile cache where it has the tiles, and withinSizes").flag()
    private val cacheDir by option("--cache", help = "the tile cache to measure cell bytes from (default \$DYSTOPO_CACHE, else cache/)")
    private val sourceKey by option("--source-key", help = "the source key the cells and the journal's records carry").default("10.0.2.2_8765")

    override fun run() {
        val zoomRanges = ranges.split(',').filter { it.isNotBlank() }.map { parseRange(it) }
        if (zoomRanges.isEmpty()) throw UsageError("--ranges needs at least one min-max")
        val base = try {
            shape(zoomRanges.first().first)
        } catch (e: IllegalArgumentException) {
            throw UsageError(e.message ?: "bad area")
        }
        val heap = Runtime.getRuntime().maxMemory()
        val plans = zoomRanges.map { (zs, demCap) ->
            val area = try {
                base.withZooms(zs.first, zs.last, demCap) // T157: the cap dropped when at or past the top
            } catch (e: IllegalArgumentException) {
                throw UsageError(e.message ?: "bad range")
            }
            val dem = minOf(demMinZoom, area.demTop)..minOf(area.demTop, LiveTiles.LIVE_MAX_ZOOM)
            val osm = area.osmZooms(LiveTiles.OSM_MAX_ZOOM)
            val bound = AreaLimit.upperBound(area, dem, osm, margin)
            val row = linkedMapOf<String, Any?>(
                "zooms" to listOf(zs.first, zs.last), "demMaxZoom" to area.demMaxZoom, "detail" to AreaDetail.of(area)?.key, // T157
                "id" to area.id, "manifestVersion" to area.manifestVersion,
                "demZooms" to listOf(dem.first, dem.last), "osmZooms" to osm?.let { listOf(it.first, it.last) },
            )
            row["upperBound"] = bound
            val t0 = System.nanoTime()
            val items = AreaManifest.tileItems(area, dem, osm, margin)
            val bytes = items.sumOf { it.bytes }
            val tiles = items.sumOf { it.count.toLong() }
            row["fillMs"] = (System.nanoTime() - t0) / 1_000_000
            row["tiles"] = tiles
            row["rows"] = items.sumOf { i -> i.tiles.values.sumOf { it.rowCount } }
            row["bytes"] = bytes
            row["estimated"] = true
            row["mb"] = Math.round(bytes / 1e5) / 10.0
            row["mib"] = Math.round(bytes / 104_857.6) / 10.0
            row["gib"] = Math.round(bytes / 107_374_182.4) / 10.0
            row["pastHeapLimit"] = AreaLimit.pastHeap(tiles, AreaLimit.maxTiles(PHONE_HEAP))
            row["perRoute"] = items.associate { it.route to linkedMapOf("tiles" to it.count, "bytes" to it.bytes, "perZoom" to it.tiles.toSortedMap().mapKeys { (z, _) -> z.toString() }.mapValues { (_, s) -> s.size }) }
            row
        }
        val s = base.shape
        val report = linkedMapOf(
            "area" to linkedMapOf(
                "kind" to base.kind, "shape" to if (s is AreaShape.Corridor && s.points.size == 1) "disc" else base.kind, "id" to base.id,
                "manifestVersion" to base.manifestVersion, "bounds" to base.bounds.toList(),
                "rings" to (s as? AreaShape.Polygon)?.rings?.size, "vertices" to (s as? AreaShape.Polygon)?.rings?.sumOf { it.size },
                "areaKm2" to (s as? AreaShape.Polygon)?.let { Math.round(PolygonRings.areaM2(it.rings) / 1e4) / 100.0 },
                "radiusM" to (s as? AreaShape.Corridor)?.bufferM, "json" to base.json(),
            ),
            "plans" to plans,
            "cells" to if (cells) {
                val (zs, demCap) = zoomRanges.last()
                val area = base.withZooms(zs.first, zs.last, demCap)
                cellsReport(area, minOf(demMinZoom, area.demTop)..minOf(area.demTop, LiveTiles.LIVE_MAX_ZOOM), area.osmZooms(LiveTiles.OSM_MAX_ZOOM))
            } else null,
            "estimate" to "bytes per tile as AreaManifest.estimate (DEM 160 kB; vector by zoom); mb is 10^6 bytes, mib 2^20",
            // T152: the phone's tile cache index (the one per-tile structure left); said in `pastHeapLimit`, never a refusal.
            "heapLimit" to linkedMapOf(
                "what" to "tiles the phone's tile cache index holds in a quarter of its heap at ${AreaLimit.BYTES_PER_TILE} B a tile; a plan past it proceeds",
                "maxTilesAt576MbHeap" to AreaLimit.maxTiles(PHONE_HEAP), "maxTilesAt256MbHeap" to AreaLimit.maxTiles(256L shl 20), "thisJvmHeapMb" to heap / 1_048_576,
            ),
        )
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    private fun shape(zs: IntRange): AreaOfInterest {
        if (listOf(rings.isNotEmpty(), around != null, areaName != null).count { it } > 1) throw UsageError("use one of --ring, --around and --area")
        areaName?.let { n ->
            val areas = Areas.load()
            val a = areas[n] ?: throw UsageError(Areas.unknownAreaMessage(n, areas))
            val (w, s, e, nn) = a.bbox
            if (w > e) throw UsageError("area '$n' crosses the antimeridian; area-plan plans one polygon")
            return AreaOfInterest.fromQuery(mapOf("ring" to "$s,$w;$s,$e;$nn,$e;$nn,$w", "bufferM" to buffer.toString(), "minZoom" to zs.first.toString(), "maxZoom" to zs.last.toString(), "name" to (name ?: n)))
        }
        if (around != null) {
            val c = around!!.split(',').map { it.trim().toDoubleOrNull() }
            if (c.size != 2 || c.any { it == null }) throw UsageError("--around must be lat,lon")
            val r = radius ?: throw UsageError("--around needs --radius")
            return AreaOfInterest.around(AreaPoint(c[0]!!, c[1]!!), radiusM(r), zs.first, zs.last, name)
        }
        if (rings.isEmpty()) throw UsageError("give --ring lat,lon;lat,lon;lat,lon (repeatable), --around lat,lon --radius 5km or --area <name>")
        return AreaOfInterest.fromQuery(buildMap {
            put("ring", rings.joinToString("|"))
            put("bufferM", buffer.toString())
            put("minZoom", zs.first.toString())
            put("maxZoom", zs.last.toString())
            name?.let { put("name", it) }
        })
    }

    /**
     * T443: the `cells` block for [area] with DEM tiles at [dem] and vector tiles at [osm] (see the class comment). A tile
     * the cache holds counts its file's bytes (vector as the phone stores it, gunzipped); one it lacks counts
     * `AreaManifest.estimate`. A cell's whole size is the mean of its measured tiles times its tiles on a side squared.
     */
    private fun cellsReport(area: AreaOfInterest, dem: IntRange, osm: IntRange?): Map<String, Any?> {
        val t0 = System.nanoTime()
        val root = File(cacheDir ?: System.getenv("DYSTOPO_CACHE") ?: "cache")
        val osmBuild = runCatching {
            val tiles = MiniJson.parseObject(File(root, "openfreemap/planet.json").readText())["tiles"] as List<*>
            tiles.first().toString().substringBeforeLast("/{z}").substringAfterLast('/')
        }.getOrNull()
        // Route to (the folder under the cache, null when unknown; the tiles' extension).
        val dirs: Map<String, Pair<String?, String>> = mapOf(
            AreaManifest.ROUTE_DEM to ("live/${LiveTiles.CACHE_VERSION}" to "png"),
            AreaManifest.ROUTE_OSM to (osmBuild?.let { "openfreemap/$it" } to "pbf"),
        )
        val items = AreaManifest.tileItems(area, dem, osm, margin)
        val set = Cells.ofItems(sourceKey, items)
        val versions = mapOf(AreaManifest.ROUTE_DEM to LiveTiles.CACHE_VERSION, AreaManifest.ROUTE_OSM to (osmBuild ?: ""))
        val now = System.currentTimeMillis()
        val zooms = sortedMapOf<String, java.util.TreeMap<Int, ZoomCells>>()
        var ledgerBytes = CellLedgerFormat.HEADER_BYTES.toLong()
        var recordMax = 0
        set.forEach { c ->
            val k = c.key
            val (dir, ext) = dirs[k.route] ?: (null to "")
            val zc = zooms.getOrPut(k.route) { java.util.TreeMap() }.getOrPut(k.z) { ZoomCells(k.side) }
            var bytes = 0L
            var measured = 0
            var measuredBytes = 0L
            c.forEachTile { x, y ->
                val f = dir?.let { File(root, "$it/${k.z}/$x/$y.$ext") }
                val len = if (f != null && f.isFile) f.length() else -1L
                if (len >= 0) { measured++; measuredBytes += len; bytes += len } else bytes += AreaManifest.estimate(k.route, k.z)
            }
            zc.add(c.tiles, c.whole, bytes, measured, measuredBytes)
            val rb = CellLedgerFormat.recordBytes(CellRecord(k, versions[k.route].orEmpty(), now))
            ledgerBytes += rb
            recordMax = maxOf(recordMax, rb)
        }
        val perRoute = zooms.mapValues { (_, byZoom) ->
            val all = byZoom.values
            val cellsN = all.sumOf { it.cells }
            val bytes = all.sumOf { it.bytes }
            linkedMapOf(
                "cells" to cellsN, "wholeCells" to all.sumOf { it.whole }, "tiles" to all.sumOf { it.tiles }, "measuredTiles" to all.sumOf { it.measured },
                "bytes" to bytes, "bytesPerCell" to if (cellsN > 0) bytes / cellsN else 0L,
                "perZoom" to byZoom.mapKeys { it.key.toString() }.mapValues { it.value.json() },
            )
        }
        val failures = sizeFailures(zooms)
        return linkedMapOf(
            "zooms" to listOf(area.minZoom, area.maxZoom), "demZooms" to listOf(dem.first, dem.last), "osmZooms" to osm?.let { listOf(it.first, it.last) },
            "sourceKey" to sourceKey,
            "key" to "(source, route, z, x >> k, y >> k): k ${Cells.DEM_SHIFT} for dem (4 by 4, a 16-bit mask), ${Cells.VECTOR_SHIFT} for other routes (8 by 8, 64-bit), 0 below z${Cells.MIN_CELL_ZOOM}",
            "order" to "zoom ascending, then route, then source, then cell rows top to bottom, each left to right",
            "measuredFrom" to dirs.mapValues { it.value.first }, // relative to the tile cache
            "cells" to set.size, "tiles" to set.tileCount,
            "perRoute" to perRoute,
            "ledger" to linkedMapOf("records" to set.size, "bytes" to ledgerBytes, "recordBytesMean" to if (set.size > 0) (ledgerBytes - CellLedgerFormat.HEADER_BYTES) / set.size else 0, "recordBytesMax" to recordMax),
            "withinSizes" to failures.isEmpty(), "sizeFailures" to failures,
            "sizeRule" to "false when a whole DEM cell (mean measured tile bytes x 16) passes ${DEM_CELL_MAX / 1_000_000} MB at any zoom from z${Cells.MIN_CELL_ZOOM}, or a typical whole vector cell (the zoom's mean, x 64) is under ${VECTOR_CELL_MIN / 1000} kB; MB and kB are 10^6 and 10^3 bytes",
            "ms" to (System.nanoTime() - t0) / 1_000_000,
        )
    }

    /** T443: one route and zoom's cells as [cellsReport] counts them. */
    class ZoomCells(val side: Int) {
        var cells = 0; var whole = 0; var tiles = 0L; var measured = 0L; var bytes = 0L; var maxCellBytes = 0L
        var measuredBytes = 0L; var wholeCellSum = 0.0; var wholeCellN = 0; var maxWholeCell = 0L

        fun add(cellTiles: Int, isWhole: Boolean, cellBytes: Long, cellMeasured: Int, cellMeasuredBytes: Long) {
            cells++; if (isWhole) whole++; tiles += cellTiles; measured += cellMeasured; bytes += cellBytes; measuredBytes += cellMeasuredBytes
            maxCellBytes = maxOf(maxCellBytes, cellBytes)
            if (cellMeasured > 0) {
                val w = cellMeasuredBytes.toDouble() / cellMeasured * side * side
                wholeCellSum += w; wholeCellN++; maxWholeCell = maxOf(maxWholeCell, Math.round(w))
            }
        }

        /** The mean whole cell over the cells with a measured tile; null when none was measured. */
        val wholeCellBytes: Long? get() = if (wholeCellN > 0) Math.round(wholeCellSum / wholeCellN) else null

        fun json() = linkedMapOf(
            "side" to side, "cells" to cells, "wholeCells" to whole, "tiles" to tiles, "measuredTiles" to measured,
            "bytes" to bytes, "bytesPerCell" to if (cells > 0) bytes / cells else 0L, "maxCellBytes" to maxCellBytes,
            "meanTileBytes" to if (measured > 0) measuredBytes / measured else null,
            "wholeCellBytes" to wholeCellBytes, "maxWholeCellBytes" to if (wholeCellN > 0) maxWholeCell else null,
        )
    }

    companion object {
        /** T443: proposal 0060's limits: a DEM cell past this, or a typical vector cell under [VECTOR_CELL_MIN], calls for other sizes. */
        const val DEM_CELL_MAX = 8_000_000L
        const val VECTOR_CELL_MIN = 50_000L

        /**
         * T443: the reasons the cell sizes fail proposal 0060's "what would change" line, empty when they hold. Judged from
         * z10 (below, a tile is its own cell) on whole cells extrapolated from measured tiles (an edge cell's few tiles say
         * nothing of the size): the DEM by its largest whole cell, vector by each zoom's mean (the proposal's "typical
         * ground"). A zoom with no tile measured is not judged. The one function to change if the coordinator rules
         * another reading.
         */
        fun sizeFailures(zooms: Map<String, Map<Int, ZoomCells>>): List<String> {
            val out = ArrayList<String>()
            for ((route, byZoom) in zooms) for ((z, zc) in byZoom) {
                if (z < Cells.MIN_CELL_ZOOM || zc.wholeCellN == 0) continue
                if (route == AreaManifest.ROUTE_DEM) {
                    if (zc.maxWholeCell > DEM_CELL_MAX) out += "dem z$z: a whole cell of ${zc.maxWholeCell} bytes passes $DEM_CELL_MAX"
                } else {
                    val w = zc.wholeCellBytes!!
                    if (w < VECTOR_CELL_MIN) out += "$route z$z: a typical whole cell of $w bytes is under $VECTOR_CELL_MIN"
                }
            }
            return out
        }

        /** T157: `min-max` or `min-max/demMax` as the zooms and the DEM cap (null for none). */
        fun parseRange(r: String): Pair<IntRange, Int?> {
            val parts = r.trim().split('/')
            val p = parts[0].split('-').map { it.trim().toIntOrNull() }
            val cap = parts.getOrNull(1)?.trim()?.toIntOrNull()
            if (parts.size > 2 || p.size != 2 || p.any { it == null } || p[0]!! > p[1]!! || (parts.size == 2 && cap == null)) {
                throw UsageError("--ranges must be min-max[/demMax],... (got '$r')")
            }
            return p[0]!!..p[1]!! to cap
        }

        /** T152: the emulator's and a typical phone's large heap (`largeHeap`), for `pastHeapLimit`. */
        const val PHONE_HEAP = 576L shl 20

        /** "5km", "3mi", "800m" or "5000" (metres). */
        fun radiusM(s: String): Double {
            val t = s.trim().lowercase()
            val (num, unit) = when {
                t.endsWith("km") -> t.dropLast(2) to 1000.0
                t.endsWith("mi") -> t.dropLast(2) to 1609.344
                t.endsWith("m") -> t.dropLast(1) to 1.0
                else -> t to 1.0
            }
            return (num.trim().toDoubleOrNull() ?: throw UsageError("--radius must be a distance like 5km, 3mi or 5000 (got '$s')")) * unit
        }
    }
}
