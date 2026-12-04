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
import io.github.jasondorjeshort.dystopo.devtool.footprints.Snapshot
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.server.Caches
import io.github.jasondorjeshort.dystopo.server.reportJson
import io.github.jasondorjeshort.dystopo.sources.Footprint
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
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

    override fun run() {
        if (listOf(check, write, refresh).count { it } > 1) throw UsageError("choose one of --check, --write, --refresh")
        val mode = when { refresh -> "refresh"; write -> "write"; else -> "check" }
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

    companion object {
        const val RESOURCES = "shared/src/commonMain/resources/footprints"

        /** The budget (ADR 0079 survey of 2026-12-03): uncompressed bytes a source and for every mask together. */
        const val SOURCE_BUDGET = 60_000
        const val TOTAL_BUDGET = 400_000
    }
}
