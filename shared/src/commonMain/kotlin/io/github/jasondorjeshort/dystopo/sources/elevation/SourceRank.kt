package io.github.jasondorjeshort.dystopo.sources.elevation

import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.sources.DataSource
import io.github.jasondorjeshort.dystopo.sources.Footprint
import io.github.jasondorjeshort.dystopo.sources.Footprints
import io.github.jasondorjeshort.dystopo.sources.SourceKind
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry
import kotlin.concurrent.Volatile
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.sign

/**
 * T446b (ADR 0079 items 9 and 10, as amended 2026-12-03): the order [BestSource] stacks its layers in, computed per output
 * cell size from the registry's `dem` fields, and the footprint gate.
 *
 * **The order**, best first, for an output cell of `c` metres ([decide]):
 * 1. the effective resolution, the larger of the source's native resolution and `c`, in steps of a factor of two
 *    ([effectiveStep]: `round(log2(max(native, c)))`, so sources within about 1.4 times of each other tie);
 * 2. bare earth (`dtm`) over a surface model (`dsm`);
 * 3. the finer native resolution;
 * 4. between two sources of one provider only, the newer end of the capture range (an open end, still capturing, is the
 *    newest);
 * 5. the id, alphabetically.
 *
 * A source's native resolution is its finest product's (`products[].resolutionM`), whichever product its reader picks at
 * the cell. Then the `priority` overrides: a pairwise `{"over": "<id>", "why": "..."}` on a `dem` entry puts that entry
 * above the other at every cell size and moves nothing else that it need not ([applyOverrides]). The read cut-offs (lidar
 * not read above 20 m cells, a national model above 30 m) are the readers' cost rule, kept apart from the order. No
 * averaging: the stack stays priority with the `NaN` fall-through and the feather ([BestSource]).
 *
 * **The gate**: a `fixed` source (its footprint covers its country, ADR 0079's amendment) is not read for a window its
 * shipped masks do not touch ([outside]); an `ongoing` source's live index (or pinned list) stays its truth. [gateOn]
 * turns the gate off for the process (`devtool render --no-footprint-gate`, the phone's `POST /online/footprint-gate`).
 */
object SourceRank {
    /** One source as the order reads it: the registry entry's fields reduced to what [decide] compares. */
    data class Entry(val id: String, val provider: String, val type: String, val resolutionM: Double, val capturedTo: String?)

    /** A `priority` override: [winner] goes above [over] at every cell size, for the reason [why]. */
    data class Override(val winner: String, val over: String, val why: String)

    /** The step of the order that decided a pair ([decidedBy]); [PRIORITY] when an override did. */
    enum class Step { RESOLUTION, TYPE, NATIVE, CAPTURE, ID, PRIORITY }

    /**
     * Today's hand order before T446b, best first, which `best-hand` keeps for one release and the order test compares
     * against: LINZ, HRDEM, 3DEP lidar, 3DEP 10 m, Kartverket, BEV, swissALTI3D, Copernicus.
     */
    val HAND_ORDER = listOf("linz-dem", "hrdem", "3dep-1m", "3dep", "kartverket-dtm", "bev-als-dtm", "swissalti3d", "copernicus")

    /** The effective resolution's step for [nativeM] at an output cell of [cellM] metres: `round(log2(max(native, cell)))`. */
    fun effectiveStep(nativeM: Double, cellM: Double): Int = floor(log2(max(nativeM, cellM)) + 0.5).toInt()

    /**
     * Compares [a] and [b] at an output cell of [cellM] metres by the order's five steps (the class comment): negative when
     * [a] goes above [b] (-1, 0 or 1), with the step that decided it. Two different ids never tie.
     */
    fun decide(a: Entry, b: Entry, cellM: Double): Pair<Int, Step> = decideRaw(a, b, cellM).let { (c, step) -> c.sign to step }

    private fun decideRaw(a: Entry, b: Entry, cellM: Double): Pair<Int, Step> {
        val sa = effectiveStep(a.resolutionM, cellM)
        val sb = effectiveStep(b.resolutionM, cellM)
        if (sa != sb) return sa.compareTo(sb) to Step.RESOLUTION
        val ta = if (a.type == "dtm") 0 else 1
        val tb = if (b.type == "dtm") 0 else 1
        if (ta != tb) return ta.compareTo(tb) to Step.TYPE
        if (a.resolutionM != b.resolutionM) return a.resolutionM.compareTo(b.resolutionM) to Step.NATIVE
        if (a.provider == b.provider && a.capturedTo != b.capturedTo) {
            // Newer first; an open end (still capturing) is the newest.
            val ya = a.capturedTo ?: "9999"
            val yb = b.capturedTo ?: "9999"
            return yb.compareTo(ya) to Step.CAPTURE
        }
        return a.id.compareTo(b.id) to Step.ID
    }

    /**
     * [entries] in the order at [cellM], best first: sorted by [decide], then [overrides] applied as constraints: a
     * source is placed when no override winner over it is still unplaced, and among those the best by [decide] goes
     * next (a topological sort that prefers the computed order), so an override moves only what it must. Throws
     * [IllegalStateException] when the overrides form a cycle.
     */
    fun order(entries: List<Entry>, overrides: List<Override>, cellM: Double): List<Entry> {
        val sorted = entries.sortedWith { a, b -> decide(a, b, cellM).first }
        return applyOverrides(sorted, overrides) { it.id }
    }

    /** [sorted] (best first) with [overrides] applied as [order] says; [idOf] names an element. */
    fun <T> applyOverrides(sorted: List<T>, overrides: List<Override>, idOf: (T) -> String): List<T> {
        val ids = sorted.map(idOf).toSet()
        val active = overrides.filter { it.winner in ids && it.over in ids }
        if (active.isEmpty()) return sorted
        val left = sorted.toMutableList()
        val placed = HashSet<String>()
        val out = ArrayList<T>(sorted.size)
        while (left.isNotEmpty()) {
            val next = left.firstOrNull { e -> active.none { it.over == idOf(e) && it.winner !in placed } }
                ?: throw IllegalStateException("priority overrides form a cycle: ${active.joinToString { "${it.winner} over ${it.over}" }}")
            left.remove(next)
            placed += idOf(next)
            out += next
        }
        return out
    }

    // ---- the registry's side ----

    /** [id]'s entry for the order: its finest product's resolution, its type, provider and capture end. */
    fun entry(source: DataSource): Entry {
        val dem = source.dem ?: throw IllegalArgumentException("'${source.id}' is not an elevation source")
        return Entry(source.id, source.provider, dem.type, dem.products.minOf { it.resolutionM }, dem.capturedTo)
    }

    /**
     * Every `priority` override in [registry] (a `dem` entry's `"priority": {"over": "<id>", "why": "<reason>"}`). Read
     * from the entry as parsed, since the registry's own fields stop at ADR 0079 item 8; a malformed one throws
     * [IllegalArgumentException], which the order test reaches on the shipped registry.
     */
    fun overrides(registry: SourceRegistry = SourceRegistry.builtIn): List<Override> =
        if (registry === SourceRegistry.builtIn) builtInOverrides else parseOverrides(registry)

    private val builtInOverrides: List<Override> by lazy { parseOverrides(SourceRegistry.builtIn) }

    private fun parseOverrides(registry: SourceRegistry): List<Override> = registry.sources.mapNotNull { s ->
        val p = s.raw["priority"] ?: return@mapNotNull null
        require(s.kind == SourceKind.DEM) { "${s.id}: priority is for elevation sources" }
        val m = p as? Map<*, *> ?: throw IllegalArgumentException("${s.id}: priority must be {\"over\": id, \"why\": text}")
        val over = m["over"] as? String ?: throw IllegalArgumentException("${s.id}: priority.over must be a source id")
        val why = (m["why"] as? String)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("${s.id}: priority.why must say why")
        require(registry[over]?.kind == SourceKind.DEM) { "${s.id}: priority.over '$over' is not an elevation source of the registry" }
        require(over != s.id) { "${s.id}: priority over itself" }
        Override(s.id, over, why)
    }

    /** The registry [ids] in the order at an output cell of [cellM] metres, best first; [withOverrides] false for the bare computed order. */
    fun order(ids: List<String>, cellM: Double, registry: SourceRegistry = SourceRegistry.builtIn, withOverrides: Boolean = true): List<String> =
        order(ids.map { entry(registry.getValue(it)) }, if (withOverrides) overrides(registry) else emptyList(), cellM).map { it.id }

    /**
     * The tie report: which step puts [a] and [b] in their order at [cellM] ([Step.PRIORITY] when an override between the
     * two decides it, else the step of [decide]), and whether [a] goes above [b].
     */
    fun decidedBy(a: String, b: String, cellM: Double, registry: SourceRegistry = SourceRegistry.builtIn): Pair<Boolean, Step> {
        overrides(registry).firstOrNull { (it.winner == a && it.over == b) || (it.winner == b && it.over == a) }?.let { return (it.winner == a) to Step.PRIORITY }
        val (c, step) = decide(entry(registry.getValue(a)), entry(registry.getValue(b)), cellM)
        return (c < 0) to step
    }

    // ---- the footprint gate (ADR 0079 item 10) ----

    /** False turns the gate off for the process: every source is read as before T446b. */
    @Volatile
    var gateOn: Boolean = true

    private val skips = SyncMap<String, Counter>()

    /** Whether the gate may skip [id]: a `fixed` source whose every product has a shipped mask. */
    fun gates(id: String, registry: SourceRegistry = SourceRegistry.builtIn): Boolean {
        val dem = registry[id]?.dem ?: return false
        return dem.lifecycle == "fixed" && dem.products.all { p -> p.footprint?.let { Footprints.byId(it) } != null }
    }

    /** [id]'s masks: one per distinct product footprint. */
    private fun masks(id: String, registry: SourceRegistry): List<Footprint> =
        registry[id]?.dem?.products.orEmpty().mapNotNull { it.footprint }.distinct().mapNotNull { Footprints.byId(it) }

    /**
     * True when the gate is on, [id] [gates] and none of its masks touches the box ([west], [south], [east], [north] in
     * degrees; a box past the antimeridian, as windows that cross it are, wraps). The masks over-state, so a skip never
     * drops data.
     */
    fun outside(id: String, west: Double, south: Double, east: Double, north: Double, registry: SourceRegistry = SourceRegistry.builtIn): Boolean {
        if (!gateOn || !gates(id, registry)) return false
        return masks(id, registry).none { touchesBox(it, west, south, east, north) }
    }

    /** True when some tile of [mask]'s zoom under the box is in the mask. */
    internal fun touchesBox(mask: Footprint, west: Double, south: Double, east: Double, north: Double): Boolean {
        val z = mask.z
        val n = 1 shl z
        val x0 = floor(WebMercator.lonToX(west, z)).toInt()
        val x1 = floor(WebMercator.lonToX(east, z)).toInt()
        val y0 = floor(WebMercator.latToY(north.coerceAtMost(85.05), z)).toInt().coerceIn(0, n - 1)
        val y1 = floor(WebMercator.latToY(south.coerceAtLeast(-85.05), z)).toInt().coerceIn(0, n - 1)
        if (x1 - x0 + 1 >= n) return (y0..y1).any { y -> (0 until n).any { x -> mask.touches(z, x, y) } }
        for (y in y0..y1) for (x in x0..x1) if (mask.touches(z, ((x % n) + n) % n, y)) return true
        return false
    }

    /** Counts one skip of [id] by the gate (for `GET /online/footprint-gate` and the reports). */
    fun countSkip(id: String) {
        skips.getOrPut(id) { Counter() }.increment()
    }

    /** Skips so far by id (sorted), since the process started. */
    fun skipCounts(): Map<String, Long> = SourceRegistry.builtIn.ids.mapNotNull { id -> skips.get(id)?.let { id to it.get() } }.toMap()

    /** The gate's state for a debug route or a report: `on`, the `fixed` ids it may skip, the skips so far. */
    fun gateJson(registry: SourceRegistry = SourceRegistry.builtIn): Map<String, Any?> = linkedMapOf(
        "on" to gateOn,
        "gates" to registry.sources.filter { it.kind == SourceKind.DEM && gates(it.id, registry) }.map { it.id },
        "skipped" to skipCounts(),
    )

    /** Each shipped mask's date (`built`, the catalogue read it came from), by mask id: `GET /holdings`' `footprints`. */
    fun footprintDates(): Map<String, String> = Footprints.ids.associateWith { Footprints.byId(it)!!.built }
}
