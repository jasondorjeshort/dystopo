package io.github.jasondorjeshort.dystopo.devtool

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.areas.TileCover
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.server.reportJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * T563 (ADR 0089 item 3): what an area wants of the block grid, computed and never fetched. One JSON object out:
 * - `--area <name>`: circles of `--radii` km (5 and 20) at `--detail`, around `--at`, else the middle of the area's box, but for
 *   `rainier` the centre of the proposal's table ([TABLE_CENTRE]), so that the two can be compared: a small circle's blocks
 *   depend on where it falls on the grid (0.6 km north the 5 km circle takes 3 map blocks, not 4). Per layer the blocks, trunk
 *   tiles, tiles by zoom and estimated bytes. The bytes are tiles times `AreaManifest.estimate`, fixed means a
 *   route and zoom measured earlier (its KDoc names the samples): nothing is read or fetched here;
 * - `--synthetic`: the largest country (the most z8 tiles; Antarctica passes the map's edge and is left out) wanted at Full, timed cold and again: `wantedMs`, `withinBudget`
 *   (under 1000 ms), and `planMs`, one walk of the plan over all of it with nothing held.
 */
class BlocksCommand : CliktCommand(name = "blocks") {
    override fun help(context: Context) = "The blocks an area wants (ADR 0089): --area, circles around a named area, or --synthetic, the largest country timed; as JSON."

    private val areaName by option("--area", help = "a named public area from areas.json; the circles are around --at")
    private val at by option("--at", help = "with --area: the circles' centre, lat,lon (default: the box's middle; for rainier the centre of proposal 0089's table)")
    private val radii by option("--radii", help = "with --area: the circles' radii in km").default("5,20")
    private val detail by option("--detail", help = "full, medium, less or roads").default(AreaDetail.FULL.key)
    private val synthetic by option("--synthetic", help = "time the wanted set of the largest country at Full").flag()

    override fun run() {
        if ((areaName != null) == synthetic) throw UsageError("give one of --area <name> or --synthetic")
        val report = if (synthetic) syntheticReport() else areaReport(areaName!!)
        echo(reportJson.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(MiniJson.encode(report))))
    }

    private fun layers(w: BlockSet): Map<String, Any?> = linkedMapOf<String, Any?>().also { m ->
        for (l in BlockLayer.entries) m[l.name.lowercase()] = linkedMapOf(
            "blocks" to w.blocks(l), "trunkTiles" to w.trunkTiles(l), "tiles" to w.tiles(l),
            "tilesByZoom" to w.tilesByZoom(l).entries.associate { (z, n) -> "$z" to n }, "estimatedBytes" to w.bytes(l),
        )
        m["tiles"] = BlockLayer.entries.sumOf { w.tiles(it) }
        m["estimatedBytes"] = BlockLayer.entries.sumOf { w.bytes(it) }
    }

    private fun areaReport(name: String): Map<String, Any?> {
        val d = AreaDetail.byKey(detail) ?: throw UsageError("--detail must be one of ${AreaDetail.entries.joinToString { it.key }}")
        val km = radii.split(',').map { it.trim().toDoubleOrNull()?.takeIf { r -> r > 0 } ?: throw UsageError("--radii must be kilometres, as 5,20") }
        val areas = Areas.load()
        val (w, s, e, n) = (areas[name] ?: throw UsageError(Areas.unknownAreaMessage(name, areas))).bbox
        val centre = when {
            at != null -> at!!.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 }?.let { (lat, lon) -> AreaPoint(lat, lon) } ?: throw UsageError("--at must be lat,lon")
            name == "rainier" -> TABLE_CENTRE
            else -> AreaPoint((s + n) / 2, (w + e) / 2)
        }
        return linkedMapOf(
            "area" to name, "detail" to d.key, "centre" to listOf(centre.lat, centre.lon),
            "circles" to km.map { linkedMapOf<String, Any?>("radiusKm" to it) + layers(Blocks.wanted(listOf(AreaAsk.of(AreaOfInterest.around(centre, it * 1000).at(d))))) },
            "bytesFrom" to "AreaManifest.estimate, fixed means per route and zoom; nothing fetched",
        )
    }

    private fun syntheticReport(): Map<String, Any?> {
        fun <T> timed(f: () -> T): Pair<T, Double> { val t0 = System.nanoTime(); val v = f(); return v to (System.nanoTime() - t0) / 1_000_000.0 }
        val country = Countries.all.filter { it.south >= -AreaOfInterest.MAX_LAT }.maxBy { TileCover.polygon(it.rings, it.toleranceM, 8).size }
        val ask = AreaAsk.of(AreaOfInterest(AreaShape.Polygon(country.rings, country.toleranceM), 8, 15, country.name))
        val (wanted, coldMs) = timed { Blocks.wanted(listOf(ask)) }
        val (_, warmMs) = timed { Blocks.wanted(listOf(ask)) }
        val (needs, planMs) = timed { BlockPlan(wanted, 1, 0, { emptyList() }, { SourceOffer("synthetic") }).toFetch().count() }
        return linkedMapOf(
            "country" to country.name, "wantedMs" to coldMs, "warmMs" to warmMs, "budgetMs" to 1000, "withinBudget" to (coldMs < 1000),
            "planMs" to planMs, "needs" to needs, "wanted" to layers(wanted),
        )
    }

    private companion object {
        /** The centre of the circles in proposal 0089's Question 2 table. */
        val TABLE_CENTRE = AreaPoint(46.85, -121.76)
    }
}
