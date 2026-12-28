package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.PackFile
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantDepths
import io.github.jasondorjeshort.dystopo.areas.WantMigration
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.areas.WantView
import io.github.jasondorjeshort.dystopo.areas.ZoomTriple
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import io.github.jasondorjeshort.dystopo.server.LiveTiles
import io.github.jasondorjeshort.dystopo.server.reportJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import kotlin.random.Random

/**
 * T444 (ADR 0079 items 1 to 4; the want's specification, pass 1): the pure want, unused by the app until T444c, driven from
 * the command line. One mode a run, one JSON object out:
 * - `--parse <file>`: a store (`wants.json`) or one want, read by the reading order: each want's ids, kind, asks, depths, flags
 *   and an opaque one's reason, and whether writing it back gives the same bytes;
 * - `--migrate <folder>`: the import of `areas.json` and `areas2.json` (or `areas-<tag>.json` and `areas2-<tag>.json`, the
 *   fixtures' names, with `--tag`), beside `wants.json` when the folder has one, with pack files from `--pack`: the counters,
 *   each want with its shape, and the stubs. It prints shapes: run it on the fixtures of public places only, never on a
 *   folder pulled from a phone; `--write-store <file>` writes the imported store for `--parse`. T444h: each want's `cells` and
 *   `wantedTiles` (its tiles, and those the union keeps after the packs' coverage), and `roadsOnly`, the wants of the roads
 *   form (z7 alone: a roads row, a "Main roads only" area) with their country, asks, elevation, manifest tiles and stub;
 * - `--synthetic`: the union and both differences timed over a state-sized polygon (Washington's outline, coarse), an area
 *   across its border (Mount Hood) and a pack's box (`rainier`'s), planned and not fetched; and how often a shape's content id changes when its area is saved and
 *   read back (`idAfterSave`: random corridors and circles at full precision; none since T573c).
 *
 * ```
 * devtool wants --migrate shared/src/commonTest/resources/areas --tag v0.1.53 --pack glacier-waterton=-114.05,48.92,-113.8,49.08,0,14 --write-store out/wants/wants.json
 * devtool wants --migrate shared/src/commonTest/resources/areas --tag v0.1.54 --pack alps=0,40,20,52,0,14
 * devtool wants --parse out/wants/wants.json
 * devtool wants --synthetic
 * ```
 */
class WantsCommand : CliktCommand(name = "wants") {
    override fun help(context: Context) =
        "The want record (ADR 0079): --parse a store or a want, --migrate a folder of area records, or --synthetic (the union and differences timed), as JSON."

    private val parse by option("--parse", help = "a wants.json or one want's JSON").file(mustExist = true, canBeDir = false)
    private val migrate by option("--migrate", help = "a folder with areas.json and areas2.json (fixtures of public places only)").file(mustExist = true, canBeFile = false)
    private val tag by option("--tag", help = "with --migrate: read areas-<tag>.json and areas2-<tag>.json")
    private val packs by option("--pack", help = "with --migrate: a pack file on the phone, name=w,s,e,n,minZoom,maxZoom (repeat)").multiple()
    private val synthetic by option("--synthetic", help = "time the union and both differences over a state-sized polygon").flag()
    private val seed by option("--seed", help = "the random source of local ids and of the synthetic shapes").int().default(1)
    private val shapes by option("--shapes", help = "with --synthetic: random shapes whose id is checked after a save").int().default(1000)
    private val demMinZoom by option("--dem-min-zoom", help = "the source's lowest elevation zoom").int().default(LiveTiles.LIVE_MIN_ZOOM)
    private val sourceKey by option("--source-key", help = "the source key the cells carry").default("10.0.2.2_8765")
    private val writeStore by option("--write-store", help = "with --migrate: write the imported store (wants.json) to this file, for --parse").file(canBeDir = false)

    override fun run() {
        val modes = listOfNotNull(parse?.let { "parse" }, migrate?.let { "migrate" }, "synthetic".takeIf { synthetic })
        if (modes.size != 1) throw UsageError("give exactly one of --parse <file>, --migrate <folder> or --synthetic")
        val report = when {
            parse != null -> parseReport(parse!!)
            migrate != null -> migrateReport(migrate!!)
            else -> syntheticReport()
        }
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    private fun kindOf(w: Want): String = when {
        w.opaque != null -> "opaque"
        w.record != null -> "opaqueRecord"
        w.pack != null && w.zooms == null -> "packFile"
        w.pack != null -> "pack"
        w.zooms != null -> "area"
        else -> "content"
    }

    private fun summary(w: Want, withShape: Boolean = false): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to w.id, "contentId" to w.contentId, "kind" to kindOf(w), "name" to w.name, "asks" to w.asks.map { it.json() },
        "heading" to w.heading?.name, "depths" to w.depths?.json(), "flags" to w.flags.json(), "pack" to w.pack,
        "bounds" to w.bounds.toList(), "maxZoom" to w.maxZoom, "holding" to (w.holding != null), "roadsOnly" to w.roadsOnly,
    ).also { m ->
        w.opaque?.let { m["opaqueReason"] = it.reason }
        if (withShape) m["shape"] = w.shape?.let { Want.shapeJson(it) } ?: w.pinBox()?.let { Want.shapeJson(it.shape) }
    }

    private fun parseReport(f: File): Map<String, Any?> {
        val text = f.readText()
        val doc = try {
            MiniJson.parseObject(text)
        } catch (e: IllegalArgumentException) {
            throw UsageError("${f.path} is not a JSON object: ${e.message}")
        }
        if (doc["wants"] == null) {
            val w = try {
                Want.parse(doc)
            } catch (e: IllegalArgumentException) {
                return linkedMapOf("file" to f.path, "kind" to "want", "unreadable" to e.message)
            }
            return linkedMapOf("file" to f.path, "kind" to "want", "want" to summary(w), "sameBytes" to (MiniJson.encode(w.json()) == text.trim()))
        }
        val store = WantStore.decode(text)
        return linkedMapOf(
            "file" to f.path, "kind" to "store", "saveCount" to store.saveCount, "wants" to store.wants.map { summary(it) },
            "opaque" to store.wants.count { it.opaque != null }, "unreadable" to store.unreadable.size, "sameBytes" to (store.encode() == text.trim()),
        )
    }

    private fun packOf(s: String): PackFile {
        val name = s.substringBefore('=')
        val v = s.substringAfter('=', "").split(',').map { it.trim().toDoubleOrNull() }
        if (name.isBlank() || v.size != 6 || v.any { it == null }) throw UsageError("--pack must be name=w,s,e,n,minZoom,maxZoom (got '$s')")
        return PackFile(name, PackBounds(v[0]!!, v[1]!!, v[2]!!, v[3]!!), WantDepths(v[5]!!.toInt(), v[4]!!.toInt(), minOf(v[5]!!.toInt(), 14)))
    }

    private fun migrateReport(dir: File): Map<String, Any?> {
        val suffix = tag?.let { "-$it" } ?: ""
        val main = File(dir, "areas$suffix.json")
        val sibling = File(dir, "areas2$suffix.json")
        val store = File(dir, WantStore.FILE).takeIf { tag == null }
        fun read(f: File?) = f?.takeIf { it.isFile }?.readText()
        if (read(main) == null && read(sibling) == null) throw UsageError("${dir.path} has neither ${main.name} nor ${sibling.name}")
        val t0 = System.nanoTime()
        val r = WantMigration.import(read(store), read(main), read(sibling), Random(seed), packs.map { packOf(it) })
        val ms = (System.nanoTime() - t0) / 1_000_000.0
        writeStore?.let { f -> f.absoluteFile.parentFile?.mkdirs(); f.writeText(r.store.encode()) }
        // T444h: what each want asks of the union, and what the union keeps of it after the packs' coverage.
        val u = WantUnion(sourceKey, demMinZoom)
        val wanted = u.wanted(r.store.wants)
        val stubbed = (MiniJson.parseObject(r.siblingText)["areas"] as List<*>).mapNotNull { (it as? Map<*, *>)?.get("id") as? String }.toSet()
        fun cells(w: Want): Map<String, Any?> {
            val own = u.cellsOf(w)
            return linkedMapOf("cells" to WantUnion.counts(own), "wantedTiles" to WantUnion.intersect(wanted, own).tileCount)
        }
        val roads = r.store.wants.filter { it.roadsOnly }.map { w ->
            val own = u.cellsOf(w)
            linkedMapOf<String, Any?>(
                "name" to w.name, "contentId" to w.contentId, "country" to WantView.toRecord(w)?.let { WantView.roadsCountryOf(it) }?.code,
                "asks" to w.asks.map { it.reason.key }, "heading" to w.heading?.name, "elevation" to (w.depths?.elevationMax != null),
                "manifestTiles" to RoadsLayer.estimate(w.area!!).first, "tiles" to own.tileCount, "wantedTiles" to WantUnion.intersect(wanted, own).tileCount,
                "stub" to (w.contentId in stubbed),
            )
        }
        return linkedMapOf(
            "storeWritten" to writeStore?.path,
            "folder" to dir.path, "files" to listOfNotNull(main, sibling, store).filter { it.isFile }.map { it.name },
            "counters" to r.counters.json(), "saveCount" to r.store.saveCount, "importMs" to ms,
            "wants" to r.store.wants.map { summary(it, withShape = true) + cells(it) },
            "roadsOnly" to roads, "wanted" to WantUnion.counts(wanted),
            "stubs" to (MiniJson.parseObject(r.siblingText)["areas"] as List<*>).size, "storeBytes" to r.store.encode().length, "stubBytes" to r.siblingText.length,
        )
    }

    private fun syntheticReport(): Map<String, Any?> {
        // Washington state, coarse (lat, lon): a state-sized polygon around `rainier`.
        val washington = listOf(
            49.00 to -123.32, 49.00 to -117.03, 46.43 to -117.03, 46.00 to -116.92, 46.00 to -118.98, 45.65 to -121.20,
            45.60 to -122.75, 46.25 to -124.05, 47.90 to -124.70, 48.38 to -124.73, 48.20 to -123.25,
        ).map { (lat, lon) -> AreaPoint(lat, lon) }
        val state = AreaOfInterest(AreaShape.Polygon(listOf(washington)), 8, 15, "Washington state")
        // Across the state's southern border (the Columbia), around Mount Hood: part inside, part outside.
        val park = AreaOfInterest(AreaShape.Polygon(listOf(listOf(AreaPoint(45.2, -122.0), AreaPoint(45.2, -121.4), AreaPoint(45.9, -121.4), AreaPoint(45.9, -122.0)))), 8, 16, "Mount Hood")
        val packBox = PackBounds(-121.86, 46.78, -121.66, 46.93) // rainier's box
        val a = Want("w0000000000000001", state.name!!, 0L, listOf(Ask.USER), state.shape, ZoomTriple.of(state))
        val b = Want("w0000000000000002", park.name!!, 0L, listOf(Ask.USER), park.shape, ZoomTriple.of(park))
        val p = Want("w0000000000000003", "rainier-z13", 0L, listOf(Ask.USER), AreaShape.Box(packBox.minLon, packBox.minLat, packBox.maxLon, packBox.maxLat), storedDepths = WantDepths(13, 0, 13), pack = "rainier-z13")
        val u = WantUnion(sourceKey, demMinZoom)
        fun <T> timed(f: () -> T): Pair<T, Double> { val t0 = System.nanoTime(); val v = f(); return v to (System.nanoTime() - t0) / 1_000_000.0 }
        val (masks, masksMs) = timed { listOf(u.cellsOf(a), u.cellsOf(b), u.packCells(p)) }
        val (wantedAll, unionMs) = timed { u.wanted(listOf(a, b, p)) }
        val (remove, removeMs) = timed { u.diff(listOf(a, b, p), listOf(a, p), wantedAll) }
        val heldWithoutB = u.wanted(listOf(a, p))
        val (add, addMs) = timed { u.diff(listOf(a, p), listOf(a, b, p), heldWithoutB) }
        val medium = a.edited(state.withZooms(8, 14, 13)).completed()
        val (lower, lowerMs) = timed { u.diff(listOf(a, b, p), listOf(medium, b, p), wantedAll) }
        fun counts(s: CellSet) = WantUnion.counts(s)
        return linkedMapOf(
            "source" to sourceKey, "demMinZoom" to demMinZoom,
            "wants" to listOf(summary(a), summary(b), summary(p)),
            "masks" to linkedMapOf("state" to counts(masks[0]), "hood" to counts(masks[1]), "pack" to counts(masks[2]), "ms" to masksMs),
            "union" to counts(wantedAll) + ("ms" to unionMs),
            "removeHood" to remove.json() + ("ms" to removeMs),
            "addHood" to add.json() + ("ms" to addMs),
            "lowerStateToMedium" to lower.json() + ("ms" to lowerMs),
            "idAfterSave" to idAfterSave(),
            "note" to "planned, nothing fetched; times on this JVM, not the phone (ADR 0079's second prediction is measured on the emulator)",
        )
    }

    /** How often a shape's content id changes when its area is written and read back ([AreaOfInterest.json], 7 decimals): never since T573c, whose id is made from the points as written. */
    private fun idAfterSave(): Map<String, Any?> {
        val rnd = Random(seed)
        fun point() = AreaPoint(46.7 + rnd.nextDouble() * 0.3, -121.9 + rnd.nextDouble() * 0.4)
        val kinds = linkedMapOf<String, Pair<Int, Int>>()
        fun check(kind: String, a: AreaOfInterest) {
            val changed = AreaOfInterest.parse(MiniJson.encode(a.json())).id != a.id
            val (n, c) = kinds[kind] ?: (0 to 0)
            kinds[kind] = (n + 1) to (c + if (changed) 1 else 0)
        }
        repeat(shapes) {
            check("corridor", AreaOfInterest(AreaShape.Corridor(List(2 + rnd.nextInt(30)) { point() }, 1100.0), 8, 15))
            check("circle", AreaOfInterest.around(point(), 20_001.0 + rnd.nextDouble() * 80_000.0, 9, 12).withZooms(9, 12, 0))
            check("box", AreaOfInterest(AreaShape.Box(-121.9 + rnd.nextDouble() * 0.1, 46.7 + rnd.nextDouble() * 0.1, -121.6 + rnd.nextDouble() * 0.1, 46.9 + rnd.nextDouble() * 0.1), 8, 14))
        }
        return kinds.mapValues { (_, v) -> linkedMapOf("shapes" to v.first, "idChanged" to v.second) }
    }
}
