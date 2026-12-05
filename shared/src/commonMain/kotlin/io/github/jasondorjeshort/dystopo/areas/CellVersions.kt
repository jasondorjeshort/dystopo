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
 * ledger ([of]); null for a cell the view knows nothing of (no record made whole, or a ledger still being built), and the
 * reader falls back to the area's own versions.
 */
fun interface CellVersionView {
    fun held(key: CellKey): CellVersionsHeld?

    companion object {
        /** No view: every reader keeps the covers' versions (today's rule). */
        val NONE = CellVersionView { null }

        /** The view of [ledger] ([CellVersions.held]). */
        fun of(ledger: CellLedgerView) = CellVersionView { key -> CellVersions.held(key, ledger.records(key)) }
    }
}

/** T443h: "N of M places current": [current] cells of [cells] served at the source's current version. */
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
 * A want without the key (every want a v0.1.54 record made) reads as one version over all its cells: its `versions`
 * ([fromProgress]). The record's `versions` keeps its shape and holds the oldest version still held ([oldest]), so v0.1.54
 * and T444's stubs read the record as today; a want held at several versions writes one stub per map of [versionMaps].
 *
 * Read during composition (`Areas.older`, `AreasScreen.kt:465`, from T443c): [older] and [current] read this value alone,
 * never the ledger.
 */
data class CellVersionSummary(val sources: Map<String, Map<String, List<Held>>>) {
    /** One version of a name and the cells served at it. */
    data class Held(val version: String, val cells: Int)

    val isEmpty: Boolean get() = sources.values.all { names -> names.values.all { it.isEmpty() } }

    /** The versions [name] of [source] is held at, oldest first. */
    fun versions(source: String, name: String): List<String> = sources[source]?.get(name).orEmpty().map { it.version }

    /**
     * The names of [source] held at a version other than [current] gives (`AreaPins.older` over every version held): a name
     * either side does not know, or with no version, is not compared.
     */
    fun older(source: String, current: Map<String, String>): List<String> =
        sources[source].orEmpty().filter { (name, held) -> current[name].let { c -> !c.isNullOrEmpty() && held.any { it.version.isNotEmpty() && it.version != c } } }
            .keys.sorted()

    /** "N of M places current" for [source]: the cells of every name, those served at [current]'s version (any, where it gives none). */
    fun current(source: String, current: Map<String, String>): CurrentCells {
        var n = 0
        var m = 0
        for ((name, held) in sources[source].orEmpty()) {
            val c = current[name]
            for (h in held) {
                m += h.cells
                if (c.isNullOrEmpty() || h.version == c) n += h.cells
            }
        }
        return CurrentCells(n, m)
    }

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

    /** The record's `versions`: each name's oldest version still held. */
    fun oldest(): Map<String, Map<String, String>> = versionMaps().first()

    /**
     * One cell of [name] at [source] now served at [to], where it was at [from] (null: newly held). [from]'s count drops (gone
     * at 0), [to]'s rises, a new version taking the newest place. For a summary counted from the ledger ([CellVersions.summary])
     * or parsed; a want read without the key counts its cells only when [fromProgress] is given them.
     */
    fun moved(source: String, name: String, from: String?, to: String): CellVersionSummary {
        if (from == to) return this
        val held = sources[source]?.get(name).orEmpty().toMutableList()
        if (from != null) {
            val i = held.indexOfFirst { it.version == from }
            if (i >= 0) if (held[i].cells <= 1) held.removeAt(i) else held[i] = Held(from, held[i].cells - 1)
        }
        val j = held.indexOfFirst { it.version == to }
        if (j >= 0) held[j] = Held(to, held[j].cells + 1) else held += Held(to, 1)
        val names = sources[source].orEmpty() + (name to held.toList())
        return CellVersionSummary(sources + (source to names))
    }

    /** The JSON value kept under [KEY]. */
    fun json(): Map<String, Any?> = sources.mapValues { (_, names) ->
        names.mapValues { (_, held) -> held.map { linkedMapOf<String, Any?>("version" to it.version, "cells" to it.cells) } }
    }

    companion object {
        /** The key in the want's `progress`. */
        const val KEY = "cellVersions"

        val EMPTY = CellVersionSummary(emptyMap())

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

        /**
         * One version over all cells: each name of [versions] (a record's or `progress`'s `versions`) held at its version by
         * every cell of [wanted] of that source and route (0 where [wanted] is not given).
         */
        fun uniform(versions: Map<String, Map<String, String>>, wanted: CellSet = CellSet.EMPTY): CellVersionSummary {
            val counts = HashMap<Pair<String, String>, Int>()
            wanted.forEach { c -> val k = c.key.source to c.key.route; counts[k] = (counts[k] ?: 0) + 1 }
            return CellVersionSummary(versions.mapValues { (source, names) -> names.mapValues { (name, v) -> listOf(Held(v, counts[source to name] ?: 0)) } })
        }

        /**
         * The summary of a want's [progress]: its [KEY] value, or without one (a want made from a v0.1.54 record, or before
         * T443c writes it) one version over all cells ([uniform] of its `versions`, counted over [wanted]).
         */
        fun fromProgress(progress: Map<String, Any?>, wanted: CellSet = CellSet.EMPTY): CellVersionSummary =
            parse(progress[KEY]) ?: uniform(Want.versionsOf(progress["versions"]), wanted)
    }
}

/**
 * T443h (ADR 0060, S1; T443c's pure part): the versions per cell from the ledger, "N of M current" for a want, and the
 * want's summary ([CellVersionSummary]). Pure: the ledger is read through [CellLedgerView], nothing here reads a file or a
 * clock.
 */
object CellVersions {
    /** [key]'s versions held among [records] (the live records of the key): those made whole, oldest first; null when none. */
    fun held(key: CellKey, records: List<CellRecord>): CellVersionsHeld? {
        val whole = records.filter { it.key == key && !it.removed && it.fetchedAtMs > 0 }
        if (whole.isEmpty()) return null
        val latest = HashMap<String, Long>()
        for (r in whole) latest[r.version] = maxOf(latest[r.version] ?: 0L, r.fetchedAtMs)
        return CellVersionsHeld(key, latest.entries.sortedWith(compareBy({ it.value }, { it.key })).map { it.key })
    }

    /** The newest version [key] is held at in [ledger] (the one its tiles are served at); null when none. */
    fun newest(key: CellKey, ledger: CellLedgerView): String? = held(key, ledger.records(key))?.newest

    /**
     * "N of M places current" for the cells of [wanted]: M every wanted cell, N those whose newest version is [current]'s for
     * their route (a route [current] names with no version, or not at all, is not compared: any version held counts). A cell
     * held at no version is not current.
     */
    fun current(wanted: CellSet, ledger: CellLedgerView, current: Map<String, String>): CurrentCells {
        var n = 0
        var m = 0
        wanted.forEach { c ->
            m++
            val newest = newest(c.key, ledger)
            val want = current[c.key.route]
            if (newest != null && (want.isNullOrEmpty() || newest == want)) n++
        }
        return CurrentCells(n, m)
    }

    /**
     * The summary of [wanted]'s cells in [ledger]: each cell held at any version counted under its newest; a name's versions
     * ordered by the earliest fetched-at among the cells counted under each (ties by name). Cells held at no version are not
     * counted.
     */
    fun summary(wanted: CellSet, ledger: CellLedgerView): CellVersionSummary {
        class Tally(var cells: Int, var since: Long)
        val byName = LinkedHashMap<Pair<String, String>, HashMap<String, Tally>>()
        wanted.forEach { c ->
            val records = ledger.records(c.key)
            val h = held(c.key, records) ?: return@forEach
            val v = h.newest!!
            val at = records.filter { it.version == v && !it.removed }.maxOf { it.fetchedAtMs }
            val t = byName.getOrPut(c.key.source to c.key.route) { HashMap() }.getOrPut(v) { Tally(0, at) }
            t.cells++
            t.since = minOf(t.since, at)
        }
        val sources = LinkedHashMap<String, LinkedHashMap<String, List<CellVersionSummary.Held>>>()
        for ((sn, tallies) in byName) {
            val held = tallies.entries.sortedWith(compareBy({ it.value.since }, { it.key })).map { CellVersionSummary.Held(it.key, it.value.cells) }
            sources.getOrPut(sn.first) { LinkedHashMap() }[sn.second] = held
        }
        return CellVersionSummary(sources)
    }
}
