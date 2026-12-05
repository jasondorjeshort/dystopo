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
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.CellFreshness
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellLedgerView
import io.github.jasondorjeshort.dystopo.areas.CellProgress
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.CellSet
import io.github.jasondorjeshort.dystopo.areas.HeldTiles
import io.github.jasondorjeshort.dystopo.areas.PackUpdate
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.RefreshInput
import io.github.jasondorjeshort.dystopo.areas.RefreshMode
import io.github.jasondorjeshort.dystopo.areas.RefreshPlan
import io.github.jasondorjeshort.dystopo.areas.RefreshTrigger
import io.github.jasondorjeshort.dystopo.areas.PackFile
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantDepths
import io.github.jasondorjeshort.dystopo.areas.WantMigration
import io.github.jasondorjeshort.dystopo.areas.WantStore
import io.github.jasondorjeshort.dystopo.areas.WantUnion
import io.github.jasondorjeshort.dystopo.areas.WantView
import io.github.jasondorjeshort.dystopo.areas.ZoomTriple
import io.github.jasondorjeshort.dystopo.boundaries.Countries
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
 *   read back (`idAfterSave`: random corridors and circles at full precision; why the want stores its content id).
 * - `--plan --synthetic` (T443i): the store-wide download ranker ([RefreshPlan]) timed over a country (Switzerland's outline at
 *   Full) and 50 random wants in it, with a synthetic ledger (cells stale, current, held back, absent), a pack's update, trips
 *   and a focus want; `planMs` and `withinBudget` (under 1000 ms).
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
    private val plan by option("--plan", help = "with --synthetic: time the store-wide download ranker over a country and 50 wants (T443i)").flag()
    private val writeStore by option("--write-store", help = "with --migrate: write the imported store (wants.json) to this file, for --parse").file(canBeDir = false)

    override fun run() {
        val modes = listOfNotNull(parse?.let { "parse" }, migrate?.let { "migrate" }, "synthetic".takeIf { synthetic })
        if (modes.size != 1) throw UsageError("give exactly one of --parse <file>, --migrate <folder> or --synthetic")
        if (plan && !synthetic) throw UsageError("--plan goes with --synthetic")
        val report = when {
            parse != null -> parseReport(parse!!)
            migrate != null -> migrateReport(migrate!!)
            plan -> planSyntheticReport()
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

    /** How often a shape's content id changes when its area is written and read back ([AreaOfInterest.json], 7 decimals; the id rounds to 6). */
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

    // T443i: the store-wide download ranker timed over a country and 50 wants.
    private fun planSyntheticReport(): Map<String, Any?> {
        val rnd = Random(seed)
        val che = Countries.byCode("CHE") ?: throw UsageError("the bundled countries have no CHE")
        val now = 1_764_000_000_000L
        val day = 24L * 3600 * 1000
        val country = AreaOfInterest(AreaShape.Polygon(che.rings, che.toleranceM), 8, 15, che.name)
        val wants = ArrayList<Want>()
        wants += Want("w0000000000000000", che.name, 0L, listOf(Ask.USER), country.shape, ZoomTriple.of(country))
        // 50 wants inside the country's box: circles, boxes and corridors, at the three map details; ten trips, a view, a roads ask.
        fun lat() = che.south + rnd.nextDouble() * (che.north - che.south)
        fun lon() = che.west + rnd.nextDouble() * (che.east - che.west)
        val details = listOf(8 to 15, 8 to 14, 8 to 13)
        for (i in 1..50) {
            val (lo, hi) = details[rnd.nextInt(details.size)]
            val shape = when (i % 3) {
                0 -> AreaOfInterest.around(AreaPoint(lat(), lon()), 3_000.0 + rnd.nextDouble() * 15_000.0, lo, hi).shape
                1 -> { val a = lat(); val o = lon(); AreaShape.Box(o, a, o + 0.05 + rnd.nextDouble() * 0.2, a + 0.05 + rnd.nextDouble() * 0.15) }
                else -> AreaShape.Corridor(List(2 + rnd.nextInt(8)) { AreaPoint(lat(), lon()) }, 1_100.0)
            }
            val asks = when {
                i <= 10 -> listOf(Ask.trip("t$i"))
                i == 11 -> listOf(Ask.view(Ask.VIEW_HORIZON))
                else -> listOf(Ask.USER)
            }
            val a = AreaOfInterest(shape, lo, hi, "want $i")
            wants += Want("w%016d".format(i), "want $i", i.toLong(), asks, a.shape, ZoomTriple.of(a))
        }
        val packBox = PackBounds(7.0, 46.0, 7.5, 46.4)
        wants += Want("w0000000000000051", "pack", 51L, listOf(Ask.USER), AreaShape.Box(packBox.minLon, packBox.minLat, packBox.maxLon, packBox.maxLat), storedDepths = WantDepths(13, 0, 13), pack = "synthetic-pack")
        val u = WantUnion(sourceKey, demMinZoom)
        val current = mapOf(AreaManifest.ROUTE_DEM to "d2", AreaManifest.ROUTE_OSM to "o2", WantUnion.ROUTE_PEAKS to "o2")
        val old = current.mapValues { it.value.replace('2', '1') }
        // A synthetic ledger over the wanted cells: 55% stale (made whole at the old versions 1 to 60 days ago; the current
        // versions first seen a week ago), 25% current and held, 1% held back, the rest absent.
        val wanted = u.wanted(wants)
        val records = ArrayList<CellRecord>()
        val held = CellSet.Builder()
        val counts = linkedMapOf("stale" to 0, "current" to 0, "heldBack" to 0, "absent" to 0)
        wanted.forEach { c ->
            val r = rnd.nextDouble()
            val v = current[c.key.route] ?: ""
            when {
                r < 0.55 -> { records += CellProgress.completed(c.key, old[c.key.route] ?: "", now - (1 + rnd.nextInt(60)) * day); counts["stale"] = counts["stale"]!! + 1 }
                r < 0.80 -> { records += CellProgress.completed(c.key, v, now - rnd.nextInt(5) * day); held.add(c); counts["current"] = counts["current"]!! + 1 }
                r < 0.81 -> { records += CellRecord(c.key, v, 0L, CellProgress.HOLD_BACK_RUNS); counts["heldBack"] = counts["heldBack"]!! + 1 }
                else -> counts["absent"] = counts["absent"]!! + 1
            }
        }
        val ledger = CellLedgerView.of(records)
        val input = RefreshInput(
            wants, u, ledger, HeldTiles.of(held.build()), CellFreshness(current), focus = setOf(wants[12].id),
            trips = (1..10).associate { "t$it" to now + it * day }, trigger = RefreshTrigger.Open, mode = RefreshMode.SERVER,
            allowance = RefreshAllowance(automatic = true, limitBytes = 1_000_000_000L, usedTodayBytes = 200_000_000L, localDay = now / day),
            nowMs = now, packUpdates = listOf(PackUpdate("synthetic-pack", 400_000_000L, 50_000_000L, now - 3 * day)),
            versionSeenMs = current.keys.associateWith { now - 7 * day }, // the versions moved a week ago: no want promoted
        )
        fun <T> timed(f: () -> T): Pair<T, Double> { val t0 = System.nanoTime(); val v = f(); return v to (System.nanoTime() - t0) / 1_000_000.0 }
        val (p, planMs) = timed { RefreshPlan.plan(input) }
        val (_, warmMs) = timed { RefreshPlan.plan(input) }
        // The walk in the plan's order over the country want's cells (what T443b's writer does): every next() of one pass.
        val countryCells = WantUnion.intersect(u.cellsOf(wants[0]), wanted)
        val walk = CellProgress(countryCells, HeldTiles.of(held.build()), ledger, CellFreshness(current, now, byAge = true))
        val order = p.order()
        val (walked, walkMs) = timed {
            var n = 0
            var at: CellKey? = null
            while (true) { val s = walk.next(at, order) ?: break; at = s.key; n++ }
            n
        }
        return linkedMapOf(
            "source" to sourceKey, "demMinZoom" to demMinZoom, "country" to che.name, "wants" to wants.size,
            "wanted" to WantUnion.counts(wanted), "ledger" to counts,
            "planMs" to planMs, "warmPlanMs" to warmMs, "budgetMs" to 1000, "withinBudget" to (planMs < 1000.0),
            "walk" to linkedMapOf("cells" to countryCells.size, "walked" to walked, "ms" to walkMs),
            "designFigures" to linkedMapOf(
                "tiers" to linkedMapOf("T1" to "focus: the view's centre, a navigated route", "T2" to "trips (sooner first), saved routes, a want stale over the promotion", "T3" to "the rest"),
                "promoteAfterDays" to RefreshPlan.PROMOTE_AFTER_MS / day, "heldBackRetriesPerAutomaticRun" to 1,
            ),
            "plan" to p.json(maxSteps = 10),
            "note" to "planned, nothing fetched; a synthetic ledger; times on this JVM, cold (planMs) and warm",
        )
    }
}
