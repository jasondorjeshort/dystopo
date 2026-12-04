package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.split
import io.github.jasondorjeshort.dystopo.devtool.footprints.CountingHttp
import io.github.jasondorjeshort.dystopo.devtool.footprints.FootprintRaster
import io.github.jasondorjeshort.dystopo.devtool.footprints.FootprintReader
import io.github.jasondorjeshort.dystopo.devtool.footprints.FootprintReaders
import io.github.jasondorjeshort.dystopo.devtool.footprints.MaskPng
import io.github.jasondorjeshort.dystopo.devtool.footprints.NaturalEarthAdmin1
import io.github.jasondorjeshort.dystopo.devtool.footprints.PolygonsTruth
import io.github.jasondorjeshort.dystopo.devtool.footprints.RegionMasks
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.devtool.footprints.Snapshot
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.server.Caches
import io.github.jasondorjeshort.dystopo.server.reportJson
import io.github.jasondorjeshort.dystopo.sources.Footprint
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.time.Instant

/**
 * T446 (ADR 0079 item 8): the elevation footprints, z10 masks of where a source has data, built from each provider's
 * catalogue ([FootprintReaders]) and shipped in `shared/src/commonMain/resources/footprints/<id>.txt` ([Footprint]'s
 * text form).
 *
 * - `--check` (the default) is offline: it rebuilds each mask from the catalogue snapshot in the cache
 *   (`<cache>/footprints/<id>/`, [Snapshot]) and compares it with the shipped file byte for byte, which checks the rows,
 *   the header and the format at once; with the budget (60 kB a source, 400 kB together, uncompressed) reported beside.
 *   `upToDate` is true only when every mask matched (a missing snapshot or file is not up to date; per source
 *   `noSnapshot` true says the cache has no snapshot, as in a fresh clone, rather than a stale mask).
 * - `--write` rebuilds the shipped files from the snapshots, offline.
 * - `--refresh` is the one mode that reads a provider: one catalogue read per source (the reader's `fetch`, one request
 *   at a time with the devtool's User-Agent), kept as the new snapshot, then as `--write`. Its report counts requests
 *   and bytes per host.
 *
 * Every mode reports per source the tiles, rows ([io.github.jasondorjeshort.dystopo.areas.TileSet.rowCount]), bands,
 * bytes, the overstatement in km ([FootprintRaster.overstatement]) and the edge areas of the reader, each inside or
 * outside as expected; `--png` draws each mask over the country outlines to `out/footprints/<id>.png` and a close view
 * around each edge area that must be inside (`<id>-<area>.png`).
 *
 * T447: `--regions` builds the named regions instead (`shared/.../boundaries/Regions.kt`, [RegionMasks]) from Natural
 * Earth's admin 1 in the cache (no request), with `--check` (the default) or `--write`; `--png` draws the measured states'
 * masks and outlines at both zooms to `out/footprints/regions/`. [runRegions] says what it reports.
 */
class FootprintsCommand : CliktCommand(name = "footprints") {
    override fun help(context: Context) =
        "Build, check or refresh the elevation footprints (z10 masks of where each source has data). --check (default) " +
            "and --write are offline and read the catalogue snapshot in the cache; --refresh reads each provider's catalogue once."

    private val check by option("--check", help = "rebuild from the snapshots and compare with the shipped files (offline; the default)").flag()
    private val write by option("--write", help = "rebuild the shipped files from the snapshots (offline)").flag()
    private val refresh by option("--refresh", help = "read each provider's catalogue once, keep it as the snapshot, then write").flag()
    private val only by option("--source", help = "mask ids to work on, comma-separated (default: every reader)").split(",")
    private val png by option("--png", help = "draw each mask over the country outlines to out/footprints/").flag()
    private val resources by option("--resources", help = "the shipped masks' folder").default(RESOURCES)
    private val outDir by option("--out", help = "where --png writes").default("out/footprints")
    private val regions by option("--regions", help = "build the named regions (states and provinces) from Natural Earth admin 1 in the cache instead").flag()
    private val naturalEarth by option("--natural-earth", help = "with --regions: natural_earth_vector.sqlite.zip (default: the cache's planetiler folder)")
    private val regionsFile by option("--regions-file", help = "with --regions: the shipped file").default(REGIONS_RESOURCE)

    override fun run() {
        if (listOf(check, write, refresh).count { it } > 1) throw UsageError("choose one of --check, --write, --refresh")
        val mode = when { refresh -> "refresh"; write -> "write"; else -> "check" }
        if (regions) {
            if (refresh) throw UsageError("--regions reads the cache only: use --check or --write")
            return runRegions(mode)
        }
        val readers = only?.map { id -> FootprintReaders.byId(id.trim()) ?: throw UsageError("no reader '$id'; known: ${FootprintReaders.all.joinToString { it.id }}") }
            ?: FootprintReaders.all
        val http = if (refresh) CountingHttp(HttpRangeReader.USER_AGENT) else null
        val areas = Areas.load().filterValues { !it.local }
        val report = linkedMapOf<String, Any?>("mode" to mode)
        val rows = ArrayList<Map<String, Any?>>()
        var allUpToDate = true
        var totalBytes = 0L
        val t0 = System.nanoTime()
        for (r in readers) {
            val row = linkedMapOf<String, Any?>("id" to r.id, "catalogue" to r.catalogue)
            try {
                if (http != null) {
                    val from = http.log.size
                    val responses = r.fetch(http)
                    Snapshot.write(Caches.root, r.id, responses, Instant.now())
                    val mine = http.log.subList(from, http.log.size)
                    row["requests"] = mine.size
                    row["bytesRead"] = mine.sumOf { (it["bytes"] as Int).toLong() }
                }
                val snap = Snapshot.read(Caches.root, r.id)
                val file = File(resources, "${r.id}.txt")
                val shipped = file.takeIf { it.isFile }?.readText()
                row["noSnapshot"] = snap == null
                if (snap == null) {
                    row["snapshot"] = "missing: run footprints --refresh"
                    allUpToDate = false
                    shipped?.let { describe(row, Footprint.parse(it), it, null, r, areas) }
                } else {
                    row["snapshot"] = linkedMapOf("fetchedAt" to snap.fetchedAt, "parts" to snap.files.size, "bytes" to snap.bytes)
                    val built = r.build(snap.parts(), Footprint.Z)
                    val text = Footprint.encode(r.id, snap.built, r.catalogue, built.tiles)
                    row["counts"] = built.counts
                    if (mode != "check") {
                        file.absoluteFile.parentFile.mkdirs()
                        file.writeText(text)
                    }
                    val now = if (mode == "check") shipped else text
                    val same = now == text
                    row["upToDate"] = same
                    if (!same) {
                        allUpToDate = false
                        row["differs"] = if (now == null) "no shipped file ${file.path}" else diff(Footprint.parse(now), Footprint.parse(text))
                    }
                    describe(row, Footprint.parse(text), text, built.truth, r, areas)
                }
                totalBytes += (row["bytes"] as? Int ?: 0)
            } catch (e: Exception) {
                row["error"] = "${e::class.simpleName}: ${e.message}"
                allUpToDate = false
            }
            rows += row
        }
        report["upToDate"] = allUpToDate
        report["withinBudget"] = rows.all { it["withinBudget"] == true } && totalBytes <= TOTAL_BUDGET
        report["budget"] = linkedMapOf("perSourceBytes" to SOURCE_BUDGET, "totalBytes" to TOTAL_BUDGET, "usedBytes" to totalBytes)
        report["registry"] = registryLinks()
        report["sources"] = rows
        if (http != null) {
            report["network"] = linkedMapOf(
                "requests" to http.log.size, "bytes" to http.log.sumOf { (it["bytes"] as Int).toLong() },
                "byHost" to http.log.groupBy { it["host"] as String }.mapValues { (_, l) ->
                    linkedMapOf("requests" to l.size, "bytes" to l.sumOf { (it["bytes"] as Int).toLong() })
                },
                "log" to http.log,
            )
        }
        report["ms"] = (System.nanoTime() - t0) / 1_000_000
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
        if (rows.any { it["error"] != null }) throw ProgramResult(1)
    }

    /** The mask's figures, its edge areas and (with --png) its pictures, into [row]. */
    private fun describe(row: MutableMap<String, Any?>, f: Footprint, text: String, truth: io.github.jasondorjeshort.dystopo.devtool.footprints.Truth?, r: FootprintReader, areas: Map<String, NamedArea>) {
        val bytes = text.toByteArray().size
        row["built"] = f.built
        row["z"] = f.z
        row["tiles"] = f.tiles.size
        row["rows"] = f.tiles.rowCount
        row["bands"] = text.lineSequence().count { it.isNotEmpty() && !it.startsWith("#") }
        row["bytes"] = bytes
        row["withinBudget"] = bytes <= SOURCE_BUDGET
        if (truth != null) {
            val o = FootprintRaster.overstatement(f.tiles, truth)
            row["overstatementKm"] = Math.round(o.maxKm * 10) / 10.0
            row["tilesOutside"] = o.tilesOutside
        }
        val markers = ArrayList<MaskPng.Marker>()
        row["edges"] = r.edges.map { (name, inside) ->
            val a = areas[name] ?: return@map linkedMapOf("area" to name, "error" to "not in areas.json")
            val b = a.bbox
            val points = if (inside) listOf(b[0] to b[1], b[0] to b[3], b[2] to b[1], b[2] to b[3], centre(b)) else listOf(centre(b))
            val held = points.count { (lon, lat) -> f.covers(lon, lat) }
            val ok = if (inside) held == points.size else held == 0
            markers += MaskPng.Marker(name, b, ok)
            linkedMapOf("area" to name, "expect" to if (inside) "inside" else "outside", "pointsInside" to held, "points" to points.size, "ok" to ok)
        }
        if (png) {
            val pictures = ArrayList<String>()
            val win = MaskPng.window(f.tiles, 2)
            val across = win[2] - win[0] + 1
            val scale = (1600 / across).coerceIn(1, 24)
            val main = File(outDir, "${r.id}.png")
            MaskPng.write(f.tiles, win, scale, markers, "${r.id}: ${f.tiles.size} z10 tiles, built ${f.built}", main)
            pictures += main.path
            for ((name, inside) in r.edges) {
                val a = areas[name] ?: continue
                if (!inside) continue
                val (lon, lat) = centre(a.bbox)
                val close = File(outDir, "${r.id}-$name.png")
                MaskPng.write(f.tiles, MaskPng.windowAround(lon, lat, f.z, 6), 48, markers.filter { it.name == name }, "${r.id} at $name", close)
                pictures += close.path
            }
            row["png"] = pictures
        }
    }

    private fun centre(b: List<Double>): Pair<Double, Double> {
        val east = if (b[2] < b[0]) b[2] + 360 else b[2] // across the antimeridian (taveuni)
        var lon = (b[0] + east) / 2
        if (lon > 180) lon -= 360
        return lon to (b[1] + b[3]) / 2
    }

    /** What differs between the shipped mask [a] and the rebuilt [b], for the report. */
    private fun diff(a: Footprint, b: Footprint): Map<String, Any?> {
        var onlyShipped = 0
        var onlyBuilt = 0
        a.tiles.forEachRow { y, x0, x1 -> for (x in x0..x1) if (!b.tiles.contains(x, y)) onlyShipped++ }
        b.tiles.forEachRow { y, x0, x1 -> for (x in x0..x1) if (!a.tiles.contains(x, y)) onlyBuilt++ }
        return linkedMapOf(
            "tilesOnlyShipped" to onlyShipped, "tilesOnlyRebuilt" to onlyBuilt,
            "built" to listOf(a.built, b.built), "catalogue" to listOf(a.catalogue, b.catalogue).distinct(),
        )
    }

    /** Which registry products name each mask (the registry's `footprint`), and masks no product names. */
    private fun registryLinks(): Map<String, Any?> {
        val named = SourceRegistry.builtIn.sources.flatMap { s -> s.dem?.products.orEmpty().mapNotNull { p -> p.footprint?.let { it to "${s.id}/${p.id}" } } }
        return named.groupBy({ it.first }, { it.second })
    }

    /**
     * T447: the regions mode. Reads the admin 1 table once, prepares every row of a country past
     * [RegionMasks.THRESHOLD_KM2], fits each of [RegionMasks.ZOOMS] to the budgets, measures the overreach at
     * [RegionMasks.MEASURED], chooses the zoom ([RegionMasks.choose]) and compares the text with the shipped file (or
     * writes it). Reports the input (path, bytes, version, rows; `requests` 0), the candidates near the threshold, per
     * zoom the countries kept and left out, the threshold, both sizes and the overreach, then the shipped file's figures,
     * the id fallbacks, the regions in two parts and `upToDate`.
     */
    private fun runRegions(mode: String) {
        val t0 = System.nanoTime()
        val input = File(naturalEarth ?: NaturalEarthAdmin1.defaultInput(Caches.root).path)
        val table = NaturalEarthAdmin1.read(input)
        val readMs = (System.nanoTime() - t0) / 1_000_000
        val ids = NaturalEarthAdmin1.ids(table.rows)
        val areas = RegionMasks.countryAreas()
        // A row with no name (Natural Earth's unnamed remnants) has nothing to show in a list: left out, reported.
        val unnamed = table.rows.filter { it.name.isEmpty() }
        val byCountry = table.rows.filter { it.name.isNotEmpty() }.groupBy { it.country }
        val candidates = areas.filter { (code, a) -> a > RegionMasks.THRESHOLD_KM2 && byCountry.containsKey(code) }
        val noAdmin1 = areas.filter { (code, a) -> a > RegionMasks.THRESHOLD_KM2 && !byCountry.containsKey(code) }.keys.sorted()
        val prepared = candidates.keys.associateWith { c -> byCountry.getValue(c).map { RegionMasks.prepare(it, ids.getValue(it)) } }
        val headerBytes = RegionMasks.header(table.version, 10, 1000.0, RegionMasks.THRESHOLD_KM2, candidates.size, prepared.values.sumOf { it.size }).length
        val measured = RegionMasks.MEASURED.mapNotNull { id -> prepared.values.flatten().firstOrNull { it.id == id } }
        val fits = ArrayList<RegionMasks.Fit>()
        val zoomRows = ArrayList<Map<String, Any?>>()
        val overreach = HashMap<Int, Double>()
        for (z in RegionMasks.ZOOMS) {
            val lines = prepared.mapValues { (_, ps) -> ps.map { RegionMasks.line(it, z) } }
            val fit = RegionMasks.fit(z, candidates, lines, headerBytes)
            fits += fit
            val states = measured.map { p ->
                val m = RegionMasks.mask(p.polygons, z)
                val o = FootprintRaster.overstatement(m, PolygonsTruth(p.polygons))
                linkedMapOf("id" to p.id, "name" to p.row.name, "overreachKm" to Math.round(o.maxKm * 10) / 10.0, "tiles" to m.size, "tilesOutside" to o.tilesOutside)
            }
            overreach[z] = states.maxOfOrNull { it["overreachKm"] as Double } ?: Double.MAX_VALUE
            zoomRows += linkedMapOf(
                "z" to z, "countries" to fit.kept.size, "regions" to fit.lines.size, "thresholdKm2" to fit.thresholdKm2,
                "leftOut" to fit.leftOut.map { linkedMapOf("code" to it, "name" to Countries.byCode(it)?.name, "areaKm2" to Math.round(areas.getValue(it)), "regions" to lines.getValue(it).size) },
                "maskBytes" to fit.maskBytes, "outlineBytes" to fit.outlineBytes,
                "withinBudget" to (fit.maskBytes <= RegionMasks.MASK_BUDGET && fit.outlineBytes <= RegionMasks.OUTLINE_BUDGET),
                "maskBytesAllCandidates" to lines.values.flatten().sumOf { it.maskBytes.toLong() },
                "outlineBytesAllCandidates" to lines.values.flatten().sumOf { it.outlineBytes.toLong() },
                "measured" to states,
            )
        }
        val chosen = RegionMasks.choose(fits, overreach)
        val tolerance = RegionMasks.storedTolerance(chosen.lines)
        val sorted = chosen.lines.sortedWith(compareBy({ it.prepared.row.country }, { io.github.jasondorjeshort.dystopo.boundaries.TextFold.fold(it.prepared.row.name) }, { it.prepared.id }))
        val text = RegionMasks.header(table.version, chosen.z, tolerance, chosen.thresholdKm2, chosen.kept.size, sorted.size) +
            sorted.joinToString("") { it.text + "\n" }
        val file = File(regionsFile)
        val shipped = file.takeIf { it.isFile }?.readText()
        if (mode == "write") {
            file.absoluteFile.parentFile.mkdirs()
            file.writeText(text)
        }
        val now = if (mode == "write") text else shipped
        val maskBytes = text.lineSequence().filter { it.isNotEmpty() && !it.startsWith("#") }.sumOf { it.substring(it.lastIndexOf('\t') + 1).toByteArray().size.toLong() }
        val totalBytes = text.toByteArray().size.toLong()
        val parsed = io.github.jasondorjeshort.dystopo.boundaries.Regions.parse(text)
        // The outline against its mask: points every 0.01 degree along every edge that fall outside the mask's tiles.
        val outside = parsed.associate { r -> r.id to RegionMasks.outlineOutsideMask(r.rings, r.mask) }.filterValues { it > 0 }
        val report = linkedMapOf<String, Any?>(
            "mode" to "regions-$mode",
            "input" to linkedMapOf("path" to input.path, "bytes" to input.length(), "version" to table.version, "table" to NaturalEarthAdmin1.TABLE, "rows" to table.rows.size, "requests" to 0, "readMs" to readMs),
            "rule" to linkedMapOf("thresholdKm2" to RegionMasks.THRESHOLD_KM2, "maskBudget" to RegionMasks.MASK_BUDGET, "outlineBudget" to RegionMasks.OUTLINE_BUDGET, "bufferTiles" to RegionMasks.BUFFER_TILES, "toleranceParameterM" to RegionMasks.TOLERANCE_M),
            "candidates" to candidates.size,
            "nearThreshold" to areas.filter { it.value in 250_000.0..360_000.0 }.entries.sortedBy { it.value }.map { "${it.key} ${Math.round(it.value)}" },
            "countriesWithoutAdmin1" to noAdmin1,
            "unnamedRowsLeftOut" to unnamed.map { "${it.adm1} ${it.country}" },
            "zooms" to zoomRows,
            "shipped" to linkedMapOf(
                "z" to chosen.z, "countries" to chosen.kept.size, "regions" to sorted.size, "thresholdKm2" to chosen.thresholdKm2,
                "bytes" to totalBytes, "maskBytes" to maskBytes, "outlineBytes" to totalBytes - maskBytes,
                "withinBudget" to (maskBytes <= RegionMasks.MASK_BUDGET && totalBytes - maskBytes <= RegionMasks.OUTLINE_BUDGET),
                "toleranceM" to tolerance, "vertices" to parsed.sumOf { it.vertexCount }, "rings" to parsed.sumOf { it.rings.size },
                "ringsDropped" to sorted.sumOf { it.prepared.droppedRings }, "outlineSamplesOutsideMask" to outside.values.sum(), "regionsWithOutlineOutsideMask" to outside.entries.sortedByDescending { it.value }.take(10).map { "${it.key} ${it.value}" },
                "withoutType" to sorted.count { it.prepared.row.type.isEmpty() },
                "idFallbacks" to sorted.count { it.prepared.id == it.prepared.row.adm1 },
                "idFallbackExamples" to sorted.filter { it.prepared.id == it.prepared.row.adm1 }.take(5).map { "${it.prepared.id} ${it.prepared.row.iso ?: "(no iso)"}" },
                "twoParts" to parsed.filter { it.crossesAntimeridian }.map { "${it.id} ${it.name}" },
                "countriesKept" to chosen.kept,
            ),
            "file" to file.path,
            "upToDate" to (now == text),
        )
        if (png) report["png"] = regionPngs(fits, prepared.values.flatten())
        report["ms"] = (System.nanoTime() - t0) / 1_000_000
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
        if (mode == "check" && now != text) throw ProgramResult(1)
    }

    /** The measured states and the regions in two parts, mask and outline, at each zoom. */
    private fun regionPngs(fits: List<RegionMasks.Fit>, all: List<RegionMasks.Prepared>): List<String> {
        val out = ArrayList<String>()
        val picks = all.filter { it.id in RegionMasks.MEASURED || io.github.jasondorjeshort.dystopo.boundaries.Regions.parts(it.rings).size > 1 }
        for (f in fits) for (p in picks) {
            val m = RegionMasks.mask(p.polygons, f.z)
            val parts = io.github.jasondorjeshort.dystopo.boundaries.Regions.parts(p.rings)
            for ((k, part) in parts.withIndex()) { // a region across 180 is drawn part by part, else its window is the world
                val n = (1 shl f.z) - 1
                val win = intArrayOf(
                    (WebMercator.lonToX(part.west, f.z).toInt() - 3).coerceIn(0, n), (WebMercator.latToY(part.north, f.z).toInt() - 3).coerceIn(0, n),
                    (WebMercator.lonToX(part.east, f.z).toInt() + 3).coerceIn(0, n), (WebMercator.latToY(part.south, f.z).toInt() + 3).coerceIn(0, n),
                )
                val across = maxOf(win[2] - win[0] + 1, win[3] - win[1] + 1)
                val scale = (1400 / across).coerceIn(1, 48)
                val suffix = if (parts.size > 1) "-part${k + 1}" else ""
                val png = File(outDir, "regions/${p.id.replace(Regex("[^A-Za-z0-9-]"), "_")}-z${f.z}$suffix.png") // adm1 codes may hold ? and +
                MaskPng.write(m, win, scale, emptyList(), "${p.id} ${p.row.name}$suffix: z${f.z}, ${m.size} tiles, buffer ${RegionMasks.BUFFER_TILES}", png, p.rings)
                out += png.path
            }
        }
        return out
    }

    companion object {
        const val RESOURCES = "shared/src/commonMain/resources/footprints"
        const val REGIONS_RESOURCE = "shared/src/commonMain/resources/boundaries/regions.txt"

        /** The budget (ADR 0079 survey of 2026-12-03): uncompressed bytes a source and for every mask together. */
        const val SOURCE_BUDGET = 60_000
        const val TOTAL_BUDGET = 400_000
    }
}
