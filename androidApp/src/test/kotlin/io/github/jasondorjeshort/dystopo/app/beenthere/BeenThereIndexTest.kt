package io.github.jasondorjeshort.dystopo.app.beenthere

import io.github.jasondorjeshort.dystopo.app.beenthere.BeenThereStore.Entry
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.routing.BeenThere
import io.github.jasondorjeshort.dystopo.store.TrackSummary
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T567: the summit index's passes over its file ([BeenThereIndex]): saved, gone on with after a cut, and nothing of an old or damaged file lost. */
class BeenThereIndexTest {
    private val dir: File = Files.createTempDirectory("beenthere").toFile()
    private val file = File(dir, "beenthere.json")

    @AfterTest
    fun clean() { dir.deleteRecursively() }

    private fun track(n: Int, points: Int = 9) = TrackSummary("t$n", "T$n", createdAt = n.toLong(), updatedAt = 1, recording = false, points = points, waypoints = 0)
    private fun reach(name: String) = BeenThere.Reach(BeenThere.Summit("k-$name", name, "peak", 46.85, -121.76 + name.hashCode() % 100 * 0.01, 3000.0, "tag"), 1_000L, "2026-07-14", 10.0, 2995.0)
    private fun entry(s: TrackSummary, vararg names: String, maps: String = "m") = Entry(BeenThereStore.sigOf(s), BeenThereStore.MATCHED, s.createdAt, names.map(::reach), maps, "a")
    private fun loaded() = BeenThereIndex(file).also { it.load() }
    private fun BeenThereIndex.names() = entries.mapValues { (_, e) -> e.reaches.map { it.summit.name } }

    /** A pass with [maps] on the phone, each track reaching the summit of its own name; returns the tracks matched. */
    private fun BeenThereIndex.run(tracks: List<TrackSummary>, maps: String = "m", go: () -> Boolean = { true }, match: (TrackSummary) -> Entry? = { entry(it, it.name, maps = maps) }): List<String> {
        val asked = ArrayList<String>()
        pass(tracks, "packs-$maps", maps, "a", force = false, go) { s -> asked += s.id; match(s) }
        return asked
    }

    @Test
    fun aPassIsSavedAndNothingIsMatchedTwice() {
        val tracks = (1..3).map(::track)
        assertEquals(listOf("t3", "t2", "t1"), loaded().run(tracks), "the newest first")
        val again = loaded()
        assertEquals("packs-m", again.packsSig)
        assertEquals(mapOf("t1" to listOf("T1"), "t2" to listOf("T2"), "t3" to listOf("T3")), again.names().toSortedMap())
        assertEquals(emptyList(), again.run(tracks))
        assertEquals(listOf("t2"), again.run(listOf(track(1), track(2, points = 10), track(3))))
        assertFalse(again.aside.exists())
    }

    @Test
    fun aPassCutOffGoesOnFromWhereItWasSaved() {
        val tracks = (1..25).map(::track)
        var left = 7
        loaded().run(tracks, go = { left-- > 0 }) // the app left the screen
        assertEquals(7, loaded().entries.size)
        // The app killed in the middle of the 13th of the others: the file has the ten of the last save.
        var n = 0
        assertTrue(runCatching { loaded().run(tracks) { if (++n == 13) throw Error("killed"); entry(it, it.name) } }.isFailure)
        assertEquals(17, loaded().entries.size)
        assertEquals(8, loaded().run(tracks).size)
        assertEquals(25, loaded().entries.size)
    }

    @Test
    fun aDeletedTracksEntryGoesAndOneThatCannotBeReadKeepsIts() {
        loaded().run((1..3).map(::track))
        val i = loaded()
        i.run(listOf(track(1), track(3)), maps = "m2") { if (it.id == "t1") throw IllegalStateException("unreadable") else entry(it, maps = "m2") }
        assertEquals(mapOf("t1" to listOf("T1"), "t3" to listOf("T3")), loaded().names().toSortedMap(), "t3's summit stays reached without the map that showed it")
        assertEquals(listOf("t1"), loaded().run(listOf(track(1), track(3)), maps = "m2"), "and t1 is tried again")
    }

    /** As v0.1.60 wrote it: no word of what an entry was matched against. */
    @Test
    fun anOldFilesTracksAreMatchedOnceMoreAndKeepTheirSummits() {
        val old = (1..3).associate { "t$it" to entry(track(it), "T$it").json() - "maps" - "areas" }
        file.writeText(MiniJson.encode(linkedMapOf("v" to BeenThere.VERSION, "packs" to "packs-m", "savedAt" to 1L, "tracks" to old)))
        val i = loaded()
        assertFalse(i.aside.exists())
        assertEquals(3, i.run((1..3).map(::track)) { entry(it) }.size)
        assertEquals(mapOf("t1" to listOf("T1"), "t2" to listOf("T2"), "t3" to listOf("T3")), loaded().names().toSortedMap())
        assertEquals(emptyList(), loaded().run((1..3).map(::track)))
    }

    private fun json(v: Any?, tracks: Map<String, Any?>) = MiniJson.encode(linkedMapOf("v" to v, "packs" to "packs-m", "savedAt" to 1L, "tracks" to tracks))

    @Test
    fun aFileThatDoesNotParseIsKeptAsideOnce() {
        file.writeText("{\"v\": 1, \"tracks\": {\"t1\": {\"si")
        val i = loaded()
        assertTrue(i.entries.isEmpty())
        i.run(listOf(track(1)))
        assertEquals("{\"v\": 1, \"tracks\": {\"t1\": {\"si", i.aside.readText())
        assertEquals(1, loaded().entries.size)
        file.writeText("nothing")
        loaded()
        assertTrue(i.aside.readText().startsWith("{"), "the first one kept stays")
    }

    /** An index whose copy of the damaged file fails half way (no space) until [room]. */
    private fun cutShort(room: () -> Boolean): BeenThereIndex {
        file.writeText("damaged, all of it")
        return BeenThereIndex(file, copy = { from, to ->
            to.writeText(from.readText().let { if (room()) it else it.take(5) })
            if (!room()) throw java.io.IOException("no space")
        })
    }

    @Test
    fun aCopyCutShortIsNoCopy() {
        val i = cutShort { false }
        i.load()
        assertFalse(i.aside.exists())
    }

    /** Until the copy is made the file is not written over; the next try makes it whole. */
    @Test
    fun theFileIsNotWrittenOverBeforeItIsCopied() {
        var room = false
        val i = cutShort { room }
        i.load()
        i.run(listOf(track(1)))
        assertEquals("damaged, all of it", file.readText())
        room = true
        i.run(listOf(track(1), track(2)))
        assertEquals("damaged, all of it", i.aside.readText())
        assertEquals(2, loaded().entries.size)
    }

    @Test
    fun anotherVersionsEntriesAreKeptAndMatchedOnceMore() {
        val text = json(BeenThere.VERSION + 1, mapOf("t1" to entry(track(1), "Gone").json()))
        file.writeText(text)
        val i = loaded()
        assertEquals(text, i.aside.readText())
        assertEquals(listOf("t1"), i.run(listOf(track(1))))
        assertEquals(setOf("Gone", "T1"), loaded().names().getValue("t1").toSet())
    }

    @Test
    fun oneBadEntryCostsNoOther() {
        val half = entry(track(3), "T3").json().toMutableMap().also { it["reaches"] = (it["reaches"] as List<*>) + mapOf("name" to "?") }
        val text = json(BeenThere.VERSION, linkedMapOf("t1" to entry(track(1), "T1").json(), "t2" to "nonsense", "t3" to half))
        file.writeText(text)
        val i = loaded()
        assertEquals(text, i.aside.readText())
        assertEquals(mapOf("t1" to listOf("T1"), "t3" to listOf("T3")), i.names().toSortedMap())
        assertEquals(listOf("t3", "t2"), i.run((1..3).map(::track)), "the damaged ones again, the whole one not")
    }
}
