package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.TileAnswer
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** T573a: [ReleaseLog] with the real [BlockStore] and a list in files: killed, refused and out of room at each of its steps. */
class ReleaseLogTest {
    private val dir: File = Files.createTempDirectory("releases").toFile()
    private val stores = ArrayList<BlockStore>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dir.deleteRecursively()
    }

    private class Killed : Error("killed")

    // Two boxes on Rainier that share blocks, one of them at less detail, and an area beside them.
    private val asks = mapOf(
        "a" to AreaAsk(AreaOfInterest(AreaShape.Box(-121.82, 46.80, -121.70, 46.86), 8, 14), 14, null),
        "a13" to AreaAsk(AreaOfInterest(AreaShape.Box(-121.82, 46.80, -121.70, 46.86), 8, 13), 13, null),
        "b" to AreaAsk(AreaOfInterest(AreaShape.Box(-121.72, 46.80, -121.45, 46.86), 8, 13), 13, null),
        "c" to AreaAsk(AreaOfInterest(AreaShape.Box(-121.20, 46.80, -121.10, 46.86), 8, 12), 12, null),
    )

    private fun wantedBy(ids: Collection<String>) = Blocks.wanted(ids.map { asks[it] ?: asks.getValue("c") })

    /** One process on the folder [at]: the list, the blocks and the log, read as a start reads them. [hook] is called at every step of all three. */
    private inner class Phone(val at: File, var hook: (String) -> Unit = {}) : ReleaseList<List<String>> {
        override val lock = Any()
        private val file = File(at, "list.json")
        private val stub = File(at, "stub.json")
        private var ids: List<String>
        private var count: Long
        private var onDisk: ReleaseList.Saved?
        var readable = true
        var evicted = 0L

        /** What "wanted" is computed as; a test makes it wrong. */
        var wanted: (Collection<String>) -> BlockSet = ::wantedBy

        init {
            val m = MiniJson.parseObject(file.readText())
            ids = (m["ids"] as List<*>).map { it as String }
            count = (m["count"] as Number).toLong() + 1 // each start's import saves once
            file.writeText(MiniJson.encode(mapOf("count" to count, "ids" to ids)))
            onDisk = ReleaseList.Saved(ids.toSet(), count)
        }

        val store = BlockStore(File(at, "blocks"), rename = { a, b -> hook("block renamed"); ReplaceFile.atomicRename(a, b) }, syncFolder = {}, step = { s, _ -> hook("block $s") }).also { stores += it }
        var woken = 0

        /** The areas whose tiles are kept: what is on the list, and what is beside it while it is not saved. */
        var kept: Set<String> = ids.toSet()
        var evicting: () -> Unit = {}
        val log = ReleaseLog(File(at, "releases"), this, wake = { woken++ }, evict = { evicted += it; evicting() }, now = { 7 }, step = { s, _ -> hook("log $s") })

        override fun list() = ids.takeIf { readable }
        var last: List<String>? = null
        override fun put(list: List<String>, beside: List<String>?) { ids = list; last = list; kept = (list + beside.orEmpty()).toSet() }
        override fun has(list: List<String>, record: String) = record in list
        override val nextCount get() = count + 1
        override fun saved() = onDisk.takeIf { readable }
        override val saveBytes = 100L
        override fun wanted(list: List<String>) = wanted.invoke(list)
        override fun wanted(list: List<String>, record: String) = wantedBy(listOf(record))

        /** As the want store's save: the first file says what the list is, others follow. */
        override fun save() {
            count++
            hook("list first")
            ReplaceFile.write(file, MiniJson.encode(mapOf("count" to count, "ids" to ids)), rename = { a, b -> hook("list renamed"); ReplaceFile.atomicRename(a, b) })
            hook("list second")
            stub.writeText("$count")
            onDisk = ReleaseList.Saved(ids.toSet(), count)
        }

        fun plan() = BlockPlan(if (readable) wantedBy(ids) else null, onDisk!!.count, 1, { emptyList() }, { null }, ownWanted = { id -> if (id in ids) wantedBy(listOf(id)) else null })
        fun work() = log.work { freeNamed(store, it, ::plan, lock) }
        fun ids() = ids
        fun depths() = store.all().filter { !it.isTrunkFile }.groupBy({ it.key }, { it.copy.depth }).mapValues { (_, d) -> d.map { it!! }.sorted() }
        fun close() = store.close()
    }

    private fun content(key: BlockKey, depth: Int, meta: BlockMeta = BlockMeta.of("s", BlockVersion("v1"))): BlockContent {
        val t = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, depth) { z, x, y -> t[BlockTiles.index(key, z, x, y)] = BlockTile(byteArrayOf(z.toByte(), x.toByte(), y.toByte()), MapSchema.OUTDOORS) }
        return BlockContent(key, meta, 10, t)
    }

    /** A folder with [ids] on the list and all they want held. */
    private fun folder(name: String, vararg ids: String): File {
        val at = File(dir, name).also { it.mkdirs() }
        File(at, "list.json").writeText(MiniJson.encode(mapOf("count" to 5, "ids" to ids.toList())))
        val store = BlockStore(File(at, "blocks"), syncFolder = {})
        for ((key, depth) in wantedBy(ids.toList()).walk()) store.commit(content(key, depth))
        store.close()
        return at
    }

    private fun copy(of: File, name: String) = File(dir, name).also { of.copyRecursively(it) }

    private fun depthsOf(vararg ids: String) = wantedBy(ids.toList()).walk().associate { (key, depth) -> key to listOf(depth) }

    private class Act(val name: String, val kind: ReleaseLog.Kind, val record: String, val change: (List<String>) -> List<String>)

    private val remove = Act("remove", ReleaseLog.Kind.REMOVE, "a") { it - "a" }
    private val less = Act("less", ReleaseLog.Kind.DETAIL, "a") { l -> l.map { if (it == "a") "a13" else it } }

    private fun Phone.act(a: Act) = log.act(a.kind, a.record, change = a.change)

    /** The act undisturbed, every step named. */
    private fun steps(template: File, act: Act): List<String> {
        val names = ArrayList<String>()
        val p = Phone(copy(template, "steps-${act.name}"))
        p.hook = { names += it }
        assertIs<ReleaseLog.Outcome.Done>(p.act(act))
        assertTrue(p.work())
        p.close()
        return names
    }

    /** At rest: exactly what the areas on the list want is held, in one copy, and no entry is open. */
    private fun assertAtRest(p: Phone, what: String) {
        assertTrue(p.work(), "$what: an entry stays open")
        assertEquals(depthsOf(*p.ids().toTypedArray()), p.depths(), what)
        assertEquals(emptyList(), File(p.at, "releases").listFiles()!!.map { it.name }.filter { it != ReleaseLog.SPARE }, what)
    }

    @Test
    fun aKillAtAnyStepEndsAsTheActDidOrAsIfItHadNotBeen() {
        for (act in listOf(remove, less)) {
            val before = listOf("a", "b")
            val template = folder("t-${act.name}", *before.toTypedArray())
            val names = steps(template, act)
            assertTrue(names.size >= 12, "$names")
            var undone = 0
            for (k in names.indices) {
                val what = "${act.name} killed at $k, ${names[k]}"
                val at = copy(template, "k-${act.name}-$k")
                val first = Phone(at)
                var n = 0
                first.hook = { if (n++ == k) throw Killed() }
                val killed = runCatching { first.act(act); first.work() }.exceptionOrNull()
                assertIs<Killed>(killed, what)
                first.close()
                val again = Phone(at)
                assertAtRest(again, what)
                assertTrue(again.ids().let { it == before || it == act.change(before) }, what)
                if (again.ids() == before) undone++
                again.close()
                // And nothing is left to do at the start after it.
                val third = Phone(at)
                var steps = 0
                third.hook = { steps++ }
                assertAtRest(third, what)
                assertEquals(0, steps, what)
                third.close()
            }
            assertTrue(undone in 2 until names.size - 4, "$undone of ${names.size} left the area")
        }
    }

    /** The disk is full at one step: the act makes room and ends as ever, by its spare file, else by the viewed tiles. */
    @Test
    fun noRoomAtOneStepIsMetByTheSpareFile() {
        val template = folder("t", "a", "b")
        for (spare in listOf(true, false)) for (step in listOf("log ENTRY", "log ENTRY_RENAME", "list first", "list renamed", "list second")) {
            val what = "$step, spare $spare"
            val p = Phone(copy(template, "full-$spare-${step.replace(' ', '-')}"))
            if (spare) p.log.spare()
            assertEquals(spare, File(p.at, "releases/${ReleaseLog.SPARE}").exists(), what)
            var full = true
            p.hook = { if (it == step && full) { full = false; throw IOException("write failed", IOException("ENOSPC (No space left on device)")) } }
            assertIs<ReleaseLog.Outcome.Done>(p.act(remove), what)
            assertEquals(!spare, p.evicted >= ReleaseLog.LEAST_SPARE, what)
            assertAtRest(p, what)
            assertEquals(listOf("b"), p.ids(), what)
            assertTrue(File(p.at, "releases/${ReleaseLog.SPARE}").length() >= ReleaseLog.LEAST_SPARE, "$what: the spare is there for the next act")
            p.close()
        }
    }

    /** No room at all: the act fails with nothing changed, and what may be on the disk of it is settled by the next save or the next start. */
    @Test
    fun aFullPhoneChangesNothing() {
        val template = folder("t", "a", "b")
        for (step in listOf("log ENTRY", "log ENTRY_RENAME", "list first", "list renamed", "list second")) for (restart in listOf(false, true)) {
            val what = "$step, restart $restart"
            val p = Phone(copy(template, "none-$restart-${step.replace(' ', '-')}"))
            p.log.spare()
            p.hook = { if (it == step || it == "log SPARE") throw IOException("ENOSPC") }
            assertIs<ReleaseLog.Outcome.Failed>(p.act(remove), what)
            assertTrue(p.evicted > 0, what)
            assertEquals(listOf("a", "b"), p.ids(), what)
            p.work()
            assertEquals(depthsOf("a", "b"), p.depths(), "$what: nothing goes while it is not known")
            assertEquals(if (step.startsWith("log")) 0 else 1, p.log.open.size, what)
            p.hook = {}
            if (restart) {
                p.close()
                val again = Phone(p.at)
                assertAtRest(again, what)
                assertEquals(if (step == "list second") listOf("b") else listOf("a", "b"), again.ids(), "$what: what the disk says")
                again.close()
            } else {
                p.save()
                assertAtRest(p, what)
                assertEquals(listOf("a", "b"), p.ids(), what)
                p.close()
            }
        }
        // Another error is no full phone: told at once, and nobody's tiles go for it.
        val p = Phone(copy(template, "broken"))
        p.hook = { if (it == "log ENTRY") throw IOException("refused") }
        assertIs<ReleaseLog.Outcome.Failed>(p.act(remove))
        assertEquals(0L, p.evicted)
    }

    /** Wherever an act fails, the very list it began from is put back, by which its owner takes back what the change did beside it; what follows an act is done under the lock. */
    @Test
    fun aFailedActPutsBackTheListItBeganFrom() {
        val template = folder("t", "a", "b")
        for (step in listOf("log ENTRY", "log ENTRY_RENAME", "list first", "list renamed", "list second")) {
            val p = Phone(copy(template, "back-${step.replace(' ', '-')}"))
            val before = p.ids()
            var done = 0
            p.hook = { if (it == step || it == "log SPARE") throw IOException("ENOSPC") }
            assertIs<ReleaseLog.Outcome.Failed>(p.log.act(ReleaseLog.Kind.REMOVE, "a", done = { done++ }) { it - "a" }, step)
            assertSame(before, p.last, step)
            assertEquals(0, done, step)
            p.hook = {}
            assertIs<ReleaseLog.Outcome.Done>(p.log.act(ReleaseLog.Kind.REMOVE, "a", done = { if (Thread.holdsLock(p.lock) && p.ids() == listOf("b")) done++ }) { it - "a" }, step)
            assertEquals(1, done, step)
            p.close()
        }
    }

    /** The list as the app saves it says that it was not saved, and only behind that why: the phone is full all the same. */
    @Test
    fun aListThatFindsNoRoomIsToldByWhatIsBehindItsFailure() {
        val template = folder("t", "a", "b")
        val full = java.nio.file.FileSystemException("list.json.tmp", null, "No space left on device")
        for (spare in listOf(true, false)) {
            val p = Phone(copy(template, "behind-$spare"))
            if (spare) p.log.spare()
            var left = 1
            p.hook = { if (it == "list first" && left-- > 0) throw listNotSaved(IOException("list.json could not be saved; the old file is kept", full)) }
            assertIs<ReleaseLog.Outcome.Done>(p.act(remove), "spare $spare")
            assertEquals(!spare, p.evicted > 0, "spare $spare")
            assertAtRest(p, "spare $spare")
            p.close()
        }
    }

    /** Until the new list is on the disk, what the old one wants is kept too: the room that is made for the save is not made of the area's own tiles. */
    @Test
    fun whatTheOldListWantsIsKeptUntilTheNewOneIsSaved() {
        val template = folder("t", "a", "b")
        val both = setOf("a", "b")
        for (fails in listOf(false, true)) {
            val p = Phone(copy(template, "kept-$fails"))
            val seen = ArrayList<Pair<String, Set<String>>>()
            p.evicting = { seen += "evict" to p.kept }
            var left = if (fails) Int.MAX_VALUE else 1
            p.hook = { if (it == "list first") { seen += "save" to p.kept; if (left-- > 0) throw IOException("ENOSPC") } }
            assertEquals(fails, p.act(remove) is ReleaseLog.Outcome.Failed)
            assertEquals(listOf("save" to both, "evict" to both, "save" to both), seen, "fails $fails")
            assertEquals(if (fails) both else setOf("b"), p.kept, "fails $fails")
            p.close()
        }
    }

    /** Whatever is thrown out of an act, and not only what the disk says: before the save all is as it was, after it the act stands; its entry is the loop's either way. */
    @Test
    fun whateverIsThrownOutOfAnActLeavesOneListAndNoEntryBehind() {
        val template = folder("t", "a", "b")
        class Broken : IllegalStateException("broken")
        fun thrown(name: String, before: Boolean, set: Phone.() -> Unit, change: (List<String>) -> List<String> = { it - "a" }, done: () -> Unit = {}) {
            val p = Phone(copy(template, name))
            p.set()
            assertIs<Broken>(runCatching { p.log.act(ReleaseLog.Kind.REMOVE, "a", byCaller = true, done = done, change = change) }.exceptionOrNull(), name)
            p.hook = {}
            val ids = if (before) listOf("a", "b") else listOf("b")
            assertEquals(listOf(ids, ids.toSet()), listOf(p.ids(), p.kept), name)
            assertEquals(p.log.open, p.log.waiting, "$name: an entry is left to a caller who never heard of it")
            if (before) {
                p.work()
                assertEquals(depthsOf("a", "b"), p.depths(), "$name: nothing goes")
                assertIs<ReleaseLog.Outcome.Done>(p.act(remove), name)
            }
            assertAtRest(p, name)
            p.close()
        }
        thrown("change", true, {}, change = { throw Broken() })
        thrown("entry", true, { hook = { if (it == "log ENTRY_RENAME") throw Broken() } })
        thrown("evict", true, { evicting = { throw Broken() }; hook = { if (it == "list first") throw IOException("ENOSPC") } })
        thrown("save", true, { hook = { if (it == "list first") throw Broken() } })
        thrown("done", false, {}, done = { throw Broken() })
    }

    /** A Remove whose list could not be saved, and then another act by which the area has another id: the first one did not happen, and never does. */
    @Test
    fun anActThatFailedDoesNotRunWithTheNextOne() {
        val p = Phone(folder("t", "a", "b"))
        p.hook = { if (it == "list first") throw IOException("ENOSPC") }
        assertIs<ReleaseLog.Outcome.Failed>(p.act(remove))
        val failed = p.log.open.single()
        p.hook = {}
        val entry = (p.act(less) as ReleaseLog.Outcome.Done).entry!!
        assertEquals(listOf(entry.name), p.log.open.map { it.name }, "not ${failed.name} of the Remove")
        assertTrue(entry.blocks.minus(wantedBy(listOf("a")).minus(wantedBy(listOf("a13")))).isEmpty)
        val ran = ArrayList<String>()
        p.log.work { ran += it.name; freeNamed(p.store, it, p::plan, p.lock) }
        assertEquals(listOf(entry.name), ran)
        assertAtRest(p, "less detail")
        assertEquals(listOf("a13", "b"), p.ids())
        p.close()
    }

    /** The caller of an act ends before he deletes, or midway: the loop is woken and goes on with it. */
    @Test
    fun whatACallerGivesBackTheLoopGoesOnWith() {
        val p = Phone(folder("t", "a", "b", "c"))
        val a = (p.log.act(ReleaseLog.Kind.REMOVE, "a", byCaller = true) { it - "a" } as ReleaseLog.Outcome.Done).entry!!
        p.log.giveBack(a)
        assertEquals(listOf(a), p.log.waiting)
        assertEquals(1, p.woken)
        assertAtRest(p, "before the first delete")
        val c = (p.log.act(ReleaseLog.Kind.REMOVE, "c", byCaller = true) { it - "c" } as ReleaseLog.Outcome.Done).entry!!
        assertIs<IllegalStateException>(runCatching { p.log.finish(c) { error("midway") } }.exceptionOrNull())
        p.log.giveBack(c)
        assertEquals(2, p.woken)
        assertAtRest(p, "midway")
        // One that he carried out is nobody's.
        val b = (p.log.act(ReleaseLog.Kind.REMOVE, "b", byCaller = true) { it - "b" } as ReleaseLog.Outcome.Done).entry!!
        p.log.finish(b) { freeNamed(p.store, it, p::plan, p.lock) }
        p.log.giveBack(b)
        assertEquals(2, p.woken)
        assertAtRest(p, "carried out")
        p.close()
    }

    /** An entry kept for its act's caller: nobody is woken for it and nobody else runs it, until the caller is through; what stays of it is anyone's. */
    @Test
    fun aCallersEntryWaitsForItsCaller() {
        val p = Phone(folder("t", "a", "b", "c"))
        val a = (p.log.act(ReleaseLog.Kind.REMOVE, "a", byCaller = true) { it - "a" } as ReleaseLog.Outcome.Done).entry!!
        assertEquals(0, p.woken)
        assertEquals(emptyList(), p.log.waiting)
        assertFalse(p.work())
        assertEquals(depthsOf("a", "b", "c"), p.depths())
        // Another's is no part of that.
        assertIs<ReleaseLog.Outcome.Done>(p.log.act(ReleaseLog.Kind.REMOVE, "c") { it - "c" })
        assertEquals(1, p.woken)
        assertFalse(p.work())
        assertEquals(depthsOf("a", "b"), p.depths())
        p.log.finish(a) { false }
        assertEquals(listOf(a), p.log.waiting)
        assertAtRest(p, "taken over")
        // Storage's in the same way, and one whose list was put back runs for no caller either.
        val b = (p.log.release(ReleaseLog.Kind.STORAGE, wantedBy(listOf("b")), byCaller = true) as ReleaseLog.Outcome.Done).entry!!
        assertEquals(1, p.woken)
        p.log.finish(b) { freeNamed(p.store, it, p::plan, p.lock) }
        assertAtRest(p, "an area wants them")
        val again = (p.log.act(ReleaseLog.Kind.REMOVE, "b", byCaller = true) { it - "b" } as ReleaseLog.Outcome.Done).entry!!
        p.put(listOf("b"))
        p.save()
        p.log.finish(again) { throw AssertionError("it is void") }
        assertAtRest(p, "added again")
        p.close()
    }

    @Test
    fun aVoidEntryIsDroppedAndNeverRun() {
        val template = folder("t", "a", "b")
        // The list of before the act is put back, with all it held: its count is below the entry's.
        val p = Phone(copy(template, "older"))
        assertIs<ReleaseLog.Outcome.Done>(p.act(remove))
        p.close()
        File(p.at, "list.json").writeText(MiniJson.encode(mapOf("count" to 2, "ids" to listOf("b"))))
        val older = Phone(p.at)
        assertTrue(older.work())
        assertEquals(depthsOf("a", "b"), older.depths(), "an older list than the act's")
        older.close()
        // The area is added again before its blocks were deleted: it finds them.
        val q = Phone(copy(template, "again"))
        assertIs<ReleaseLog.Outcome.Done>(q.act(remove))
        q.put(listOf("b", "a"))
        q.save()
        assertAtRest(q, "added again")
        q.close()
    }

    @Test
    fun anEntryThatCannotBeReadDeletesNothing() {
        val template = folder("t", "a", "b")
        val good = Phone(copy(template, "good")).let { p -> p.act(remove); p.close(); File(p.at, "releases").listFiles()!!.single { it.name.endsWith(ReleaseLog.SUFFIX) }.readText() }
        assertNotEquals(good, good.replace("osm/14", "osm/15"))
        for ((n, bad) in listOf("", good.dropLast(9), good.replace("\"version\":1", "\"version\":2"), good.replace("osm/14", "osm/15"), good.replace("\"generation\":7,", ""), "[]").withIndex()) {
            val at = copy(template, "bad-$n")
            File(at, "list.json").writeText(MiniJson.encode(mapOf("count" to 9, "ids" to listOf("b"))))
            File(at, "releases").mkdirs()
            File(at, "releases/000000000007-0.json").writeText(bad)
            val p = Phone(at)
            assertEquals(emptyList(), p.log.open, bad)
            assertTrue(p.work())
            assertEquals(depthsOf("a", "b"), p.depths(), bad)
            p.close()
        }
        // The very text itself does.
        val at = copy(template, "sound")
        File(at, "list.json").writeText(MiniJson.encode(mapOf("count" to 9, "ids" to listOf("b"))))
        File(at, "releases").mkdirs()
        File(at, "releases/000000000007-0.json").writeText(good)
        assertAtRest(Phone(at), "sound")
    }

    @Test
    fun whileTheListCannotBeReadNothingGoes() {
        val p = Phone(folder("t", "a", "b"))
        p.act(remove)
        p.readable = false
        assertFalse(p.work())
        assertEquals(depthsOf("a", "b"), p.depths())
        assertIs<ReleaseLog.Outcome.Unreadable>(p.act(Act("b", ReleaseLog.Kind.REMOVE, "b") { emptyList() }))
        assertIs<ReleaseLog.Outcome.Unreadable>(p.log.release(ReleaseLog.Kind.STORAGE, wantedBy(listOf("a"))))
        p.readable = true
        assertAtRest(p, "read again")
    }

    /** "Wanted" computed wrong at the act: the entry still names nothing that its own area did not want. */
    @Test
    fun anEntryNamesOnlyWhatItsAreaWanted() {
        val p = Phone(folder("t", "a", "b", "c"))
        val all = wantedBy(listOf("a", "b", "c"))
        p.wanted = { ids -> if (ids.size == 3) all else BlockSet.EMPTY }
        val entry = (p.act(remove) as ReleaseLog.Outcome.Done).entry!!
        assertTrue(entry.blocks.minus(wantedBy(listOf("a"))).isEmpty)
        assertAtRest(p, "and the check before each delete keeps what another area wants")
        // An act that lets nothing go writes nothing.
        p.wanted = ::wantedBy
        assertNull((p.log.act(ReleaseLog.Kind.REMOVE, "a") { it } as ReleaseLog.Outcome.Done).entry)
        assertEquals(emptyList(), p.log.open)
    }

    /**
     * What a download had put down of a block before the Remove: the name of such a file says no whole level, before the cut and after it.
     * The entry ends in the one run all the same, and a file that has nothing left goes.
     */
    @Test
    fun aPartOfABlockEndsItsEntryInOneRun() {
        val key = wantedBy(listOf("a13")).walk().map { it.first }.first { !it.isTrunk }
        val at13 = BlockTiles.whole(key, 13) - BlockTiles.whole(key, 12)
        val at14 = BlockTiles.whole(key, 14) - BlockTiles.whole(key, 13)
        val whole = content(key, 14)
        for ((name, tiles, stays) in listOf(Triple("z14 alone", at14, emptyList()), Triple("z13 and z14", at13 + at14, listOf(at13)))) {
            val p = Phone(folder(name, "a", "a13"))
            p.store.stage(BlockContent(key, whole.meta, 10, whole.tiles.filterKeys { tiles.has(it) }))
            p.act(remove)
            assertTrue(p.work(), "$name: an entry stays open")
            assertEquals(stays, p.store.staged(key).map { p.store.tilesOf(it) }, name)
            assertEquals(listOf<Int?>(13), p.store.copies(key).map { it.copy.depth }, name)
        }
    }

    /** Tiles below the cut that were found damaged are the file's too: it is written without them, and only then the entry ends. */
    @Test
    fun aCutTakesDamagedTilesToo() {
        val key = wantedBy(listOf("a13")).walk().map { it.first }.first { !it.isTrunk }
        val above = BlockTiles.index(key, 13, key.x shl 2, key.y shl 2)
        val below = BlockTiles.index(key, 14, key.x shl 3, key.y shl 3)
        val whole = content(key, 14)
        val p = Phone(folder("t", "a", "a13"))
        val staged = p.store.stage(BlockContent(key, whole.meta, 10, whole.tiles.filterKeys { it == above || it == below }))
        val file = File(File(p.at, "blocks"), staged.id)
        file.writeBytes(file.readBytes().also { it[it.size - 1]++ })
        assertEquals(TileAnswer.Unreadable, p.store.tile(staged, 14, key.x shl 3, key.y shl 3))
        p.act(remove)
        assertTrue(p.work(), "an entry stays open")
        val left = p.store.staged(key).single()
        assertEquals(listOf(true, false), listOf(above, below).map { p.store.listed(left)!!.has(it) })
    }

    /** Storage's Remove: what no area used is named by block, and what one has taken up since stays. */
    @Test
    fun storagesRemoveTakesWhatItCounted() {
        val at = folder("t", "a", "b", "c")
        File(at, "list.json").writeText(MiniJson.encode(mapOf("count" to 9, "ids" to listOf("b"))))
        val p = Phone(at)
        val unused = BlockSet.of(p.depths().keys.filter { wantedBy(listOf("b")).depth(it) == null })
        assertIs<ReleaseLog.Outcome.Done>(p.log.release(ReleaseLog.Kind.STORAGE, unused))
        p.put(listOf("b", "c"))
        p.save()
        p.close()
        val again = Phone(at) // killed before the first delete
        assertTrue(again.work())
        val b = wantedBy(listOf("b"))
        assertEquals(depthsOf("b", "c").keys, again.depths().keys)
        for ((key, _) in b.walk()) assertTrue(key in again.depths(), "$key")
    }

    /** C1: what a file brought goes with its own area alone, and only once that is off the list. */
    @Test
    fun aFilesCopyGoesOnlyWithItsArea() {
        val p = Phone(folder("t", "a", "f"))
        val key = wantedBy(listOf("a")).walk().map { it.first }.first { !it.isTrunk }
        val file = p.store.commit(content(key, 14, BlockMeta.of("hash", BlockVersion(), BlockOrigin.FILE, "f")))
        val files = BlockSet.of(listOf(key))
        p.act(remove)
        assertTrue(p.work())
        assertEquals(listOf("hash"), p.store.copies(key).map { it.meta.dataset }, "another area's Remove")
        assertIs<ReleaseLog.Outcome.Done>(p.log.act(ReleaseLog.Kind.REMOVE, "f", owner = "f", files = files) { it - "f" })
        assertTrue(p.work())
        assertEquals(emptyList(), p.store.copies(key).map { it.id }, file.id)
    }
}
