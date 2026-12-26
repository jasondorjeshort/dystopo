package io.github.jasondorjeshort.dystopo.areas

/**
 * T443h (ADR 0060, S1 and Consistency; T443c's pure part): the versions one cell is held at. [versions] are the content
 * versions of the cell's live ledger records that were made whole (fetched-at above 0, not removed), oldest first by
 * fetched-at (ties by name), so [newest] is the version its tiles are served at (ADR 0060: "a tile is served at the newest
 * version present for its cell").
 */
data class CellVersionsHeld(val key: CellKey, val versions: List<String>) {
    val newest: String? get() = versions.lastOrNull()
    val oldest: String? get() = versions.firstOrNull()

    operator fun contains(version: String): Boolean = version in versions
}

/**
 * T443h: per cell the versions held ([CellVersionsHeld]), as [AreaPins] reads them. The phone (T443c) answers it from its
 * ledger; null for a cell the view knows nothing of (no record made whole, or a ledger still being built), and the
 * reader falls back to the area's own versions.
 */
fun interface CellVersionView {
    fun held(key: CellKey): CellVersionsHeld?

    companion object {
        /** No view: every reader keeps the covers' versions (today's rule). */
        val NONE = CellVersionView { null }
    }
}

/** T443h: "N of M places current": [current] of an area's [cells] (T573a: its blocks) are as the source has them. */
data class CurrentCells(val current: Int, val cells: Int) {
    val all: Boolean get() = current == cells

    fun json(): Map<String, Any?> = linkedMapOf("current" to current, "cells" to cells, "all" to all)
}

/**
 * T443h (ADR 0060, S1: "the area record keeps a per-source summary"): per source (the tile source's cache key) and content
 * name (`dem`, `osm`: a cell's route) the versions a want's cells are held at, each with the count of cells whose newest
 * version ([CellVersionsHeld.newest]) it is, oldest first. A cell is counted once, under the version it is served at, so
 * the counts of one name add up to its cells held.
 *
 * Kept as a JSON value in the want's `progress` under [KEY] ([WantView.PROGRESS_KEYS]; ADR 0079's amendment of 2026-12-05:
 * T444c's store comes before T443c, so no build writes it on an area record, and v0.1.54 sees stubs only):
 * `{"<source>": {"dem": [{"version": "best-v2.a", "cells": 30}, {"version": "best-v2.b", "cells": 77}], "osm": [...]}}`.
 *
 * T573a: written by the apps before the blocks, and read here so that the stubs they are left ([versionMaps]) still name every
 * version of a map whose refresh they had cut off. Nothing writes it any more: what is newer is known by block.
 */
data class CellVersionSummary(val sources: Map<String, Map<String, List<Held>>>) {
    /** One version of a name and the cells served at it. */
    data class Held(val version: String, val cells: Int)

    /**
     * The version maps (source to name to version) the record and its stubs carry: the first takes each name's oldest version
     * (the record's `versions`), the k-th its k-th oldest, or its newest where it has fewer. Always at least one map.
     */
    fun versionMaps(): List<Map<String, Map<String, String>>> {
        val n = sources.values.flatMap { it.values }.maxOfOrNull { it.size } ?: 0
        return (0 until maxOf(n, 1)).map { k ->
            sources.mapNotNull { (source, names) ->
                val m = names.filterValues { it.isNotEmpty() }.mapValues { (_, held) -> held[minOf(k, held.size - 1)].version }
                if (m.isEmpty()) null else source to m
            }.toMap()
        }
    }

    /** The JSON value kept under [KEY]. */
    fun json(): Map<String, Any?> = sources.mapValues { (_, names) ->
        names.mapValues { (_, held) -> held.map { linkedMapOf<String, Any?>("version" to it.version, "cells" to it.cells) } }
    }

    companion object {
        /** The key in the want's `progress`. */
        const val KEY = "cellVersions"

        /** [v] as [json] writes it; null when it is not an object. An entry without a version or a count is skipped. */
        fun parse(v: Any?): CellVersionSummary? {
            val m = v as? Map<*, *> ?: return null
            return CellVersionSummary(
                m.mapNotNull { (source, names) ->
                    if (source !is String || names !is Map<*, *>) return@mapNotNull null
                    source to names.mapNotNull { (name, list) ->
                        if (name !is String) return@mapNotNull null
                        name to (list as? List<*>).orEmpty().mapNotNull { e ->
                            val o = e as? Map<*, *> ?: return@mapNotNull null
                            val ver = o["version"] as? String ?: return@mapNotNull null
                            val cells = (o["cells"] as? Number)?.toInt()?.takeIf { it >= 0 } ?: return@mapNotNull null
                            Held(ver, cells)
                        }
                    }.toMap()
                }.toMap(),
            )
        }
    }
}

/** T443h (ADR 0060, S1; T443c's pure part): the versions per cell, from the ledger's records. Pure: nothing here reads a file or a clock. */
object CellVersions {
    /** [key]'s versions held among [records] (the live records of the key): those made whole, oldest first; null when none. */
    fun held(key: CellKey, records: List<CellRecord>): CellVersionsHeld? {
        val whole = records.filter { it.key == key && !it.removed && it.fetchedAtMs > 0 }
        if (whole.isEmpty()) return null
        val latest = HashMap<String, Long>()
        for (r in whole) latest[r.version] = maxOf(latest[r.version] ?: 0L, r.fetchedAtMs)
        return CellVersionsHeld(key, latest.entries.sortedWith(compareBy({ it.value }, { it.key })).map { it.key })
    }
}
