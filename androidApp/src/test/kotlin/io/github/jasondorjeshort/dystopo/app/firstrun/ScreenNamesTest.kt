package io.github.jasondorjeshort.dystopo.app.firstrun

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T79: every user-facing string that sends the user to a screen names one in [Screens], and every screen
 * there has a chip that opens it. The alpha told a fresh install "No server set (Settings)."; Settings had no
 * server field. This test cannot read a screen's fields, but it keeps the names honest: a message may only
 * name screens (and `Screen › Section` pairs) listed in one place, and that list is tied to the chips.
 */
class ScreenNamesTest {
    private val sources: List<File> = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** String literals on code lines (not comments), with `${Screens.X}` templates and `›` resolved. */
    private fun literals(file: File): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        val literal = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        file.readLines().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) return@forEachIndexed
            val code = raw.substringBefore(" // ")
            for (m in literal.findAll(code)) out += (i + 1) to resolve(m.groupValues[1])
        }
        return out
    }

    /** Every `const val` of [Screens] by name (T115: all of them, the settings groups included, not a fixed few). */
    private val constants: Map<String, String> = Screens::class.java.declaredFields
        .filter { it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .associate { f -> f.isAccessible = true; f.name to f.get(null) as String }

    private fun resolve(s: String): String {
        var t = s.replace("\\u203a", "›")
        for ((name, value) in constants) {
            t = t.replace("\${Screens.$name}", value).replace("\${io.github.jasondorjeshort.dystopo.app.firstrun.Screens.$name}", value)
        }
        return t
    }

    @Test
    fun messagesNameOnlyKnownScreens() {
        val problems = ArrayList<String>()
        var references = 0
        for (f in sources) for ((line, text) in literals(f)) {
            for (ref in ScreenRefs.find(text)) {
                references++
                ScreenRefs.problem(ref)?.let { problems += "${f.name}:$line \"$text\": $it" }
            }
        }
        assertEquals(emptyList(), problems, "messages naming screens that are not in Screens.ALL")
        assertTrue(references >= 4, "expected the first-run and pack-list messages to be found (found $references references)")
    }

    @Test
    fun everyScreenHasAChip() {
        val all = sources.joinToString("\n") { it.readText() }
        for (screen in Screens.ALL.keys) {
            val const = Screens::class.java.declaredFields.firstOrNull { f ->
                f.type == String::class.java && runCatching { f.isAccessible = true; f.get(null) }.getOrNull() == screen
            }?.name
            // A chip, or a clickable text link (the Share screen's "Share" in the tracks list), with the screen's label; T470: or
            // a button whose content description is the label (the Settings gear).
            val opener = Regex("""(?:Chip|BasicText)\(\s*(?:"${Regex.escape(screen)}"|Screens\.$const)\s*[,)]|contentDescription = Screens\.$const\b""")
            assertTrue(opener.containsMatchIn(all), "no Chip(\"$screen\") or text link with that label opens the $screen screen")
        }
        val settings = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/settings/SettingsPages.kt").readText() // T103: the sheet's rows
        assertTrue("BasicText(Screens.SOURCES" in settings, "the settings sheet has no Sources heading")
        val packs = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/packs/PacksScreen.kt").readText()
        assertTrue("\"From server\"" in packs, "the Offline maps list has no From server section")
    }

    @Test
    fun theSettingsGroupsAreSectionsOfSettings() {
        // T115 (T109's follow-up): each group of the settings list is a page a message or a help placement may name.
        val groups = io.github.jasondorjeshort.dystopo.app.settings.SettingsGroup.entries.map { it.title }
        assertEquals(groups.toSet(), Screens.SETTINGS_GROUPS)
        for (g in groups) assertEquals(null, ScreenRefs.problem(ScreenRefs.find("Set it in Settings › $g › Units.").single()))
        assertTrue(ScreenRefs.problem(ScreenRefs.find("Set it in Settings › Map choices.").single()) != null)
        assertEquals("Map options", constants["MAP_OPTIONS"])
    }

    @Test
    fun theCheckerCatchesUnknownScreens() {
        assertEquals(listOf("Downloads"), ScreenRefs.find("Open the Downloads screen to see it.").map { it.screen })
        assertTrue(ScreenRefs.problem(ScreenRefs.find("Set it in Preferences.").single()) != null)
        assertTrue(ScreenRefs.problem(ScreenRefs.find("Set one in Settings › Servers").single()) != null)
        assertEquals(null, ScreenRefs.problem(ScreenRefs.find("Set one in Settings › Sources ›").single()))
        assertEquals(null, ScreenRefs.problem(ScreenRefs.find("No server set (Settings).").single()))
        assertEquals(emptyList(), ScreenRefs.find("a 404 from the server (HTTP 404) in Overpass mode"))
        assertEquals(listOf(ScreenRefs.Ref("Settings", "Data and storage")), ScreenRefs.find("Settings › Data and storage › Sources › Mobile data")) // T115
        // T235 (ADR 0056 B1b): a screen whose name has two words is read whole, in all four forms.
        assertEquals(listOf(ScreenRefs.Ref("Offline maps", null)), ScreenRefs.find("or import one (Offline maps)."))
        assertEquals(listOf(ScreenRefs.Ref("Offline maps", null)), ScreenRefs.find("You can download later from Offline maps."))
        assertEquals(listOf(ScreenRefs.Ref("Offline maps", null)), ScreenRefs.find("Open the Offline maps list."))
        assertEquals(listOf(ScreenRefs.Ref("Offline maps", "From server")), ScreenRefs.find("Offline maps › From server"))
        assertEquals(null, ScreenRefs.problem(ScreenRefs.find("Settings › Offline maps").single()))
        assertEquals(null, ScreenRefs.problem(ScreenRefs.find("Choose one in Offline maps › From server.").single()))
        assertTrue(ScreenRefs.problem(ScreenRefs.find("Remove it in Offline maps › Downloads.").single()) != null)
        assertTrue(ScreenRefs.problem(ScreenRefs.find("or import pack files (Packs).").single()) != null) // the old name is no screen now
    }
}

/** Finds screen references in a message: `(Screen)`, `Screen › Section`, `in|from|open Screen.`, `the Screen screen|list|sheet`. */
object ScreenRefs {
    data class Ref(val screen: String, val section: String?)

    /**
     * A screen's name: T235 (ADR 0056 B1b), the names of [Screens.ALL] that have more than one word ("Offline maps"), longest
     * first, or one capitalised word (so an unknown screen is still caught).
     */
    private val WORD = Screens.ALL.keys.filter { ' ' in it }.sortedByDescending { it.length }
        .joinToString("") { Regex.escape(it) + "|" }.let { "(?:$it[A-Z][a-z]+)" }
    // T115: a deeper level of a path ("Settings › Data and storage › Sources › Mobile data") is not a screen of its own.
    private val arrow = Regex("(?<!› )($WORD) › ([A-Z][^.,;:)›]*)")
    private val paren = Regex("\\(($WORD)\\)")
    private val preposition = Regex("\\b(?:in|from|open|Open|In|From) ($WORD)(?=[.,;:)]|$| ›)")
    private val noun = Regex("\\b(?:the|The) ($WORD) (?:screen|list|sheet)\\b")

    fun find(text: String): List<Ref> {
        val refs = LinkedHashMap<Int, Ref>() // by start offset, so one place is one reference
        for (m in arrow.findAll(text)) refs[m.range.first] = Ref(m.groupValues[1], m.groupValues[2].trim())
        for (r in listOf(paren, preposition, noun)) for (m in r.findAll(text)) {
            val g = m.groups[1]!!
            if (refs.keys.none { it == g.range.first }) refs[g.range.first] = Ref(g.value, null)
        }
        return refs.values.toList()
    }

    fun problem(ref: Ref): String? {
        val sections = Screens.ALL[ref.screen] ?: return "'${ref.screen}' is not a screen (Screens.ALL: ${Screens.ALL.keys})"
        // The section is the start of what follows the arrow ("Settings › Sources to download maps").
        if (ref.section != null && sections.none { ref.section == it || ref.section.startsWith("$it ") }) return "'${ref.screen} › ${ref.section}' is not a section (${ref.screen} has $sections)"
        return null
    }
}
