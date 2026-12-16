package io.github.jasondorjeshort.dystopo.app.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.help.HelpRegistry
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.app.help.HelpUi
import io.github.jasondorjeshort.dystopo.app.objectStateOf
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/**
 * T503: search in Settings (pure, `SettingsSearchTest`). What a search finds is a row of a settings page ([SettingsRow]) with
 * the help texts placed on it (`placed` "Settings › <page> › <row label> ..."; a help text on a screen the row opens, as
 * Storage's are, counts as the row's), plus each help text placed on a page under no row's label (the Map options rows, which
 * `MapOptionsSection` draws as one row) as an entry of its own. An entry answers to its titles (the row's label and its help
 * texts' titles), its keywords (the help texts' [HelpText.keywords] and [ROW_KEYWORDS] for a row with no help) and its help
 * bodies in the user's units. A query's words each match the start of a word, case and accents aside; a unit's symbol and its
 * words match each other ("miles" finds "3 mi", "ft" finds "feet"). A hit ranks by the weakest field any of its words needed:
 * title, then keyword, then body; within a field, in page order (the groups in list order, the rows in page order).
 */
object SettingsSearch {
    enum class Field(val key: String) { TITLE("title"), KEYWORD("keyword"), BODY("body") }

    /**
     * One thing a search finds. [id] is `row:<row id>` for a row, else the help text's key; [titles] are what it answers to by
     * title, the first the one the hit list shows unless another title matched; [row] is the row the page scrolls to, and
     * [icon] the help key whose question mark it scrolls to first when that is on the page (an entry of its own).
     */
    class Entry(
        val id: String,
        val group: SettingsGroup,
        val row: SettingsRow,
        val icon: String?,
        val titles: List<String>,
        val keywords: List<String>,
        val body: String,
    ) {
        internal val titleWords = titles.map { words(it) }
        internal val keywordWords = keywords.map { words(it) }
        internal val bodyWords = words(body)

        /** The line under the title in the hit list: the page, and the row when the title shown is not the row's own. */
        fun where(shown: String): String = if (icon != null || shown == row.label) group.title else "${group.title} › ${row.label}"
    }

    /** A hit: its [entry], the weakest [field] its words needed, the [title] the list shows and what [matched] (for the JSON). */
    class Hit(val entry: Entry, val field: Field, val title: String, val matched: String) {
        val where: String get() = entry.where(title)

        fun json(): Map<String, Any?> = linkedMapOf(
            "id" to entry.id, "title" to title, "where" to where, "group" to entry.group.id, "row" to entry.row.id,
            "icon" to entry.icon, "field" to field.key, "matched" to matched,
        )
    }

    /**
     * T503: words for the rows with no help text of their own, which would otherwise answer to their label alone (ADR 0031:
     * the coordinator's first list, for the owner to adjust). A row with help takes its words from the help's `keywords`.
     */
    val ROW_KEYWORDS: Map<SettingsRow, List<String>> = mapOf(
        SettingsRow.OFFLINE_AREAS to listOf("download", "packs", "areas", "no signal"),
        SettingsRow.UPDATES to listOf("version", "upgrade", "install"),
        SettingsRow.DIAGNOSTICS to listOf("memory", "diagnostics"),
        SettingsRow.REPORTS to listOf("bug", "crash", "feedback", "issue"),
        SettingsRow.CREDITS to listOf("attribution", "licence", "license", "copyright", "data sources"),
    )

    /** The unit symbols and their words: each one found in a text also finds the others (all lower case, no accents). */
    private val UNIT_WORDS: Map<String, List<String>> = listOf(
        listOf("ft", "feet", "foot"),
        listOf("mi", "mile", "miles"),
        listOf("m", "metre", "metres", "meter", "meters"),
        listOf("km", "kilometre", "kilometres", "kilometer", "kilometers"),
        listOf("cm", "centimetre", "centimetres", "centimeter", "centimeters"),
        listOf("f", "fahrenheit"),
        listOf("c", "celsius"),
        listOf("min", "minute", "minutes"),
        listOf("mbar", "millibar", "millibars"),
        listOf("hpa", "hectopascal", "hectopascals"),
    ).flatMap { g -> g.map { w -> w to (g - w) } }.toMap()

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val MARKS = Regex("\\p{M}+")
    private val SPACE = Regex("\\s+")

    private fun plain(text: String): String = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(MARKS, "")

    /** A query's words: lower case, no accents, split at anything but a letter or a digit. */
    fun queryWords(query: String): List<String> = plain(query).split(SPLIT).filter { it.isNotEmpty() }

    /**
     * A text's words as a query matches them: split at anything but a letter or a digit, each whitespace-separated piece also
     * whole without its marks ("Wi-Fi" gives "wi", "fi" and "wifi"; "1,000" gives "1000"), and a unit's other words beside it.
     */
    fun words(text: String): Set<String> {
        val p = plain(text)
        val out = LinkedHashSet<String>()
        for (w in p.split(SPLIT)) if (w.isNotEmpty()) { out += w; UNIT_WORDS[w]?.let { out += it } }
        for (chunk in p.split(SPACE)) chunk.replace(SPLIT, "").takeIf { it.isNotEmpty() }?.let { out += it }
        return out
    }

    private fun Set<String>.has(q: String) = any { it.startsWith(q) }

    /**
     * The entries of [help] (the registry's texts placed in Settings; others are left out) and of every row, in page order,
     * with the bodies in [units]. A help text whose third place names a row of its page joins that row; one that names none is
     * an entry of its own, after its page's first row (the Map options rows, inside that page's first row).
     */
    fun entries(units: ContourUnits, help: List<HelpText> = HelpRegistry.all): List<Entry> {
        val byRow = LinkedHashMap<SettingsRow, MutableList<HelpText>>()
        val own = LinkedHashMap<SettingsGroup, MutableList<HelpText>>()
        for (h in help) {
            val parts = h.placed.split(" › ")
            if (parts.size < 2 || parts[0] != Screens.SETTINGS) continue
            // "Settings › Sources › ...": a row named straight after Settings, as messages name the server field's.
            val direct = SettingsRow.entries.firstOrNull { it.label == parts[1] }
            if (direct != null && SettingsGroup.entries.none { it.title == parts[1] }) {
                byRow.getOrPut(direct) { mutableListOf() } += h
                continue
            }
            val group = SettingsGroup.entries.firstOrNull { it.title == parts[1] } ?: continue
            val row = parts.getOrNull(2)?.let { label -> SettingsLayout.rows(group).firstOrNull { it.label == label } }
            if (row != null) byRow.getOrPut(row) { mutableListOf() } += h else own.getOrPut(group) { mutableListOf() } += h
        }
        val out = ArrayList<Entry>()
        for (g in SettingsGroup.entries) {
            val rows = SettingsLayout.rows(g)
            for ((i, row) in rows.withIndex()) {
                val hs = byRow[row].orEmpty()
                val titles = (listOf(row.label) + hs.map { it.title }).distinctBy { plain(it) }
                val keywords = (ROW_KEYWORDS[row].orEmpty() + hs.flatMap { it.keywords }).distinct()
                out += Entry("row:${row.id}", g, row, null, titles, keywords, hs.joinToString(" ") { it.text(units) })
                if (i == 0) for (h in own[g].orEmpty()) out += Entry(h.key, g, row, h.key, listOf(h.title), h.keywords, h.text(units))
            }
        }
        return out
    }

    /** The hits of [query] among [entries], title hits first, then keyword, then body, each in page order; none for no words. */
    fun search(query: String, entries: List<Entry>): List<Hit> {
        val q = queryWords(query)
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (e in entries) {
            val fields = q.map { w ->
                when {
                    e.titleWords.any { it.has(w) } -> Field.TITLE
                    e.keywordWords.any { it.has(w) } -> Field.KEYWORD
                    e.bodyWords.has(w) -> Field.BODY
                    else -> null
                }
            }
            if (null in fields) continue
            val weakest = fields.maxOf { it!! }
            // The title shown: the first title every word matched by title, else the entry's first.
            val titleWords = q.filter { w -> e.titleWords.any { it.has(w) } }
            val shown = if (titleWords.isEmpty()) e.titles[0]
            else e.titles.indices.firstOrNull { i -> titleWords.all { e.titleWords[i].has(it) } }?.let { e.titles[it] } ?: e.titles[0]
            val matched = when (weakest) {
                Field.TITLE -> shown
                Field.KEYWORD -> e.keywords.indices.firstOrNull { i -> q.any { e.keywordWords[i].has(it) && e.titleWords.none { t -> t.has(it) } } }?.let { e.keywords[it] } ?: e.keywords.firstOrNull().orEmpty()
                Field.BODY -> snippet(e.body, q.first { w -> e.titleWords.none { it.has(w) } && e.keywordWords.none { it.has(w) } })
            }
            hits += Hit(e, weakest, shown, matched)
        }
        return hits.withIndex().sortedWith(compareBy({ it.value.field.ordinal }, { it.index })).map { it.value }
    }

    /** About [SNIPPET] characters of [body] around the first word that starts with [word] (the body's start when it is a unit's other word). */
    internal fun snippet(body: String, word: String): String {
        if (body.length <= SNIPPET) return body
        val at = (Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word)).find(plain(body))?.range?.first ?: 0).coerceIn(0, body.length)
        var from = (at - SNIPPET / 3).coerceAtLeast(0)
        if (from > 0) from = body.indexOf(' ', from).let { if (it in from until at) it + 1 else from }
        var to = (from + SNIPPET).coerceAtMost(body.length)
        if (to < body.length) to = body.lastIndexOf(' ', to).let { if (it > at) it else to }
        return (if (from > 0) "…" else "") + body.substring(from, to).trim() + (if (to < body.length) "…" else "")
    }

    private const val SNIPPET = 80

    /** `GET /settings/search?q=`: the query, the units, how many entries there are and the hits in order. */
    fun json(query: String, units: ContourUnits, entries: List<Entry> = entries(units)): Map<String, Any?> {
        val hits = search(query, entries)
        return linkedMapOf(
            "query" to query, "words" to queryWords(query), "units" to units.name.lowercase(), "entries" to entries.size,
            "count" to hits.size, "hits" to hits.map { it.json() },
        )
    }
}

/**
 * T503: the search box atop Settings ([query], Compose state, main thread) and the hit a tap opened ([pending], until its page
 * has scrolled to it; [opened] then says where it went, for `GET /settings/search`). Closing Settings clears both.
 */
object SettingsSearchUi {
    var query by objectStateOf("")

    var pending by objectStateOf<SettingsSearch.Entry?>(null)
        private set

    /** The last opened hit: `id`, `group`, `row`, `icon`, then `scrolled`, `by` (`icon` or `row`), `targetTopPx`, `viewportTopPx`, `onScreen`. */
    @Volatile var opened: Map<String, Any?>? = null

    /** The hits the list drew last (their ids, in order). */
    @Volatile var shown: List<String> = emptyList()

    /** Opens [e]'s page (from the list, so Back returns to the hits); the page scrolls to it once laid out. Main thread. */
    fun open(e: SettingsSearch.Entry) {
        opened = linkedMapOf("id" to e.id, "group" to e.group.id, "row" to e.row.id, "icon" to e.icon, "scrolled" to false)
        pending = e
        SettingsUi.showPage(e.group)
    }

    /** The page scrolled to [e] (or could not: [result] says how). */
    internal fun scrolled(e: SettingsSearch.Entry, result: Map<String, Any?>) {
        if (pending === e) pending = null
        opened = linkedMapOf<String, Any?>("id" to e.id, "group" to e.group.id, "row" to e.row.id, "icon" to e.icon) + result
    }

    fun clear() {
        query = ""
        pending = null
        shown = emptyList()
    }
}

/** T503: the box's empty hit list (ADR 0031: the coordinator's wording, for the owner to adjust). */
internal fun noMatchLine(query: String): String = "No setting matches \u201C${query.trim()}\u201D"

/**
 * T503: the hits of the box's query ([SettingsSearchUi.query]) in [SettingsSearch]'s order, in place of the list of groups:
 * each its title and, under it, where it is ([SettingsSearch.Hit.where]); a tap opens its page scrolled to it
 * ([SettingsSearchUi.open], [ScrollToHit]). With none, a line says so.
 */
@Composable
internal fun SearchHits() {
    val rev = SettingsUi.revision // a unit's change reads the bodies again
    val query = SettingsSearchUi.query
    val units = AppSettings.units
    val hits = remember(query, units, rev) { SettingsSearch.search(query, SettingsSearch.entries(units)) }
    SideEffect { SettingsSearchUi.shown = hits.map { it.entry.id } }
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hits.isEmpty()) BasicText(noMatchLine(query), Modifier.padding(horizontal = 10.dp, vertical = 10.dp), style = TextStyle(color = Muted, fontSize = 14.sp))
        for (h in hits) {
            Column(
                Modifier.fillMaxWidth()
                    .clickable { focus.clearFocus(); SettingsSearchUi.open(h.entry) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BasicText(h.title, style = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
                BasicText(h.where, style = TextStyle(color = Muted, fontSize = 12.sp))
            }
        }
    }
}

/** T503: where each row of the open page was last placed (its top in window px; main thread), for [ScrollToHit]. */
private val rowTops = HashMap<String, Float>()

/** T503: notes where [row] is on its page ([rowTops]). */
internal fun Modifier.searchRow(row: SettingsRow): Modifier = onGloballyPositioned { rowTops[row.id] = it.positionInWindow().y }

/**
 * T503: on [group]'s page, while a hit of it waits ([SettingsSearchUi.pending]): once the page is laid out, scrolls [scroll]
 * so the hit's help icon (an entry of its own, when the icon is drawn) or its row stands [MARGIN] under the page's top
 * ([viewportTop], window px), or as near as the page's end allows; then tells [SettingsSearchUi.scrolled] where it went.
 */
@Composable
internal fun ScrollToHit(group: SettingsGroup, scroll: ScrollState, viewportTop: () -> Float) {
    val e = SettingsSearchUi.pending?.takeIf { it.group == group } ?: return
    val margin = with(LocalDensity.current) { MARGIN.toPx() }
    LaunchedEffect(e) {
        withFrameNanos { }
        withFrameNanos { } // laid out and placed: the rows and the icons have noted where they are
        fun top(): Pair<String, Float>? =
            e.icon?.let { k -> HelpUi.anchors[k]?.let { "icon" to it.top.toFloat() } } ?: rowTops[e.row.id]?.let { "row" to it }
        val t = top()
        if (t == null) {
            SettingsSearchUi.scrolled(e, mapOf("scrolled" to false, "error" to "${e.row.id} is not on the page"))
            return@LaunchedEffect
        }
        scroll.scrollTo((scroll.value + t.second - viewportTop() - margin).roundToInt().coerceIn(0, scroll.maxValue))
        withFrameNanos { }
        withFrameNanos { }
        val after = top()?.second
        val vt = viewportTop()
        SettingsSearchUi.scrolled(
            e,
            linkedMapOf(
                "scrolled" to true, "by" to t.first, "scrollPx" to scroll.value, "maxScrollPx" to scroll.maxValue,
                "targetTopPx" to after?.roundToInt(), "viewportTopPx" to vt.roundToInt(), "onScreen" to (after != null && after >= vt - 1f),
            ),
        )
    }
}

/** T503: how far under the page's top a hit's row stands once scrolled to. */
private val MARGIN = 8.dp
