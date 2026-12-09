package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.TileRow
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File

/**
 * T444c (the want's specification §3, "on the old reader itself"; ADR 0079's amendment: the last release before pass 2, v0.1.55):
 * a frozen copy of v0.1.55's reader of the area files, as test code, so a later change to the app's own reader cannot hide what a
 * downgraded phone does with the stubs. Copied from `git show v0.1.55-alpha:` (tag on 7bf0c8a0) of
 * `androidApp/src/main/kotlin/io/github/jasondorjeshort/dystopo/app/areas/Areas.kt` (`Record.parse`, `opaqueOf`, `read`, `AreaFiles`,
 * `opaquePinArea`, `wholeCellCover`, `pinCover`, `offPacksIn`, the pins `changed` makes), `ResumeCheck.kt` (`unfinished`,
 * `DownloadCursor.parse` with its `vectorBytes` and `largestTile`), `AreaDownload.kt` (`fetchedFile`'s name) and
 * `online/OnlineFetcher.kt` (the predicate of `dropUnheld` and its tables), unchanged but for: the names (`V055` and no `Areas.`),
 * `Record.autoResume` kept as its raw map (v0.1.55 parses it into `AutoResume`; no stub has one), and the shared types it calls
 * (`AreaOfInterest`, `AreaPins`, `TileSet`, `TileRow`), which are the tag's in every member used here.
 */
internal object V055 {
    /** v0.1.55's `Areas.Record`. */
    data class Record(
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
        val opaque: Opaque? = null,
        val cursor: Cursor? = null,
        val cancelled: Boolean = false,
        val autoResume: Map<*, *>? = null,
        val contours: Boolean = false,
        val off: Boolean = false,
        val raise: Raise? = null,
        val parts: Parts? = null,
    ) {
        val kind: String get() = if (pack != null) "pack" else "tiles"
        val readableByV1: Boolean get() = opaque == null && area.manifestVersion == 1

        fun json(): Map<String, Any?> = opaque?.raw ?: recordJson().also { if (area.manifestVersion > 1) it["version"] = area.manifestVersion }

        private fun recordJson(): LinkedHashMap<String, Any?> = linkedMapOf(
            "id" to id, "name" to name, "kind" to area.kind, "content" to kind, "pinned" to pinned, "state" to state,
            "source" to source, "pack" to pack, "tripId" to tripId, "bytes" to bytes, "estimateBytes" to estimateBytes, "tiles" to tiles,
            "error" to error, "downloadMs" to downloadMs, "createdAt" to createdAt, "bounds" to area.bounds.toList(),
            "lengthM" to area.lengthM.takeIf { it > 0 }, "zooms" to listOf(area.minZoom, area.maxZoom), "area" to area.json(),
            "versions" to versions,
        ).also { m ->
            cursor?.let { m["cursor"] = it.raw }
            if (cancelled) m["cancelled"] = true
            autoResume?.let { m["autoResume"] = it }
            if (contours) m["contours"] = true
            if (off) m["off"] = true
            raise?.let { m["raise"] = it.json() }
            parts?.let { m["parts"] = it.json() }
        }

        data class Opaque(val raw: Map<String, Any?>, val reason: String)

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

        data class Parts(val count: Int, val saved: Int = 0, val started: Boolean = false, val updating: Boolean = false, val passVersions: Map<String, Map<String, String>>? = null) {
            fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("count" to count, "saved" to saved, "started" to started, "updating" to updating).also { m ->
                passVersions?.let { m["passVersions"] = it }
            }

            companion object {
                fun parse(m: Map<*, *>): Parts? {
                    val n = (m["count"] as? Number)?.toInt()?.takeIf { it > 0 } ?: return null
                    val pv = (m["passVersions"] as? Map<*, *>)?.mapNotNull { (k, v) ->
                        if (k !is String || v !is Map<*, *>) null else k to v.mapNotNull { (a, b) -> if (a is String && b is String) a to b else null }.toMap()
                    }?.toMap()
                    return Parts(n, ((m["saved"] as? Number)?.toInt() ?: 0).coerceIn(0, n), m["started"] == true, m["updating"] == true, pv)
                }
            }
        }

        companion object {
            @Suppress("UNCHECKED_CAST")
            fun parse(m: Map<String, Any?>): Record = try {
                AreaManifest.checkVersion((m["version"] as? Number)?.toInt() ?: 1)
                read(m, AreaOfInterest.parse(m["area"] as? Map<String, Any?> ?: throw IllegalArgumentException("area record without area")))
            } catch (e: IllegalArgumentException) {
                opaqueOf(m, e.message ?: "unreadable")
            } catch (e: ClassCastException) {
                opaqueOf(m, "unreadable: ${e.message}")
            }

            fun opaqueOf(m: Map<String, Any?>, reason: String): Record {
                val id = m["id"] as? String ?: throw IllegalArgumentException("area record without id")
                val b = (m["bounds"] as? List<*>)?.map { (it as? Number)?.toDouble() }
                require(b != null && b.size == 4 && b.all { it != null }) { "area record $id without bounds" }
                val z = (m["zooms"] as? List<*>)?.map { (it as? Number)?.toInt() }
                val lo = (z?.getOrNull(0) ?: 8).coerceIn(0, AreaOfInterest.MAX_ZOOM)
                val hi = (z?.getOrNull(1) ?: 15).coerceIn(lo, AreaOfInterest.MAX_ZOOM)
                val name = m["name"] as? String ?: id
                return Record(
                    id = id, name = name, area = AreaOfInterest(AreaShape.Box(b[0]!!, b[1]!!, b[2]!!, b[3]!!), lo, hi, name),
                    createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false, state = m["state"] as? String ?: "done",
                    source = m["source"] as? String, pack = m["pack"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
                    estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
                    downloadMs = (m["downloadMs"] as? Number)?.toLong(), versions = versionsOf(m["versions"]), opaque = Opaque(m, reason),
                )
            }

            private fun versionsOf(v: Any?): Map<String, Map<String, String>> = (v as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
                if (k !is String || v !is Map<*, *>) null else k to v.mapNotNull { (n, ver) -> if (n is String && ver is String) n to ver else null }.toMap()
            }.toMap()

            private fun read(m: Map<String, Any?>, area: AreaOfInterest): Record = Record(
                id = m["id"] as String, name = m["name"] as? String ?: m["id"] as String,
                area = area,
                createdAt = (m["createdAt"] as? Number)?.toLong() ?: 0L, pinned = m["pinned"] != false,
                state = m["state"] as? String ?: "pending", source = m["source"] as? String, pack = m["pack"] as? String,
                tripId = m["tripId"] as? String, bytes = (m["bytes"] as? Number)?.toLong() ?: 0L,
                estimateBytes = (m["estimateBytes"] as? Number)?.toLong() ?: 0L, tiles = (m["tiles"] as? Number)?.toInt() ?: 0,
                error = m["error"] as? String, downloadMs = (m["downloadMs"] as? Number)?.toLong(),
                versions = versionsOf(m["versions"]),
                cursor = (m["cursor"] as? Map<*, *>)?.let { Cursor.parse(it) },
                cancelled = m["cancelled"] == true,
                autoResume = m["autoResume"] as? Map<*, *>,
                contours = m["contours"] == true,
                off = m["off"] == true,
                raise = (m["raise"] as? Map<*, *>)?.let { Raise.parse(it) },
                parts = (m["parts"] as? Map<*, *>)?.let { Parts.parse(it) },
            )
        }
    }

    /** v0.1.55's `DownloadCursor.parse`, kept with its map ([raw]) so the record writes it back as it read it. */
    data class Cursor(val row: TileRow?, val wholeRows: Int, val savedAt: Long, val vectorBytes: Long, val largestTile: Long, val raw: Map<*, *>) {
        companion object {
            fun parse(m: Map<*, *>): Cursor? = runCatching {
                val z = (m["z"] as? Number)?.toInt()
                val row = if (z == null) null else TileRow(z, m["route"] as String, (m["y"] as Number).toInt(), (m["x0"] as Number).toInt(), ((m["x1"] ?: m["x0"]) as Number).toInt())
                Cursor(row, (m["wholeRows"] as? Number)?.toInt() ?: 0, (m["savedAt"] as? Number)?.toLong() ?: 0L, (m["vectorBytes"] as? Number)?.toLong() ?: 0L, (m["largestTile"] as? Number)?.toLong() ?: 0L, m)
            }.getOrNull()
        }
    }

    /** v0.1.55's `AreaFiles`. */
    class AreaFiles(val records: List<Record>, val unreadable: List<Map<String, Any?>> = emptyList()) {
        fun mainText(): String = MiniJson.encode(mapOf("version" to 1, "areas" to records.filter { it.readableByV1 }.map { it.json() }))

        fun siblingText(): String? {
            val sibling = records.filterNot { it.readableByV1 }
            val rest = sibling.map { it.json() } + unreadable
            val version = maxOf(2, sibling.filter { it.opaque == null }.maxOfOrNull { it.area.manifestVersion } ?: 2)
            return if (rest.isEmpty()) null else MiniJson.encode(mapOf("version" to version, "areas" to rest))
        }

        companion object {
            @Suppress("UNCHECKED_CAST")
            fun decode(main: String?, sibling: String?): AreaFiles {
                val records = LinkedHashMap<String, Record>()
                val unreadable = ArrayList<Map<String, Any?>>()
                for (text in listOf(main, sibling)) {
                    if (text == null) continue
                    val doc = runCatching { MiniJson.parseObject(text) }.getOrNull() ?: continue
                    for (m in (doc["areas"] as? List<*>).orEmpty()) {
                        val map = m as? Map<String, Any?> ?: continue
                        runCatching { Record.parse(map) }.onSuccess { records[it.id] = it }.onFailure { unreadable += map }
                    }
                }
                return AreaFiles(records.values.toList(), unreadable)
            }
        }
    }

    /** v0.1.55's `opaquePinArea`. */
    fun opaquePinArea(area: AreaOfInterest, maxTiles: Long): AreaOfInterest {
        var z = area.maxZoom
        while (z > area.minZoom && io.github.jasondorjeshort.dystopo.areas.AreaLimit.upperBound(area, 0..z, null, 1) > maxTiles / 2) z--
        return if (z == area.maxZoom) area else area.copy(maxZoom = z)
    }

    /** v0.1.55's `wholeCellCover`. */
    fun wholeCellCover(cover: Map<Int, TileSet>): Map<Int, TileSet> = cover.mapValues { (z, t) ->
        if (z < io.github.jasondorjeshort.dystopo.areas.Cells.MIN_CELL_ZOOM) t else TileSet(z).also { out ->
            val s = io.github.jasondorjeshort.dystopo.areas.Cells.VECTOR_SHIFT
            t.forEachRow { y, x0, x1 ->
                val by = (y shr s) shl s
                for (yy in by until by + (1 shl s)) out.addRow(yy, (x0 shr s) shl s, (((x1 shr s) + 1) shl s) - 1)
            }
        }
    }

    /** v0.1.55's `Areas.pinCover`. */
    fun pinCover(area: AreaOfInterest): Map<Int, TileSet> = wholeCellCover(AreaPins.cover(area))

    /** v0.1.55's `unfinished` (`ResumeCheck.kt`): the records the resume looks at. */
    fun unfinished(r: Record): Boolean = r.pack == null && r.opaque == null && (r.state == "downloading" || r.state == "partial")

    /** v0.1.55's `OnlinePeaks.isPeakRecord`. */
    fun isPeakRecord(r: Record): Boolean = r.pack == null && r.opaque == null && r.area.maxZoom == 12 && r.area.demMaxZoom == 0

    /**
     * The pins v0.1.55's `Areas.changed` makes of [records] (the peak reads' own route pins left out: no stub is one): each pinned
     * record but a pack's, an opaque one by [opaquePinArea]'s box at [heapTiles], with its versions and elevation cap.
     */
    fun pins(records: List<Record>, heapTiles: Long): AreaPins {
        val pinned = records.filter { it.pinned && it.pack == null && !isPeakRecord(it) }
        val covers = pinned.map { r -> if (r.opaque != null) AreaPins.cover(opaquePinArea(r.area, heapTiles)) else pinCover(r.area) }
        val versions = pinned.map { it.versions }
        val demTops = pinned.map { r -> if (r.opaque == null && io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area)) -1 else r.area.demMaxZoom.takeIf { r.opaque == null } }
        val shallow = pinned.map { r -> r.opaque == null && io.github.jasondorjeshort.dystopo.routing.RoadsLayer.roadsOnly(r.area) }
        return AreaPins(covers, versions, demTops, shallow)
    }

    /** v0.1.55's `OnlineFetcher` tables `dropUnheld` reads. */
    val VERSION_OF = mapOf("dem" to "dem", "osm" to "osm", "glyphs" to "assets")
    val PINNED_NAMES = listOf("dem", "osm")
    val DERIVED_FROM_DEM = listOf("contours-", "shade-")

    /**
     * v0.1.55's `OnlineFetcher.dropUnheld`, its predicate for one cache key [k] of source [sourceKey] whose current versions are
     * [current], under [p]: true when `dropUnheld` deletes the tile.
     */
    fun dropUnheld(k: String, sourceKey: String, current: Map<String, String>, p: AreaPins): Boolean {
        if (current.isEmpty()) return false
        val parts = k.split('/', limit = 3)
        if (parts.size < 3 || parts[0] != sourceKey) return false
        val route = parts[1].substringBefore('@')
        val v = parts[1].substringAfter('@', "")
        val derived = DERIVED_FROM_DEM.any { route.startsWith(it) }
        val name = if (derived) "dem" else VERSION_OF[route]?.takeIf { it in PINNED_NAMES } ?: return false
        val cur = current[name] ?: return false
        return when {
            v == cur -> false
            derived -> true
            else -> AreaPins.tileOf(k)?.let { (z, x, y) -> !p.holds(sourceKey, name, v, z, x, y) } ?: true
        }
    }

    /** v0.1.55's `offPacksIn`: the maps a readable record names with `off`. */
    fun offPacksIn(main: String?, sibling: String?): Set<String> {
        if (main == null && sibling == null) return emptySet()
        return AreaFiles.decode(main, sibling).records.filter { it.off && it.opaque == null }.mapNotNull { it.pack }.toSet()
    }

    /** v0.1.55's `AreaDownload.fetchedFile`'s name: the walk's fetch log of a record, beside its manifest `<id>.json`. */
    fun fetchedFile(dir: File, id: String): File = File(dir, "$id.fetched.json")
}
