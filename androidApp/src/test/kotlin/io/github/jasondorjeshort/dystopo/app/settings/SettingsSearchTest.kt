package io.github.jasondorjeshort.dystopo.app.settings

import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.help.HelpRegistry
import io.github.jasondorjeshort.dystopo.app.help.HelpText
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T503: search in Settings, the matcher ([SettingsSearch]) on made-up help texts and on the app's own. */
class SettingsSearchTest {
    private fun at(g: SettingsGroup, row: String) = "${Screens.SETTINGS} › ${g.title} › $row"

    private fun ids(q: String, units: ContourUnits = ContourUnits.METERS) =
        SettingsSearch.search(q, SettingsSearch.entries(units)).map { it.entry.id }

    private fun hit(q: String, id: String, units: ContourUnits = ContourUnits.METERS) =
        SettingsSearch.search(q, SettingsSearch.entries(units)).firstOrNull { it.entry.id == id }

    @Test
    fun aTitleBeforeAKeywordBeforeABody() {
        // Page order is Data and storage, then Units and display, then About and advanced: the ranking overrides it.
        val help = listOf(
            HelpText("t.body", "One", at(SettingsGroup.DATA, Screens.SOURCES)) { "Paint a zebra crossing." },
            HelpText("t.keyword", "Two", at(SettingsGroup.DISPLAY, "Units"), keywords = listOf("zebra")) { "Nothing to see." },
            HelpText("t.title", "Zebra lines", at(SettingsGroup.ABOUT, "Credits")) { "Stripes." },
        )
        val hits = SettingsSearch.search("Zeb", SettingsSearch.entries(ContourUnits.METERS, help))
        assertEquals(listOf("row:credits", "row:units", "row:sources"), hits.map { it.entry.id })
        assertEquals(listOf(SettingsSearch.Field.TITLE, SettingsSearch.Field.KEYWORD, SettingsSearch.Field.BODY), hits.map { it.field })
        assertEquals("Zebra lines", hits[0].title)
        assertEquals("${SettingsGroup.ABOUT.title} › Credits", hits[0].where, "a help title names its row")
        assertEquals("Units", hits[1].title)
        assertEquals("zebra", hits[1].matched)
        assertTrue("zebra" in hits[2].matched, hits[2].matched)
    }

    @Test
    fun gpsOnTheAppsOwnTexts() {
        val hits = SettingsSearch.search("gps", SettingsSearch.entries(ContourUnits.METERS))
        val fields = hits.map { it.field }
        assertEquals(fields.sorted(), fields, "title hits, then keyword, then body: $fields")
        assertEquals(SettingsSearch.Field.TITLE, hit("gps", "row:navStale")?.field)
        assertEquals("Navigation: GPS fix stale after", hit("gps", "row:navStale")?.title)
        // The Horizon view's row answers by its screen's "Check my GPS", and says where that is.
        val horizon = assertNotNull(hit("gps", "row:gnssStatus"))
        assertEquals(SettingsSearch.Field.TITLE, horizon.field)
        assertEquals("Check my GPS", horizon.title)
        assertEquals("${SettingsGroup.NAVIGATION.title} › Horizon view", horizon.where)
        val network = assertNotNull(hit("gps", "row:trackFallback"), "Network location answers to GPS by its keyword")
        assertEquals(SettingsSearch.Field.KEYWORD, network.field)
        assertEquals("GPS", network.matched)
        assertEquals("Recording: Network location", network.title)
        assertTrue(fields.contains(SettingsSearch.Field.BODY), "some help text says GPS: $fields")
        assertEquals(hits.size, hits.map { it.entry.id }.toSet().size, "one hit per entry")
    }

    @Test
    fun unitsMatchTheirWords() {
        // Spoken water: "3 mi" in feet, "5 km" in metres.
        assertEquals(SettingsSearch.Field.BODY, hit("miles", "row:waterSpoken", ContourUnits.FEET)?.field)
        assertNull(hit("miles", "row:waterSpoken", ContourUnits.METERS))
        assertEquals(SettingsSearch.Field.BODY, hit("kilometres", "row:waterSpoken", ContourUnits.METERS)?.field)
        assertEquals(SettingsSearch.Field.BODY, hit("kilometers", "row:waterSpoken", ContourUnits.METERS)?.field)
        assertNull(hit("kilometres", "row:waterSpoken", ContourUnits.FEET))
        // And on a made-up text, both ways, with a thousands separator.
        val help = listOf(HelpText("t.units", "Gap", at(SettingsGroup.NAVIGATION, "Route snap")) { u -> if (u == ContourUnits.FEET) "Past 1,000 ft of doubt." else "Past 300 metres of doubt." })
        assertEquals(listOf("row:routeSnap"), SettingsSearch.search("feet", SettingsSearch.entries(ContourUnits.FEET, help)).map { it.entry.id })
        assertEquals(listOf("row:routeSnap"), SettingsSearch.search("1000", SettingsSearch.entries(ContourUnits.FEET, help)).map { it.entry.id })
        assertEquals(listOf("row:routeSnap"), SettingsSearch.search("meters", SettingsSearch.entries(ContourUnits.METERS, help)).map { it.entry.id }) // "metres" spelled the other way
        assertTrue(SettingsSearch.search("feet", SettingsSearch.entries(ContourUnits.METERS, help)).none { it.entry.id == "row:routeSnap" })
        assertTrue("feet" in SettingsSearch.words("1,000 ft") && "1000" in SettingsSearch.words("1,000 ft"))
        assertTrue("wifi" in SettingsSearch.words("Wi-Fi") && "fi" in SettingsSearch.words("Wi-Fi"))
    }

    @Test
    fun aRowWithNoHelpMatchesByTitle() {
        assertTrue(HelpRegistry.all.none { it.placed.startsWith(at(SettingsGroup.ABOUT, "Credits")) }, "Credits has no help text")
        val credits = assertNotNull(hit("credits", "row:credits"))
        assertEquals(SettingsSearch.Field.TITLE, credits.field)
        assertEquals("Credits", credits.title)
        assertEquals(SettingsGroup.ABOUT.title, credits.where)
        assertEquals("row:credits", ids("credits").first())
        // A row with no help answers to its own words too.
        assertEquals(SettingsSearch.Field.KEYWORD, hit("crash", "row:reports")?.field)
        assertEquals(SettingsSearch.Field.TITLE, hit("offline", "row:offlineAreas")?.field)
    }

    @Test
    fun theMapOptionsRowsAreEntriesOfTheirOwn() {
        val night = assertNotNull(hit("night", "map.night"))
        assertEquals(SettingsSearch.Field.TITLE, night.field)
        assertEquals(SettingsGroup.MAP, night.entry.group)
        assertEquals("map.night", night.entry.icon, "the page scrolls to its question mark")
        assertEquals(SettingsRow.MAP_OPTIONS, night.entry.row, "else to Map options, the page's first row")
        assertEquals(SettingsGroup.MAP.title, night.where)
        assertEquals(SettingsSearch.Field.KEYWORD, hit("dark", "map.night")?.field)
    }

    @Test
    fun aScreensHelpJoinsTheRowThatOpensIt() {
        val budget = assertNotNull(hit("cache budget", "row:storage"), "Storage's own help texts count as the Storage row's")
        assertEquals(SettingsSearch.Field.TITLE, budget.field)
        assertEquals("Cache budget", budget.title)
        assertEquals("${SettingsGroup.DATA.title} › ${Screens.STORAGE}", budget.where)
        assertNull(budget.entry.icon)
    }

    @Test
    fun everyRowAndEverySettingsHelpTextIsFound() {
        val entries = SettingsSearch.entries(ContourUnits.METERS)
        val rowOrder = entries.filter { it.icon == null }.map { it.row }
        assertEquals(SettingsGroup.entries.flatMap { SettingsLayout.rows(it) }, rowOrder, "a row each, in page order")
        val settingsHelp = HelpRegistry.all.filter { it.placed.startsWith("${Screens.SETTINGS} › ") }
        val own = entries.mapNotNull { it.icon }
        for (h in settingsHelp) {
            val parts = h.placed.split(" › ")
            val inEntry = h.key in own || entries.any { e ->
                e.icon == null && e.titles.any { it.equals(h.title, ignoreCase = true) } && (parts.getOrNull(2) == e.row.label || parts[1] == e.row.label)
            }
            assertTrue(inEntry, "${h.key} (${h.placed}) is in no entry")
        }
        for (k in SettingsSearch.ROW_KEYWORDS.keys) {
            assertTrue(settingsHelp.none { it.placed.split(" › ").getOrNull(2) == k.label && it.placed.split(" › ")[1] == k.group.title }, "$k has help: its words go in the help's keywords")
        }
    }

    @Test
    fun wordsAndNoWords() {
        assertEquals(emptyList(), ids(""))
        assertEquals(emptyList(), ids("  ,  "))
        assertEquals(emptyList(), ids("qqzzxx"))
        // Every word must match; each at the start of a word, case and accents aside.
        assertTrue("row:turnDeadline" in ids("TURN back"))
        assertTrue("row:turnDeadline" !in ids("turn qqzzxx"))
        assertTrue("row:units" in ids("Únits"))
        assertTrue(ids("nits").none { it == "row:units" }, "a word matches at its start only")
    }

    @Test
    fun aSnippetHoldsTheWord() {
        val body = "One two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen."
        val s = SettingsSearch.snippet(body, "fifteen")
        assertTrue("fifteen" in s && s.startsWith("…") && s.length <= 84, s)
        assertEquals("Short.", SettingsSearch.snippet("Short.", "short"))
    }

    @Test
    fun theJsonHasTheHitsInOrder() {
        val j = SettingsSearch.json("gps", ContourUnits.METERS)
        assertEquals("gps", j["query"])
        assertEquals("meters", j["units"])
        @Suppress("UNCHECKED_CAST") val hits = j["hits"] as List<Map<String, Any?>>
        assertEquals(j["count"], hits.size)
        assertEquals(listOf("id", "title", "where", "group", "row", "icon", "field", "matched"), hits[0].keys.toList())
        assertEquals("title", hits[0]["field"])
    }
}
