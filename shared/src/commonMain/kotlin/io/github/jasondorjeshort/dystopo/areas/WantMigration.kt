package io.github.jasondorjeshort.dystopo.areas

import io.github.jasondorjeshort.dystopo.boundaries.Country
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.RoadsRow
import kotlin.random.Random

/**
 * T444 (the want's specification §3 and §7): an area record as v0.1.53 and v0.1.54 write it to `files/areas/areas.json` and
 * `areas2.json`, mirrored in pure code from the app's `Areas.Record` (`app/areas/Areas.kt`) so the import and the two-way
 * view can be built and tested in `shared` before T444c swaps the store. [parse] reads as `Record.parse` does: the
 * `version`, then the area's `kind`, then the fields; a record failing any is kept opaque ([opaqueOf]: its JSON in
 * [opaque], pinned by its record-level `bounds` and `zooms`). Unlike the app's record, the download state's own objects
 * ([cursor], [autoResume], [parts]) are carried as their JSON, and keys the record does not know as [extra].
 */
data class AreaRecord(
    val id: String,
    val name: String,
    val area: AreaOfInterest,
    val createdAt: Long,
    val pinned: Boolean = true,
    val state: String = "pending",
    val source: String? = null,
    val pack: String? = null,
    val tripId: String? = null,
    val bytes: Long = 0,
    val estimateBytes: Long = 0,
    val tiles: Int = 0,
    val error: String? = null,
    val downloadMs: Long? = null,
    val versions: Map<String, Map<String, String>> = emptyMap(),
    val opaque: Map<String, Any?>? = null,
    val opaqueReason: String? = null,
    val cursor: Map<String, Any?>? = null,
    val cancelled: Boolean = false,
    val autoResume: Map<String, Any?>? = null,
    val contours: Boolean = false,
    val off: Boolean = false,
    val raise: Raise? = null,
    val parts: Map<String, Any?>? = null,
    val extra: Map<String, Any?> = emptyMap(),
) {
    /** The app's `Record.Raise`: the zooms held whole while a raise of detail waits or runs. */
    data class Raise(val minZoom: Int, val maxZoom: Int, val demMaxZoom: Int?, val deferred: Boolean) {
        fun json(): Map<String, Any?> = linkedMapOf("minZoom" to minZoom, "maxZoom" to maxZoom, "demMaxZoom" to demMaxZoom, "deferred" to deferred)

        companion object {
            fun parse(m: Map<*, *>): Raise? {
                val lo = (m["minZoom"] as? Number)?.toInt() ?: return null
                val hi = (m["maxZoom"] as? Number)?.toInt() ?: return null
                return Raise(lo, hi, (m["demMaxZoom"] as? Number)?.toInt(), m["deferred"] == true)
            }
        }
    }

    /** A stub this build wrote under the old names ([WantStubs]). */
    val stub: Boolean get() = opaque?.containsKey(WantStubs.STUB) == true

    /** v0.1.10's reader parses it whole, so the app writes it to `areas.json`. */
    val readableByV1: Boolean get() = opaque == null && area.manifestVersion == 1

    /** As the app's `Record.json()` writes it: an opaque record's JSON unchanged, else the record's keys. */
    fun json(): Map<String, Any?> = opaque ?: linkedMapOf<String, Any?>(
        "id" to id, "name" to name, "kind" to area.kind, "content" to (if (pack != null) "pack" else "tiles"), "pinned" to pinned, "state" to state,
        "source" to source, "pack" to pack, "tripId" to tripId, "bytes" to bytes, "estimateBytes" to estimateBytes, "tiles" to tiles,
        "error" to error, "downloadMs" to downloadMs, "createdAt" to createdAt, "bounds" to area.bounds.toList(),
        "lengthM" to area.lengthM.takeIf { it > 0 }, "zooms" to listOf(area.minZoom, area.maxZoom), "area" to area.json(),
        "versions" to versions,
    ).also { m ->
        cursor?.let { m["cursor"] = it }
        if (cancelled) m["cancelled"] = true
        autoResume?.let { m["autoResume"] = it }
        if (contours) m["contours"] = true
        if (off) m["off"] = true
        raise?.let { m["raise"] = it.json() }
        parts?.let { m["parts"] = it }
        if (area.manifestVersion > 1) m["version"] = area.manifestVersion
    }

    companion object {
        /** The keys the record reads (or writes as computed); any other is [extra]. */
        val KEYS = setOf(
            "id", "name", "kind", "content", "pinned", "state", "source", "pack", "tripId", "bytes", "estimateBytes", "tiles", "error",
            "downloadMs", "createdAt", "bounds", "lengthM", "zooms", "area", "versions", "cursor", "cancelled", "autoResume", "contours",
            "off", "raise", "parts", "version",
        )

        @Suppress("UNCHECKED_CAST")
        fun parse(m: Map<String, Any?>): AreaRecord = try {
            AreaManifest.checkVersion((m["version"] as? Number)?.toInt() ?: 1)
            read(m, AreaOfInterest.parse(m["area"] as? Map<String, Any?> ?: throw IllegalArgumentException("area record without area")))
        } catch (e: IllegalArgumentException) {
            opaqueOf(m, e.message ?: "unreadable")
        } catch (e: ClassCastException) {
            opaqueOf(m, "unreadable: ${e.message}")
        }

        /** The app's `Record.opaqueOf`: [m] kept as it is, pinned by its `bounds` and `zooms`; throws without an id or bounds. */
        fun opaqueOf(m: Map<String, Any?>, reason: String): AreaRecord {
            val id = m["id"] as? String ?: throw IllegalArgumentException("area record without id")
            val b = Want.boundsOf(m["bounds"]) ?: throw IllegalArgumentException("area record $id without bounds")
            val z = (m["zooms"] as? List<*>)?.map { (it as? Number)?.toInt() }
            val lo = (z?.getOrNull(0) ?: 8).coerceIn(0, AreaOfInterest.MAX_ZOOM)
            val hi = (z?.getOrNull(1) ?: 15).coerceIn(lo, AreaOfInterest.MAX_ZOOM)
            val name = m["name"] as? String ?: id
            return AreaRecord(
                id = id, name = name, area = AreaOfInterest(AreaShape.Box(b.minLon, b.minLat, b.maxLon, b.maxLat), lo, hi, name),
                createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false, state = m["state"] as? String ?: "done",
                source = m["source"] as? String, pack = m["pack"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
                estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
                downloadMs = (m["downloadMs"] as? Number)?.toLong(), versions = Want.versionsOf(m["versions"]), opaque = m, opaqueReason = reason,
            )
        }

        @Suppress("UNCHECKED_CAST")
        private fun read(m: Map<String, Any?>, area: AreaOfInterest): AreaRecord = AreaRecord(
            id = m["id"] as String, name = m["name"] as? String ?: m["id"] as String, area = area,
            createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false,
            state = m["state"] as? String ?: "pending", source = m["source"] as? String, pack = m["pack"] as? String,
            tripId = m["tripId"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
            estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
            error = m["error"] as? String, downloadMs = (m["downloadMs"] as? Number)?.toLong(), versions = Want.versionsOf(m["versions"]),
            cursor = m["cursor"] as? Map<String, Any?>, cancelled = m["cancelled"] == true, autoResume = m["autoResume"] as? Map<String, Any?>,
            contours = m["contours"] == true, off = m["off"] == true, raise = (m["raise"] as? Map<*, *>)?.let { Raise.parse(it) },
            parts = m["parts"] as? Map<String, Any?>, extra = m.filterKeys { it !in KEYS },
        )
    }
}

/**
 * T444: the two record files as the app's `AreaFiles.decode` reads them (`areas.json` first; an id in both is taken from
 * `areas2.json`), with the stub file's save count ([saveCount], the sibling's top-level `saveCount`; null when absent, which
 * means an older build (v0.1.54) rewrote it, or there is none).
 */
class AreaRecordFiles(val records: List<AreaRecord>, val unreadable: List<Map<String, Any?>>, val saveCount: Long?) {
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun decode(main: String?, sibling: String?): AreaRecordFiles {
            val records = LinkedHashMap<String, AreaRecord>()
            val unreadable = ArrayList<Map<String, Any?>>()
            var saveCount: Long? = null
            for ((isSibling, text) in listOf(false to main, true to sibling)) {
                if (text == null) continue
                val doc = runCatching { MiniJson.parseObject(text) }.getOrNull() ?: continue
                if (isSibling) saveCount = (doc[WantStubs.SAVE_COUNT] as? Number)?.toLong()
                for (e in (doc["areas"] as? List<*>).orEmpty()) {
                    val map = e as? Map<String, Any?> ?: continue
                    runCatching { AreaRecord.parse(map) }.onSuccess { records[it.id] = it }.onFailure { unreadable += map }
                }
            }
            return AreaRecordFiles(records.values.toList(), unreadable, saveCount)
        }
    }
}

/**
 * T444 (spec §7): the two-way view between a want and an area record, the one mapping the import and (from T444c) every
 * reader and writer of `Areas` go through. [toRecord] gives one record per want with an area form (its `id` the content id,
 * `tripId` the first trip ask's, `pinned` from `keep`, the state from `progress`) and one opaque record per opaque want;
 * [fromRecord] over an existing want never removes an ask and adds only a trip ask whose trip is new.
 */
object WantView {
    /**
     * The record keys that are fetching state, carried in the want's `progress` (with every record key nothing maps). T443h:
     * and the want's own keys no record shows ([WANT_ONLY_KEYS]), so [toRecord] never puts them in a record's `extra`.
     */
    val PROGRESS_KEYS = setOf("state", "source", "bytes", "estimateBytes", "tiles", "error", "downloadMs", "versions", "cursor", "cancelled", "autoResume", "parts", CellVersionSummary.KEY, LAST_FETCHED_AT)

    /**
     * T443c (T443j's follow-up): the want's real last download, the newest fetched-at the ledger was given for a cell of its own
     * walk (milliseconds); absent until a walk by cell made one whole (the readers then take the record's estimate).
     */
    const val LAST_FETCHED_AT = "lastFetchedAt"

    /**
     * T443h: `progress` keys of the want alone (the per-cell summary, [CellVersionSummary.KEY]): no record carries them, so a
     * write of the record over its want ([fromRecord] with an existing want) keeps the want's (the critic's objection 6).
     */
    val WANT_ONLY_KEYS = setOf(CellVersionSummary.KEY, LAST_FETCHED_AT)

    /** [progress] with [from]'s [WANT_ONLY_KEYS] kept. */
    private fun keepWantOnly(progress: Map<String, Any?>, from: Want): Map<String, Any?> =
        from.progress.filterKeys { it in WANT_ONLY_KEYS }.let { if (it.isEmpty()) progress else progress + it }

    /** A kept peak read's view by its name's start (the app's `OnlinePeaks.View` titles); null for one named before T421. */
    fun viewKindOf(name: String): String? = when {
        name.startsWith("Seen from the Horizon view") -> Ask.VIEW_HORIZON
        name.startsWith("What can I see from here") -> Ask.VIEW_VIEWSHED
        name.startsWith("Seen from the Panorama") -> Ask.VIEW_PANORAMA
        else -> null
    }

    /**
     * The asks of a new want made from [r] (spec §3 and §1): its trip, a country's roads row a `roads` ask (T444h: told by
     * [roadsCountryOf], so it stays under "Downloaded by the app"), the peak form's view, otherwise the user.
     */
    fun asksOf(r: AreaRecord): List<Ask> = when {
        r.tripId != null -> listOf(Ask.trip(r.tripId))
        roadsCountryOf(r) != null -> listOf(Ask.roads())
        r.pack == null && WantDepths.isPeakForm(ZoomTriple.of(r.area)) -> listOf(Ask.view(viewKindOf(r.name)))
        else -> listOf(Ask.USER)
    }

    /**
     * T444h: the country whose roads row (T434) [r] is, by the app's own rule ([RoadsRow], which the app's `RoadsRows.countryOf`
     * calls): a polygon at z7 alone whose id is its named country's row; null for a pack's record, an opaque one and any other.
     */
    fun roadsCountryOf(r: AreaRecord): Country? = if (r.pack != null || r.opaque != null) null else RoadsRow.countryOf(r.id, r.area, r.name)

    /** [r]'s fetching state as the want's `progress` (only what is set, as the record writes it, then the keys nothing maps). */
    fun progressOf(r: AreaRecord): Map<String, Any?> = linkedMapOf<String, Any?>("state" to r.state).also { m ->
        r.source?.let { m["source"] = it }
        m["bytes"] = r.bytes
        m["estimateBytes"] = r.estimateBytes
        m["tiles"] = r.tiles
        r.error?.let { m["error"] = it }
        r.downloadMs?.let { m["downloadMs"] = it }
        m["versions"] = r.versions
        r.cursor?.let { m["cursor"] = it }
        if (r.cancelled) m["cancelled"] = true
        r.autoResume?.let { m["autoResume"] = it }
        r.parts?.let { m["parts"] = it }
        m.putAll(r.extra)
    }

    private fun holdingOf(r: AreaRecord): Holding? = r.raise?.let { Holding(r.area.shape, ZoomTriple(it.minZoom, it.maxZoom, it.demMaxZoom?.takeIf { d -> d < it.maxZoom }), it.deferred) }

    /**
     * The want [r] is (spec §3 and §7). Without [existing]: a new want under the id [newId] gives, its asks by [asksOf], `keep`
     * from `pinned`, `holding` from `raise`; an opaque record becomes an opaque record want holding its JSON. Over [existing]
     * (the want of the record's content, or of the pack it names): its asks kept and a trip ask added only for a new trip; the
     * fetching state, the name and the flags taken from [r]; a changed area an edit ([Want.edited]), except a record that
     * shows the held shape of an edit (what [toRecord] gives), which updates the state alone. T443h: the want's own `progress`
     * keys ([WANT_ONLY_KEYS]) are kept, across an edit too (the held cells keep their versions while it fetches the difference).
     */
    fun fromRecord(r: AreaRecord, existing: Want? = null, newId: () -> String): Want {
        if (r.opaque != null) {
            existing?.let { return it.copy(name = r.name, record = r.opaque, flags = it.flags.copy(keep = r.pinned)) }
            return Want(newId(), r.name, r.createdAt, listOf(Ask.USER), flags = WantFlags(keep = r.pinned), record = r.opaque)
        }
        val triple = ZoomTriple.of(r.area)
        if (existing == null) {
            val asks = asksOf(r)
            val view = asks.single().reason == AskReason.VIEW
            return Want(
                newId(), r.name, r.createdAt, asks, r.area.shape, triple,
                flags = WantFlags(keep = r.pinned, routing = !view, search = !view, off = r.off, contours = r.contours),
                pack = r.pack, progress = progressOf(r), holding = holdingOf(r), storedContentId = r.id,
            )
        }
        val asks = r.tripId?.takeIf { t -> existing.asks.none { it.reason == AskReason.TRIP && it.tripId == t } }?.let { existing.asks + Ask.trip(it) } ?: existing.asks
        val flags = existing.flags.copy(keep = r.pinned, off = r.off, contours = r.contours)
        if (existing.pack != null) { // a pack's want: the record gives its shape and triple, no edit (spec §5)
            return existing.copy(name = r.name, createdAt = r.createdAt, asks = asks, shape = r.area.shape, zooms = triple, storedDepths = null, flags = flags, progress = keepWantOnly(progressOf(r), existing), holding = holdingOf(r), storedContentId = r.id)
        }
        // By the stored ids, never recomputed (spec §2 as corrected by T444): the record's id is the content it shows.
        val heldView = existing.holding != null && existing.holding.id == r.id && existing.contentId != r.id
        if (heldView) return existing.copy(name = r.name, asks = asks, flags = flags, progress = keepWantOnly(progressOf(r) + ("state" to (existing.progress["state"] ?: r.state)), existing))
        val base = if (existing.contentId != r.id) existing.edited(r.area, r.id) else existing
        val holding = holdingOf(r) ?: base.holding.takeIf { base !== existing }
        return base.copy(name = r.name, asks = asks, flags = flags, progress = keepWantOnly(progressOf(r), base), holding = holding)
    }

    /**
     * The record [w] shows (spec §7), or null for a pack found by its file (the list shows the file). A zoom [Want.holding]
     * gives `raise`; a shape holding shows the held shape and triple with a download running, so no lookup claims unfetched
     * ground.
     */
    fun toRecord(w: Want): AreaRecord? {
        w.record?.let { raw -> return runCatching { AreaRecord.parse(raw) }.getOrNull()?.copy(pinned = w.flags.keep) }
        w.opaque?.let { o ->
            val box = w.pinBox() ?: return null
            val m = linkedMapOf<String, Any?>("id" to w.id, "name" to w.name, "bounds" to w.bounds.toList(), "zooms" to listOf(box.minZoom, box.maxZoom), "pinned" to w.flags.keep)
            return AreaRecord.opaqueOf(m, o.reason)
        }
        val area = w.area ?: return null
        val h = w.holding
        val zoomsOnly = h != null && h.shape == w.shape
        val shown = if (h != null && !zoomsOnly) w.heldArea!! else area
        val p = w.progress
        fun long(k: String) = (p[k] as? Number)?.toLong()
        @Suppress("UNCHECKED_CAST")
        return AreaRecord(
            id = if (h != null && !zoomsOnly) h.id else w.contentId!!, name = w.name, area = shown, createdAt = w.createdAt, pinned = w.flags.keep,
            state = if (h != null && !zoomsOnly) "downloading" else p["state"] as? String ?: "pending",
            source = p["source"] as? String, pack = w.pack, tripId = w.tripId, bytes = long("bytes") ?: 0L, estimateBytes = long("estimateBytes") ?: 0L,
            tiles = long("tiles")?.toInt() ?: 0, error = p["error"] as? String, downloadMs = long("downloadMs"), versions = w.versions,
            cursor = p["cursor"] as? Map<String, Any?>, cancelled = p["cancelled"] == true, autoResume = p["autoResume"] as? Map<String, Any?>,
            contours = w.flags.contours, off = w.flags.off,
            raise = if (zoomsOnly) AreaRecord.Raise(h!!.zooms.minZoom, h.zooms.maxZoom, h.zooms.demMaxZoom, h.deferred) else null,
            parts = p["parts"] as? Map<String, Any?>, extra = p.filterKeys { it !in PROGRESS_KEYS },
        )
    }

    /** `Areas.all()` over [wants]: a record per want that has one; of two pack wants with one content id, the newer. */
    fun recordView(wants: List<Want>): List<AreaRecord> {
        val shown = wants.mapNotNull { w -> toRecord(w)?.let { w to it } }
        val newestPack = HashMap<String, Want>()
        for ((w, r) in shown) if (w.pack != null) {
            val had = newestPack[r.id]
            if (had == null || w.createdAt > had.createdAt) newestPack[r.id] = w
        }
        return shown.filter { (w, r) -> w.pack == null || newestPack[r.id] === w }.map { it.second }
    }

    /** Spec §4: Get from a peer's list: a want of the manifest's area and name with a user ask (its content id the manifest's id). */
    fun fromManifest(m: AreaManifest, newId: () -> String, now: Long): Want =
        Want(newId(), m.name, now, listOf(Ask.USER), m.area.shape, ZoomTriple.of(m.area), progress = linkedMapOf("state" to "pending", "versions" to mapOf<String, Any?>()), storedContentId = m.id)
}

/**
 * T444 (spec §3, D4): the stubs written under the old names after the store, so a downgraded build (v0.1.54) lists each area
 * as a row needing a newer app, keeps its tiles, and never resumes or fetches it. `areas.json` is empty; `areas2.json` holds a
 * stub per want with a content id and no pack (a pack's own want writes none: the old build lists the file; T444h: nor does a
 * want asked only by roads rows, [Want.roadsAskedOnly], so the old build loses that row and fetches it again on a Get), and
 * the store's save count at top level. A stub has no `area` key, which makes the old `Record.parse` keep it opaque at any version, and
 * every record-level key the old `opaqueOf` reads ([KEYS]); `versions` is what lets the old `dropUnheld` hold the tiles of an
 * area older than its source. A want holding several version maps (T443c) writes one stub per map, ids `<content id>.2`,
 * `.3`, with [STUB_OF].
 */
object WantStubs {
    const val STUB = "stub"
    const val STUB_OF = "stubOf"
    const val SAVE_COUNT = "saveCount"

    /** Every key a stub carries (the old `opaqueOf` reads all but [STUB]). */
    val KEYS = listOf("id", "name", "bounds", "zooms", "pinned", "state", "source", "versions", "bytes", "estimateBytes", "tiles", "createdAt", "downloadMs", STUB)

    /**
     * [w] writes stubs: a want with a content id and no pack, not an opaque want (a newer build's to stub), not a want asked only
     * by roads rows (T444h, [Want.roadsAskedOnly]: the coordinator's choice of 2026-12-05).
     */
    fun stubbed(w: Want): Boolean = w.pack == null && w.opaque == null && w.contentId != null && !w.roadsAskedOnly

    /** The ids of [w]'s stubs for [versionMaps] maps. */
    fun ids(w: Want, versionMaps: Int = 1): List<String> {
        val id = w.contentId ?: return emptyList()
        return (0 until versionMaps).map { k -> if (k == 0) id else "$id.${k + 1}" }
    }

    /**
     * [w]'s stubs, one per version map of [versionMaps]; an opaque record's is its own record-level keys ([KEYS]; its whole
     * JSON stays in the store), so no stub has an `area`.
     */
    fun of(w: Want, versionMaps: List<Map<String, Map<String, String>>> = listOf(w.versions)): List<Map<String, Any?>> {
        if (!stubbed(w)) return emptyList()
        w.record?.let { raw -> return listOf(LinkedHashMap<String, Any?>().apply { for (k in KEYS) put(k, if (k == STUB) 1 else if (k == "pinned") w.flags.keep else raw[k]) }) }
        val p = w.progress
        val lo = minOf(w.zooms?.minZoom ?: 0, w.holding?.zooms?.minZoom ?: Int.MAX_VALUE)
        val ids = ids(w, versionMaps.size)
        return versionMaps.mapIndexed { k, v ->
            linkedMapOf<String, Any?>(
                "id" to ids[k], "name" to w.name, "bounds" to w.bounds.toList(), "zooms" to listOf(lo, w.maxZoom), "pinned" to w.flags.keep,
                "state" to (p["state"] ?: "done"), "source" to p["source"], "versions" to v, "bytes" to (p["bytes"] ?: 0L),
                "estimateBytes" to (p["estimateBytes"] ?: 0L), "tiles" to (p["tiles"] ?: 0L), "createdAt" to w.createdAt,
                "downloadMs" to p["downloadMs"], STUB to 1,
            ).also { if (k > 0) it[STUB_OF] = ids[0] }
        }
    }

    /** `areas.json` under the stubs: no record. */
    fun mainText(): String = MiniJson.encode(linkedMapOf("version" to 1, "areas" to emptyList<Any?>()))

    /** `areas2.json`: every want's stubs, with the store's save count. T443c: [versionMaps] gives each want's maps (one stub each). */
    fun siblingText(store: WantStore, versionMaps: (Want) -> List<Map<String, Map<String, String>>> = { listOf(it.versions) }): String =
        MiniJson.encode(linkedMapOf("version" to 2, SAVE_COUNT to store.saveCount, "areas" to store.wants.flatMap { of(it, versionMaps(it)) }))
}

/** T444 (spec §5): a pack file on the phone as its header gives it: its box and its archives' zooms. */
data class PackFile(val name: String, val bounds: PackBounds, val depths: WantDepths, val createdAt: Long = 0L)

/**
 * T444 (spec §3 and §5): the import, pure, run at every start over the text of `wants.json` and of the two old files.
 *
 * One pass over the old names: a record without `stub` (the old build wrote it, or this is the first start) is taken in
 * first, joining the want of its content id ([WantView.fromRecord]); records naming a pack fold into one want per pack name
 * ([fold]); a stub whose content no want has is adopted as an opaque want pinned by its box and versions (`stubsAdopted`)
 * only when the stub file's save count is not older than the store's, or the store is unreadable or absent; otherwise the
 * store wins (`stubsDropped`) and the stubs are rewritten, so a Remove followed by a crash does not bring the area back.
 * Only when the save count is gone (a v0.1.54 build rewrote the file) is a want with a stub missing, untouched by this
 * pass, removed as that build's Remove (`stubsRemoved`); a want that writes no stub ([WantStubs.stubbed]: a pack's own, one
 * asked only by roads rows, T444h) is never removed so. An unreadable `wants.json` adopts every stub (`storeLost`).
 */
object WantMigration {
    /** What one import did. */
    class Counters {
        var recordsRead = 0
        var wantsMade = 0
        var recordsJoined = 0
        var opaqueRecords = 0
        var idMismatches = 0
        var idsNotRecomputable = 0
        var packWants = 0
        var packRecordsFolded = 0
        var packsWithoutRecord = 0
        var packRecordsWithoutFile = 0
        var stubsRead = 0
        var stubsAdopted = 0
        var stubsDropped = 0
        var stubsRemoved = 0
        var unreadable = 0
        var storeLost = false

        fun json(): Map<String, Any?> = linkedMapOf(
            "recordsRead" to recordsRead, "wantsMade" to wantsMade, "recordsJoined" to recordsJoined, "opaqueRecords" to opaqueRecords,
            "idMismatches" to idMismatches, "idsNotRecomputable" to idsNotRecomputable, "packWants" to packWants, "packRecordsFolded" to packRecordsFolded,
            "packsWithoutRecord" to packsWithoutRecord, "packRecordsWithoutFile" to packRecordsWithoutFile, "stubsRead" to stubsRead,
            "stubsAdopted" to stubsAdopted, "stubsDropped" to stubsDropped, "stubsRemoved" to stubsRemoved, "unreadable" to unreadable,
            "storeLost" to storeLost,
        )
    }

    /** The store after the import, the old names' new text (the stubs), and what it did. */
    class Result(val store: WantStore, val mainText: String, val siblingText: String, val counters: Counters)

    /**
     * Imports [mainText] (`areas.json`) and [siblingText] (`areas2.json`) into the store [wantsText] (`wants.json`; null when
     * absent). [packFiles] are the pack files on the phone and [storedOff] the maps `PackSet.storeOff` lists; [random] draws
     * the local ids. The result's save count is one past the larger of the store's and the stubs'.
     */
    fun import(
        wantsText: String?, mainText: String?, siblingText: String?, random: Random,
        packFiles: List<PackFile> = emptyList(), storedOff: Set<String> = emptySet(),
    ): Result {
        val c = Counters()
        val first = wantsText == null
        val store0 = if (wantsText == null) WantStore() else runCatching { WantStore.decode(wantsText) }.getOrElse { c.storeLost = true; WantStore() }
        val files = AreaRecordFiles.decode(mainText, siblingText)
        var set = WantSet(store0.wants)
        val newId = { set.newId(random) }
        val touched = HashSet<String>()
        val packRecords = LinkedHashMap<String, MutableList<AreaRecord>>()
        val stubs = ArrayList<AreaRecord>()
        for (r in files.records) {
            if (r.stub) { stubs += r; continue }
            c.recordsRead++
            if (r.opaque == null && r.pack != null) { packRecords.getOrPut(r.pack) { ArrayList() } += r; continue }
            if (r.opaque != null) c.opaqueRecords++ else if (r.area.id != r.id) c.idsNotRecomputable++
            val existing = set.byContent(r.id)
            val w = WantView.fromRecord(r, existing, newId)
            if (w.contentId != r.id) c.idMismatches++
            set = upsert(set, existing, w)
            touched += w.id
            if (existing == null) c.wantsMade++ else c.recordsJoined++
        }
        set = fold(set, packRecords, packFiles, storedOff, c, newId, touched)
        c.stubsRead = stubs.size
        for (s in stubs) {
            val target = s.opaque?.get(WantStubs.STUB_OF) as? String ?: s.id
            if (set.wants.any { it.contentId == target || it.contentId == s.id }) continue
            val adopt = c.storeLost || first || (files.saveCount != null && files.saveCount >= store0.saveCount)
            if (!adopt) { c.stubsDropped++; continue }
            set = WantSet(set.wants + WantView.fromRecord(s, null, newId))
            c.stubsAdopted++
        }
        if (!first && !c.storeLost && files.saveCount == null) {
            val present = stubs.map { it.id }.toSet()
            val gone = set.wants.filter { w -> WantStubs.stubbed(w) && w.id !in touched && WantStubs.ids(w).any { it !in present } }
            set = WantSet(set.wants.filter { w -> gone.none { it === w } })
            c.stubsRemoved = gone.size
        }
        val unreadable = store0.unreadable + files.unreadable.filter { it !in store0.unreadable }
        c.unreadable = unreadable.size
        val store = WantStore(set.wants, unreadable, maxOf(store0.saveCount, files.saveCount ?: 0L) + 1)
        return Result(store, WantStubs.mainText(), WantStubs.siblingText(store), c)
    }

    private fun upsert(set: WantSet, old: Want?, new: Want): WantSet =
        if (old == null) WantSet(set.wants + new) else WantSet(set.wants.map { if (it.id == old.id) new else it })

    /**
     * Spec §5, the fold: one want per pack name P. The newest readable record naming P gives the name, `createdAt`, source,
     * shape, triple and content id; with no record the file's header gives the
     * box and the archives' zooms as depths, and there is no area; `flags.off` when a record naming P is off or [storedOff]
     * lists P. A record whose file is gone stays a want with its pack. A pack file with no want gets one (the reconcile).
     */
    fun fold(
        set0: WantSet, packRecords: Map<String, List<AreaRecord>>, packFiles: List<PackFile>, storedOff: Set<String>,
        c: Counters, newId: () -> String, touched: MutableSet<String> = HashSet(),
    ): WantSet {
        var set = set0
        val files = packFiles.associateBy { it.name }
        for (p in (packRecords.keys + files.keys).distinct()) {
            val recs = packRecords[p].orEmpty()
            val existing = set.byPack(p)
            if (recs.isNotEmpty()) {
                val newest = recs.sortedByDescending { it.createdAt }
                var w = WantView.fromRecord(newest.first(), existing, newId)
                if (existing == null) c.packWants++
                if (w.contentId != newest.first().id) c.idMismatches++
                c.idsNotRecomputable += newest.count { it.area.id != it.id }
                if (recs.any { it.off } || p in storedOff) w = w.copy(flags = w.flags.copy(off = true))
                c.packRecordsFolded += recs.size
                if (p !in files) c.packRecordsWithoutFile++
                set = upsert(set, existing, w)
                touched += w.id
            } else if (existing == null) {
                val f = files.getValue(p)
                val b = f.bounds
                val box = if (b.minLon < b.maxLon && b.minLat < b.maxLat) AreaShape.Box(b.minLon, b.minLat, b.maxLon, b.maxLat)
                else AreaShape.Box(-180.0, b.minLat, 180.0, b.maxLat) // a box across the antimeridian: its whole band, an estimate
                val w = Want(newId(), p, f.createdAt, listOf(Ask.USER), shape = box, storedDepths = f.depths, flags = WantFlags(off = p in storedOff), pack = p)
                set = WantSet(set.wants + w)
                c.packWants++
                c.packsWithoutRecord++
            }
        }
        return set
    }
}
