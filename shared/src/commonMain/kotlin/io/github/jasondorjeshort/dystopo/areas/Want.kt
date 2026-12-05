package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.packs.Sha256
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import kotlin.random.Random

/**
 * T444 (ADR 0079 item 1; the want's specification, `docs/design/proposals/0079-the-want-record-specification.md` §2):
 * why a want is wanted, strongest first. [USER] and [TRIP] (a saved trip's corridor) sit under "Your areas", [ROADS]
 * (T434's rows) and [VIEW] (a sky view's kept read) under "Downloaded by the app" ([heading], ADR 0075). [NAVIGATION], the
 * stretch ahead while navigating, is the same type in memory and is never written.
 */
enum class AskReason(val key: String) {
    USER("user"),
    TRIP("trip"),
    ROADS("roads"),
    VIEW("view"),
    NAVIGATION("navigation");

    val heading: WantHeading get() = if (this == USER || this == TRIP) WantHeading.YOUR_AREAS else WantHeading.BY_THE_APP

    /** Written to the store: every reason but [NAVIGATION]. */
    val stored: Boolean get() = this != NAVIGATION

    companion object {
        /** The stored reason named [key], or null for one this build does not read (the want is then kept opaque). */
        fun byKey(key: String?): AskReason? = entries.firstOrNull { it.stored && it.key == key }
    }
}

/** T444: the two headings of the Offline maps list (ADR 0075); the words are the app's. */
enum class WantHeading { YOUR_AREAS, BY_THE_APP }

/**
 * T444: one ask of a want: its [reason], the trip of a [AskReason.TRIP] ask ([tripId]), the sky view of a [AskReason.VIEW]
 * ask ([view]: [VIEW_HORIZON], [VIEW_VIEWSHED], [VIEW_PANORAMA], or null when the record's name named none). JSON
 * `{"reason": "trip", "tripId": "t4c1"}`, `{"reason": "view", "kind": "horizon"}`; [extra] keeps keys this build does not
 * know. Two asks are the same ask ([sameAs]) by reason, trip and view.
 */
data class Ask(val reason: AskReason, val tripId: String? = null, val view: String? = null, val extra: Map<String, Any?> = emptyMap()) {
    init {
        require(reason != AskReason.TRIP || !tripId.isNullOrEmpty()) { "a trip ask needs its tripId" }
    }

    fun sameAs(o: Ask): Boolean = reason == o.reason && tripId == o.tripId && view == o.view

    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("reason" to reason.key).also { m ->
        tripId?.let { m["tripId"] = it }
        view?.let { m["kind"] = it }
        m.putAll(extra)
    }

    companion object {
        val USER = Ask(AskReason.USER)
        val NAVIGATION = Ask(AskReason.NAVIGATION)
        const val VIEW_HORIZON = "horizon"
        const val VIEW_VIEWSHED = "viewshed"
        const val VIEW_PANORAMA = "panorama"

        fun trip(tripId: String) = Ask(AskReason.TRIP, tripId = tripId)
        fun view(kind: String?) = Ask(AskReason.VIEW, view = kind)
        fun roads() = Ask(AskReason.ROADS)

        private val KEYS = setOf("reason", "tripId", "kind")

        /** Throws [NeedsNewerApp] for a reason this build does not read, [IllegalArgumentException] for a trip without its id. */
        fun parse(m: Map<String, Any?>): Ask {
            val key = m["reason"] as? String
            val reason = AskReason.byKey(key) ?: throw NeedsNewerApp("ask reason '$key' is not one this app reads")
            return Ask(reason, m["tripId"] as? String, m["kind"] as? String, m.filterKeys { it !in KEYS })
        }
    }
}

/**
 * T444: a want's flags. [keep] false is today's unpinned "May be cleared": listed, asking nothing of the union. [routing] and
 * [search] are T444b's to read; [off] a pack's want switched off (T342); [released] a pack kept while another want is drawn
 * from it (spec §5, pass 4); [contours] the download makes contour tiles (T170). [unknown] flags are kept and written back.
 */
data class WantFlags(
    val keep: Boolean = true,
    val routing: Boolean = true,
    val search: Boolean = true,
    val off: Boolean = false,
    val released: Boolean = false,
    val contours: Boolean = false,
    val unknown: Map<String, Any?> = emptyMap(),
) {
    /** `keep`, `routing` and `search` always; the others only when set; unknown ones after. */
    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("keep" to keep, "routing" to routing, "search" to search).also { m ->
        if (off) m["off"] = true
        if (released) m["released"] = true
        if (contours) m["contours"] = true
        m.putAll(unknown)
    }

    companion object {
        private val KEYS = setOf("keep", "routing", "search", "off", "released", "contours")

        fun parse(m: Map<String, Any?>?): WantFlags {
            val f = m.orEmpty()
            return WantFlags(f["keep"] != false, f["routing"] != false, f["search"] != false, f["off"] == true, f["released"] == true, f["contours"] == true, f.filterKeys { it !in KEYS })
        }
    }
}

/**
 * T444 (spec §1): the zoom triple of a want with an area form (JSON `area`), stored verbatim: what the content id is made of
 * ([AreaOfInterest.id]). [demMaxZoom] is written only when set and is below [maxZoom] (a cap at or past it is read as none,
 * as [AreaOfInterest.parse] reads it).
 */
data class ZoomTriple(val minZoom: Int, val maxZoom: Int, val demMaxZoom: Int? = null) {
    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("minZoom" to minZoom, "maxZoom" to maxZoom).also { if (demMaxZoom != null) it["demMaxZoom"] = demMaxZoom }

    companion object {
        fun of(a: AreaOfInterest) = ZoomTriple(a.minZoom, a.maxZoom, a.demMaxZoom)

        fun parse(m: Map<String, Any?>): ZoomTriple {
            fun int(k: String): Int? = when (val v = m[k]) {
                null -> null
                is Number -> v.toInt()
                else -> throw IllegalArgumentException("$k must be an integer")
            }
            val lo = int("minZoom") ?: throw IllegalArgumentException("area without minZoom")
            val hi = int("maxZoom") ?: throw IllegalArgumentException("area without maxZoom")
            return ZoomTriple(lo, hi, int("demMaxZoom")?.takeIf { it < hi })
        }
    }
}

/**
 * T444 (spec §1): the depth of each of ADR 0079's two layers, [ELEVATION] (`max`) and [MAP] (`min`, `max`). For a want with
 * an area form it is derived from the triple at every read ([of]; the triple wins) and written for other readers; a pack
 * found by its file, which has no triple, stores it (the archives' zooms).
 */
data class WantDepths(val elevationMax: Int?, val mapMin: Int?, val mapMax: Int?) {
    fun json(): Map<String, Any?> = linkedMapOf<String, Any?>().also { m ->
        if (elevationMax != null) m[ELEVATION] = linkedMapOf("max" to elevationMax)
        if (mapMin != null && mapMax != null) m[MAP] = linkedMapOf("min" to mapMin, "max" to mapMax)
    }

    /** The deepest zoom of either layer; -1 for none. */
    val maxZoom: Int get() = maxOf(elevationMax ?: -1, mapMax ?: -1)

    companion object {
        const val ELEVATION = "elevation"
        const val MAP = "map"
        val LAYERS = listOf(ELEVATION, MAP)

        /** The peak read's form (`OnlinePeaks.isPeakArea` in the app: to z12 with the elevation capped at z0). */
        const val PEAK_MAX_ZOOM = 12

        /** The kept peak read's form: it fetches no elevation, so its depths have none (the rule keys on the form, not the ask). */
        fun isPeakForm(t: ZoomTriple): Boolean = t.maxZoom == PEAK_MAX_ZOOM && t.demMaxZoom == 0

        /**
         * T444h: the roads form, z7 alone ([RoadsLayer.roadsOnly]: a country's roads row, T434, and a "Main roads only" area,
         * T449's [AreaDetail.ROADS]): its manifest holds the vector tiles alone, with no margin and nothing made from elevation
         * (`AreaDownload.localManifest`), so its depths have no `elevation`.
         */
        fun isRoadsForm(t: ZoomTriple): Boolean = t.minZoom == RoadsLayer.ZOOM && t.maxZoom == RoadsLayer.ZOOM

        /**
         * The table (spec §1): `map` is `minZoom` to the lesser of `maxZoom` and [osmMax], none when `minZoom` is past it;
         * `elevation.max` is `demMaxZoom`, or `maxZoom` without one (the source clamps it, [AreaOfInterest.demZooms]); the
         * peak form and the roads form (T444h, [isRoadsForm]) have no `elevation`.
         */
        fun of(t: ZoomTriple, osmMax: Int = AreaManifest.OSM_MAX_ZOOM): WantDepths {
            val mapOn = t.minZoom <= osmMax
            return WantDepths(
                elevationMax = if (isPeakForm(t) || isRoadsForm(t)) null else t.demMaxZoom ?: t.maxZoom,
                mapMin = if (mapOn) t.minZoom else null,
                mapMax = if (mapOn) minOf(t.maxZoom, osmMax) else null,
            )
        }

        /** The reading order's third step: every layer name is one this build reads, else [NeedsNewerApp]. */
        fun checkLayers(m: Map<*, *>?) {
            for (k in m.orEmpty().keys) if (k !in LAYERS) throw NeedsNewerApp("layer '$k' is not one this app reads")
        }

        fun parse(m: Map<*, *>?): WantDepths {
            checkLayers(m)
            fun int(layer: String, k: String): Int? = ((m?.get(layer) as? Map<*, *>)?.get(k) as? Number)?.toInt()
            return WantDepths(int(ELEVATION, "max"), int(MAP, "min"), int(MAP, "max"))
        }
    }
}

/**
 * T444 (spec §6, "an edit holds before it releases"): the shape and triple a want held whole before an edit, kept in
 * `progress.holding` until the edit completes (cleared) or is reverted (the want returns to it); the union takes both.
 * [deferred]: the user chose Later (today's `Raise.deferred`). JSON: `{"shape": {...}, "area": {...}, "deferred": true}`,
 * `shape` left out when it is the want's own (a change of zooms alone, today's raise).
 */
data class Holding(val shape: AreaShape, val zooms: ZoomTriple, val deferred: Boolean = false, val contentId: String? = null) {
    fun area(name: String?): AreaOfInterest = AreaOfInterest(shape, zooms.minZoom, zooms.maxZoom, name, zooms.demMaxZoom)

    /** The held content's id: as stored ([contentId], the want's before the edit), else computed from the held form. */
    val id: String get() = contentId ?: area(null).id

    fun json(wantShape: AreaShape?): Map<String, Any?> = linkedMapOf<String, Any?>().also { m ->
        if (shape != wantShape) m["shape"] = Want.shapeJson(shape)
        m["area"] = zooms.json()
        contentId?.let { m["contentId"] = it }
        if (deferred) m["deferred"] = true
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun parse(m: Map<String, Any?>, wantShape: AreaShape?): Holding {
            val zooms = ZoomTriple.parse(m["area"] as? Map<String, Any?> ?: throw IllegalArgumentException("holding without area"))
            val shape = (m["shape"] as? Map<String, Any?>)?.let { Want.parseShape(it) } ?: wantShape ?: throw IllegalArgumentException("holding without shape")
            return Holding(shape, zooms, m["deferred"] == true, m["contentId"] as? String)
        }
    }
}

/**
 * T444 (ADR 0079 item 1 as amended; the want's specification §1 and §2, pass 1): what the user or the app asked for. Pure and
 * unused by the app until T444c swaps the store. Not `HeldHere.Want` (an ask of the chip and the card), which T445 renames.
 *
 * One stored want (`files/areas/wants.json`, [WantStore]; a key not listed is kept in [extra] and written back):
 * ```
 * {"id": "w3f9c2a7b1e04d5a6", "version": 1, "name": "Rainier", "createdAt": 1764700000000,
 *  "asks": [{"reason": "user"}, {"reason": "trip", "tripId": "t4c1"}], "contentId": "a1b2c3d4e5f607182",
 *  "shape": {"kind": "polygon", "rings": [[[-121.9, 46.7], ...]], "bufferM": 0.0},
 *  "area": {"minZoom": 8, "maxZoom": 14, "demMaxZoom": 13},
 *  "depths": {"elevation": {"max": 13}, "map": {"min": 8, "max": 14}},
 *  "flags": {"keep": true, "routing": true, "search": true},
 *  "bounds": [w, s, e, n], "maxZoom": 14, "progress": {"state": "done", "bytes": 0, "versions": {}}}
 * ```
 * Four kinds share the type:
 * - **an area want** ([shape] and [zooms]): its content id is stored ([storedContentId], written as `contentId`): the record's
 *   own `id` at the import, [AreaOfInterest.id] of the form the editor produced at a creation or an edit, so the ids of
 *   today's records, manifests, the server and the peers come back unchanged (spec §2 as corrected by T444: recomputed from
 *   the stored shape it is not today's id for most circles and corridors, whose rings the record keeps at 7 decimals while
 *   the id rounds to 6); [depths] derived from the triple;
 * - **a pack found by its file** ([pack], a box [shape], [storedDepths], no triple): keyed by [pack], no content id (spec §2);
 *   a pack with a record has its triple and is an area want with [pack] set;
 * - **an opaque record** ([record]: a record this build or v0.1.53 keeps opaque, or an adopted stub): pinned by its record-level
 *   `bounds` and `zooms` ([pinBox]); its content id is the record's `id`;
 * - **an opaque want** ([opaque]: a want this build cannot read, by the reading order version, `shape.kind`, the layer names,
 *   each ask's reason, then the fields; ADR 0041 §2): written back unchanged, pinned by its `bounds` and `maxZoom`.
 *
 * [id] is the local id (L1: `w` plus 16 hex from a random source the caller hands in, [WantIds]), the row's handle, unchanged
 * by an edit, never sent or served. A want with neither a triple nor a pack (the reserved `region` shape, T447b) would get a
 * `c` content id ([contentId]); `w`, `a` and `c` cannot collide. [progress] is fetching state, none of it what was asked
 * (`state`, `source`, the sizes, `error`, `versions`, `cursor`, `cancelled`, `autoResume`, `parts`, and every record key the
 * migration does not map), with [holding] written into it as `holding`.
 */
data class Want(
    val id: String,
    val name: String,
    val createdAt: Long,
    val asks: List<Ask>,
    val shape: AreaShape? = null,
    val zooms: ZoomTriple? = null,
    val storedDepths: WantDepths? = null,
    val flags: WantFlags = WantFlags(),
    val pack: String? = null,
    val progress: Map<String, Any?> = emptyMap(),
    val holding: Holding? = null,
    val storedContentId: String? = null,
    val record: Map<String, Any?>? = null,
    val opaque: Opaque? = null,
    val extra: Map<String, Any?> = emptyMap(),
) {
    /** An unreadable want's JSON, written back unchanged, and the sentence that refused it. */
    data class Opaque(val raw: Map<String, Any?>, val reason: String)

    /** The area form: the stored shape at the stored triple, named [name]; null for a pack found by its file or an opaque want. */
    val area: AreaOfInterest? by lazy { if (shape != null && zooms != null) AreaOfInterest(shape, zooms.minZoom, zooms.maxZoom, name, zooms.demMaxZoom) else null }

    /** What the want held whole before an edit ([holding]) as an area, or null. */
    val heldArea: AreaOfInterest? get() = holding?.area(name)

    /** The depth per layer: from the triple when there is one (the triple wins), else as stored. */
    val depths: WantDepths? get() = zooms?.let { WantDepths.of(it) } ?: storedDepths

    /** A record or a want this build keeps opaque. */
    val isOpaque: Boolean get() = opaque != null || record != null

    /** The rectangle holding the want, and its held shape while an edit runs: always written, so any reader can pin a box. */
    val bounds: PackBounds
        get() {
            area?.let { a -> return heldArea?.let { a.bounds.union(it.bounds) } ?: a.bounds }
            shape?.let { return AreaOfInterest(it, 0, 0).bounds }
            return boundsOf((record ?: opaque?.raw)?.get("bounds")) ?: PackBounds(0.0, 0.0, 0.0, 0.0)
        }

    /** The deepest zoom the want asks or holds: always written with [bounds]. */
    val maxZoom: Int
        get() {
            zooms?.let { return maxOf(it.maxZoom, holding?.zooms?.maxZoom ?: 0) }
            storedDepths?.let { return it.maxZoom }
            return pinBox()?.maxZoom ?: (opaque?.raw?.get("maxZoom") as? Number)?.toInt() ?: 0
        }

    /**
     * The content id (spec §2 as corrected by T444): stored ([storedContentId]), and computed from the shape and triple only
     * where none was stored (a want made in memory: [AreaOfInterest.id]); an opaque record's `id`; `c` plus 16 hex of the
     * SHA-256 of the shape and depths for a want with neither a triple nor a pack. Null for a pack found by its file (keyed by
     * [pack]) and for an opaque want.
     */
    val contentId: String?
        get() = when {
            opaque != null -> null
            record != null -> record["id"] as? String
            area != null -> storedContentId ?: area!!.id
            pack != null -> null
            shape != null && depths != null -> CONTENT_PREFIX + Sha256.hex((MiniJson.encode(shapeJson(shape)) + "|" + MiniJson.encode(depths!!.json())).encodeToByteArray()).take(16)
            else -> null
        }

    /** The strongest ask (the row's heading is its), or null for an opaque want. */
    val strongest: Ask? get() = asks.minByOrNull { it.reason.ordinal }

    val heading: WantHeading? get() = strongest?.reason?.heading

    /**
     * T444h: of the roads form ([WantDepths.isRoadsForm], z7 alone: a roads row or a "Main roads only" area), not a pack's, not
     * opaque. Its cells take no margin and no pack's coverage is subtracted from them ([WantUnion]): a roads row keeps every
     * z7 tile of its country, a map's too (`AreaDownload.fetchTile`), as B reads the rows' tiles alone.
     */
    val roadsOnly: Boolean get() = pack == null && !isOpaque && zooms?.let { WantDepths.isRoadsForm(it) } == true

    /**
     * T444h: asked only by T434's roads rows ([AskReason.ROADS]). Such a want writes no stub ([WantStubs.stubbed]; the
     * coordinator's choice of 2026-12-05: a stub would pin a whole country's box at every depth in a downgraded build, so that
     * build loses the row instead, about 28 MB a country to fetch again), so the import's removal of a want whose stub a
     * downgraded build dropped never removes it.
     */
    val roadsAskedOnly: Boolean get() = asks.isNotEmpty() && asks.all { it.reason == AskReason.ROADS }

    /** Asked only by sky views (its map tiles are filed under the view's route until T444b, spec §6). */
    val viewOnly: Boolean get() = asks.isNotEmpty() && asks.all { it.reason == AskReason.VIEW }

    /** The first trip ask's trip (the record view's `tripId`; spec §7, "one trip shown"). */
    val tripId: String? get() = asks.firstOrNull { it.reason == AskReason.TRIP }?.tripId

    /** Per source (cache key) the content versions its tiles were fetched at (`progress.versions`). */
    val versions: Map<String, Map<String, String>> get() = versionsOf(progress["versions"])

    /**
     * The box an opaque record or an opaque want is pinned by: a record's `bounds` and `zooms` (as the app's `opaqueOf` reads
     * them, from z8 to z15 by default), a want's `bounds` from z8 (or its `maxZoom` when shallower) to its `maxZoom`; null for
     * any other want or a box that cannot be one.
     */
    fun pinBox(): AreaOfInterest? {
        val raw = record ?: opaque?.raw ?: return null
        val b = boundsOf(raw["bounds"]) ?: return null
        val lo: Int
        val hi: Int
        if (record != null) {
            val z = (raw["zooms"] as? List<*>)?.map { (it as? Number)?.toInt() }
            lo = (z?.getOrNull(0) ?: 8).coerceIn(0, AreaOfInterest.MAX_ZOOM)
            hi = (z?.getOrNull(1) ?: 15).coerceIn(lo, AreaOfInterest.MAX_ZOOM)
        } else {
            hi = ((raw["maxZoom"] as? Number)?.toInt() ?: 15).coerceIn(0, AreaOfInterest.MAX_ZOOM)
            lo = minOf(8, hi)
        }
        return runCatching { AreaOfInterest(AreaShape.Box(b.minLon, b.minLat, b.maxLon, b.maxLat), lo, hi, name) }.getOrNull()
    }

    fun withAsk(a: Ask): Want = if (asks.any { it.sameAs(a) }) this else copy(asks = asks + a)

    /** This want with one ask the same as [a] taken away (the first). */
    fun withoutAsk(a: Ask): Want {
        val i = asks.indexOfFirst { it.sameAs(a) }
        return if (i < 0) this else copy(asks = asks.filterIndexed { k, _ -> k != i })
    }

    /**
     * Spec §6: an edit in place to [target]'s shape and triple, keeping what was held (and its content id) in [holding]; a
     * second edit replaces the target only (one holding, the first original kept); an edit back to the held shape and triple
     * (or to the held id) is a [reverted]. The content id becomes [newContentId]: [AreaOfInterest.id] of the form the editor
     * produced, or the id a record from an old build carries.
     */
    fun edited(target: AreaOfInterest, newContentId: String = target.id): Want {
        val held = holding ?: Holding(shape ?: target.shape, zooms ?: ZoomTriple.of(target), contentId = contentId)
        if ((target.shape == held.shape && ZoomTriple.of(target) == held.zooms) || newContentId == held.contentId) return reverted()
        if (target.shape == shape && ZoomTriple.of(target) == zooms) return this
        return copy(shape = target.shape, zooms = ZoomTriple.of(target), holding = held, storedContentId = newContentId)
    }

    /** Spec §6: the edit completed: [holding] cleared (the difference released by the caller). */
    fun completed(): Want = if (holding == null) this else copy(holding = null)

    /** Spec §6: the edit reverted: back to the held shape and triple, what was fetched beyond it released by the caller. */
    fun reverted(): Want = holding?.let { copy(shape = it.shape, zooms = it.zooms, holding = null, storedContentId = it.id) } ?: this

    fun json(): Map<String, Any?> {
        opaque?.let { return it.raw }
        val m = linkedMapOf<String, Any?>(
            "id" to id, "version" to VERSION, "name" to name, "createdAt" to createdAt,
            "asks" to asks.filter { it.reason.stored }.map { it.json() },
        )
        if (record == null && area != null) m["contentId"] = contentId
        shape?.let { m["shape"] = shapeJson(it) }
        zooms?.let { m["area"] = it.json() }
        depths?.let { m["depths"] = it.json() }
        record?.let { m["record"] = it }
        m["flags"] = flags.json()
        pack?.let { m["pack"] = it }
        m["bounds"] = bounds.toList()
        m["maxZoom"] = maxZoom
        val p = LinkedHashMap(progress)
        holding?.let { p["holding"] = it.json(shape) }
        if (p.isNotEmpty()) m["progress"] = p
        m.putAll(extra)
        return m
    }

    companion object {
        /** The store's want version this build writes and reads. */
        const val VERSION = 1

        /** The reserved shape kind of a named region (a shipped mask's id), refused until T447b. */
        const val KIND_REGION = "region"

        /** The prefix of a content id made from a shape and depths (no triple). */
        const val CONTENT_PREFIX = "c"

        private val KEYS = setOf("id", "version", "name", "createdAt", "asks", "shape", "area", "depths", "record", "flags", "pack", "bounds", "maxZoom", "progress", "contentId")
        private val AREA_KEYS = setOf("minZoom", "maxZoom", "demMaxZoom", "name")

        /** [shape] as [AreaOfInterest.json] writes it (its keys and rounding), without the zooms and the name. */
        fun shapeJson(shape: AreaShape): Map<String, Any?> = AreaOfInterest(shape, 0, 0).json().filterKeys { it !in AREA_KEYS }

        /** A shape from its JSON ([shapeJson]); [NeedsNewerApp] for a kind this build does not read (`region` included). */
        fun parseShape(m: Map<String, Any?>): AreaShape {
            checkKind(m)
            return AreaOfInterest.parse(m.filterKeys { it !in AREA_KEYS } + mapOf("minZoom" to 0L, "maxZoom" to 0L)).shape
        }

        private fun checkKind(shape: Map<String, Any?>) {
            val kind = shape["kind"] as? String
            if (kind == KIND_REGION) throw NeedsNewerApp("shape kind '$KIND_REGION' is reserved until named regions are built")
            if (kind !in AreaShape.KINDS) throw NeedsNewerApp("shape kind '$kind' is not one this app reads")
        }

        /**
         * Reads one want by the reading order (version, `shape.kind`, the layer names, each ask's reason, then the fields); a
         * want failing any of them is kept opaque ([opaqueOf]) when it has an id and bounds to pin it by; else this throws.
         */
        fun parse(m: Map<String, Any?>): Want = try {
            read(m)
        } catch (e: IllegalArgumentException) {
            opaqueOf(m, e.message ?: "unreadable")
        } catch (e: ClassCastException) {
            opaqueOf(m, "unreadable: ${e.message}")
        }

        fun parse(json: String): Want = parse(MiniJson.parseObject(json))

        /** [m] kept as it is, pinned by its `bounds` and `maxZoom`; throws when it has no id or bounds. */
        fun opaqueOf(m: Map<String, Any?>, reason: String): Want {
            val id = m["id"] as? String ?: throw IllegalArgumentException("want without id")
            boundsOf(m["bounds"]) ?: throw IllegalArgumentException("want $id without bounds")
            return Want(
                id = id, name = m["name"] as? String ?: id, createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, asks = emptyList(),
                flags = WantFlags(keep = (m["flags"] as? Map<*, *>)?.get("keep") != false), opaque = Opaque(m, reason),
            )
        }

        @Suppress("UNCHECKED_CAST")
        private fun read(m: Map<String, Any?>): Want {
            val version = (m["version"] as? Number)?.toInt() ?: 1
            if (version > VERSION) throw NeedsNewerApp("want version $version is newer than this app reads ($VERSION)")
            val shapeMap = m["shape"] as? Map<String, Any?>
            shapeMap?.let { checkKind(it) }
            WantDepths.checkLayers(m["depths"] as? Map<*, *>)
            val asks = (m["asks"] as? List<*> ?: throw IllegalArgumentException("want without asks")).map { Ask.parse(it as Map<String, Any?>) }
            val id = m["id"] as? String ?: throw IllegalArgumentException("want without id")
            require(asks.isNotEmpty()) { "want $id without asks" }
            val record = m["record"] as? Map<String, Any?>
            require(shapeMap != null || record != null) { "want $id without shape" }
            val name = m["name"] as? String ?: id
            val triple = (m["area"] as? Map<String, Any?>)?.let { ZoomTriple.parse(it) }
            val shape = shapeMap?.let { parseShape(it) }
            // The triple as the area form reads it (a cap at or past maxZoom read as none), validated with the shape.
            val zooms = if (shape != null && triple != null) ZoomTriple.of(AreaOfInterest(shape, triple.minZoom, triple.maxZoom, name).withZooms(triple.minZoom, triple.maxZoom, triple.demMaxZoom)) else null
            val progressRaw = (m["progress"] as? Map<String, Any?>).orEmpty()
            val holding = (progressRaw["holding"] as? Map<String, Any?>)?.let { Holding.parse(it, shape) }
            return Want(
                id = id, name = name, createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, asks = asks,
                shape = shape, zooms = zooms, storedDepths = if (zooms == null && m["depths"] != null) WantDepths.parse(m["depths"] as? Map<*, *>) else null,
                flags = WantFlags.parse(m["flags"] as? Map<String, Any?>), pack = m["pack"] as? String,
                progress = LinkedHashMap(progressRaw).apply { remove("holding") }, holding = holding,
                storedContentId = if (zooms != null) m["contentId"] as? String else null,
                record = record, extra = m.filterKeys { it !in KEYS },
            )
        }

        /** Four numbers as a box, or null. */
        fun boundsOf(v: Any?): PackBounds? {
            val b = (v as? List<*>)?.map { (it as? Number)?.toDouble() } ?: return null
            if (b.size != 4 || b.any { it == null }) return null
            return PackBounds(b[0]!!, b[1]!!, b[2]!!, b[3]!!)
        }

        /** Source key to content name to version, as records and `progress` write them. */
        fun versionsOf(v: Any?): Map<String, Map<String, String>> = (v as? Map<*, *>).orEmpty().mapNotNull { (k, names) ->
            if (k !is String || names !is Map<*, *>) null else k to names.mapNotNull { (n, ver) -> if (n is String && ver is String) n to ver else null }.toMap()
        }.toMap()
    }
}

/**
 * T444 (spec §3): the store, `files/areas/wants.json`: `{"version": 1, "saveCount": N, "wants": [...], "unreadable": [...]}`.
 * [saveCount] counts the store's saves; the stubs carry the same count ([WantStubs]), so an import tells a stub older than the
 * store from one that is not (spec §3, the orphan-stub rule). [unreadable] holds entries without even an id or bounds.
 */
data class WantStore(val wants: List<Want> = emptyList(), val unreadable: List<Map<String, Any?>> = emptyList(), val saveCount: Long = 0) {
    fun json(): Map<String, Any?> = linkedMapOf("version" to VERSION, "saveCount" to saveCount, "wants" to wants.map { it.json() }, "unreadable" to unreadable)

    fun encode(): String = MiniJson.encode(json())

    companion object {
        const val VERSION = 1
        const val FILE = "wants.json"

        /** Reads the store; throws [IllegalArgumentException] when the text is not a JSON object (a truncated file). */
        @Suppress("UNCHECKED_CAST")
        fun decode(text: String): WantStore {
            val doc = MiniJson.parseObject(text)
            val wants = ArrayList<Want>()
            val bad = ArrayList<Map<String, Any?>>()
            for (e in (doc["wants"] as? List<*>).orEmpty()) {
                val m = e as? Map<String, Any?> ?: continue
                runCatching { Want.parse(m) }.onSuccess { wants += it }.onFailure { bad += m }
            }
            bad += (doc["unreadable"] as? List<*>).orEmpty().mapNotNull { it as? Map<String, Any?> }
            return WantStore(wants, bad, (doc["saveCount"] as? Number)?.toLong() ?: 0L)
        }
    }
}

/** T444 (spec §2, L1): local ids, `w` plus 16 hex from a random source the caller hands in, redrawn on a collision. */
object WantIds {
    const val PREFIX = "w"
    private const val MAX_DRAWS = 64

    fun next(random: Random, taken: (String) -> Boolean): String {
        repeat(MAX_DRAWS) {
            val id = PREFIX + random.nextLong().toULong().toString(16).padStart(16, '0')
            if (!taken(id)) return id
        }
        throw IllegalStateException("no free want id in $MAX_DRAWS draws")
    }
}

/**
 * T444 (spec §2 and §6): the asks' rules over a list of wants, pure. **One want per content id, several asks**: asking for
 * content already wanted adds the ask and fetches nothing; a removal takes one ask away and the want goes with the last; a
 * pack's own want is outside the rule (keyed by its pack). **An edit** keeps the local id for the user: by the want's only ask
 * it is in place with [Holding]; with other asks, a user's edit moves the others to a new want holding the old content, an
 * app's edit moves that ask alone to the want of the new content or a new one; an edit into content another want has is
 * refused ([DETAIL_TAKEN]) where that want has a user ask and otherwise takes its asks, and the other goes.
 */
class WantSet(val wants: List<Want>) {
    /** One change: the new [set], the want acted on ([want], null when it went), whether new content must be fetched. */
    class Change(val set: WantSet, val want: Want?, val fetches: Boolean = false, val removed: List<Want> = emptyList(), val added: List<Want> = emptyList(), val refused: String? = null)

    fun byId(id: String): Want? = wants.firstOrNull { it.id == id }

    /** The want of [contentId] outside the packs (one per content). */
    fun byContent(contentId: String): Want? = wants.firstOrNull { it.pack == null && it.contentId == contentId }

    fun byPack(name: String): Want? = wants.firstOrNull { it.pack == name }

    /** The wants a trip asks for (its corridor; `TripCorridors.reconcile` compares their content ids). */
    fun ofTrip(tripId: String): List<Want> = wants.filter { w -> w.asks.any { it.reason == AskReason.TRIP && it.tripId == tripId } }

    fun newId(random: Random): String = WantIds.next(random) { id -> wants.any { it.id == id } }

    private fun replaced(old: Want, new: Want?): WantSet = WantSet(wants.mapNotNull { if (it.id == old.id) new else it })

    /** [ask] for [area]: joins the want of its content (nothing to fetch) or makes one. */
    fun ask(area: AreaOfInterest, ask: Ask, random: Random, now: Long, name: String? = null, flags: WantFlags = WantFlags()): Change {
        byContent(area.id)?.let { w ->
            val joined = w.withAsk(ask)
            return Change(if (joined === w) this else replaced(w, joined), joined, fetches = false)
        }
        val w = Want(newId(random), name ?: area.name ?: area.id, now, listOf(ask), area.shape, ZoomTriple.of(area), flags = flags, storedContentId = area.id)
        return Change(WantSet(wants + w), w, fetches = true, added = listOf(w))
    }

    /** One ask the same as [ask] taken from want [localId]; the want goes with its last ask. */
    fun removeAsk(localId: String, ask: Ask): Change {
        val w = byId(localId) ?: return Change(this, null)
        val left = w.withoutAsk(ask)
        if (left.asks.isEmpty()) return Change(replaced(w, null), null, removed = listOf(w))
        return Change(replaced(w, left), left)
    }

    /** `TripCorridors.release`: the trip's asks taken from every want, by [tripId] alone; wants left with none go. */
    fun releaseTrip(tripId: String): Change {
        val removed = ArrayList<Want>()
        val out = wants.mapNotNull { w ->
            val left = w.copy(asks = w.asks.filterNot { it.reason == AskReason.TRIP && it.tripId == tripId })
            when {
                left.asks.size == w.asks.size -> w
                left.asks.isEmpty() -> { removed += w; null }
                else -> left
            }
        }
        return Change(WantSet(out), null, removed = removed)
    }

    /**
     * Want [localId] edited by [by] to [target]'s shape and triple (spec §2, "An edit"). [Change.refused] is [DETAIL_TAKEN] and
     * the set unchanged when the new content is another want's with a user ask.
     */
    fun edit(localId: String, target: AreaOfInterest, by: Ask, random: Random, now: Long): Change {
        val w = byId(localId) ?: return Change(this, null)
        if (w.contentId == target.id && w.holding == null) return Change(this, w)
        val other = byContent(target.id)?.takeIf { it.id != w.id }
        val sole = w.asks.all { it.sameAs(by) }
        if (!sole && by.reason != AskReason.USER) {
            // An app's edit with others asking: that ask moves to the want of the new content, or a new one.
            val kept = w.withoutAsk(by)
            if (other != null) {
                val joined = other.withAsk(by)
                return Change(replaced(w, kept).replaced(other, joined), joined, fetches = false)
            }
            val moved = Want(newId(random), w.name, now, listOf(by), target.shape, ZoomTriple.of(target), flags = w.flags, storedContentId = target.id)
            return Change(WantSet(replaced(w, kept).wants + moved), moved, fetches = true, added = listOf(moved))
        }
        if (other != null && other.asks.any { it.reason == AskReason.USER }) return Change(this, w, refused = DETAIL_TAKEN)
        var set = this
        val added = ArrayList<Want>()
        val edited: Want
        if (sole) {
            edited = w.edited(target) // in place, whoever made it: the old cells held until completion
        } else {
            // A user's edit with others asking: the others move to a new want holding the old content (nothing fetched or released).
            val others = w.asks.filterNot { it.reason == AskReason.USER }
            val split = w.copy(id = set.newId(random), asks = others)
            added += split
            set = WantSet(set.wants + split)
            edited = w.copy(asks = w.asks.filter { it.reason == AskReason.USER }, shape = target.shape, zooms = ZoomTriple.of(target), progress = emptyMap(), holding = null, storedContentId = target.id)
        }
        var merged = edited
        val removed = ArrayList<Want>()
        if (other != null) { // its asks join the edited want, and it goes
            for (a in other.asks) merged = merged.withAsk(a)
            removed += other
            set = set.replaced(other, null)
        }
        return Change(set.replaced(w, merged), merged, fetches = true, removed = removed, added = added)
    }

    /** The edit of [localId] completed ([Want.completed]). */
    fun complete(localId: String): Change = byId(localId)?.let { Change(replaced(it, it.completed()), it.completed()) } ?: Change(this, null)

    /** The edit of [localId] reverted ([Want.reverted]): a cancel left to revert, or a refusal by the budget or the cap. */
    fun revert(localId: String): Change = byId(localId)?.let { Change(replaced(it, it.reverted()), it.reverted()) } ?: Change(this, null)

    companion object {
        /** Today's sentence for an edit into content the user already has (`DETAIL_TAKEN` in the app's `AreaDownload.kt`). */
        const val DETAIL_TAKEN = "This shape is already saved at that detail."
    }
}
