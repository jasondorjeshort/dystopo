package io.github.jasondorjeshort.dystopo.app.areas

import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.MoveAhead
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.ConnectFailed
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.HeldReader
import io.github.jasondorjeshort.dystopo.app.online.HttpReply
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.online.VersionPins
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.Ask
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockName
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockState
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.OwnGround
import io.github.jasondorjeshort.dystopo.areas.RefreshAllowance
import io.github.jasondorjeshort.dystopo.areas.Want
import io.github.jasondorjeshort.dystopo.areas.WantFlags
import io.github.jasondorjeshort.dystopo.areas.ZoomTriple
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T573a: [Reconciler] with the real block store, gatherer, release log, taps and ledger in a folder, and a source in memory. One block at a
 * time on the caller's thread, so step k is the same place each time: at each step of a scenario the folder is copied, and every
 * copy is opened by a new process and run to rest. Mount Rainier, public.
 */
class ReconcilerTest {
    private val dir: File = Files.createTempDirectory("reconciler").toFile()
    private val phones = ArrayList<Phone>()
    private var folders = 0
    private val day = 24L * 3600 * 1000

    @AfterTest
    fun cleanup() {
        phones.forEach { it.store.close(); it.tilePool?.shutdown() }
        dir.deleteRecursively()
    }

    /** One area on the list; [file]: of an unpacked file, which wants nothing itself. [place] is the z11 square it lies in, from the first, [at] how far in, west and north: less than the margin, so that it reaches the squares before it too; [held]: the depth held whole while a raise waits; [roads]: a roads row, z7 alone. */
    private data class Rec(
        val id: String, val place: Int = 0, val depth: Int = 12, val done: Boolean = false, val pinned: Boolean = true, val cancelled: Boolean = false,
        val held: Int? = null, val settled: Boolean = true, val resumes: Boolean = false, val wide: Double = 0.05, val dem: Boolean = true, val file: Boolean = false, val roads: Boolean = false, val at: Double = 0.03,
    ) {
        private fun ask(d: Int) = if (roads) AreaAsk(area(7, 7), 7, null) else AreaAsk(area(8, d), d, if (dem) 11 else null)
        private fun area(from: Int, to: Int) = AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330 + at + place, 11), WebMercator.yToLat(720 + at + wide, 11), WebMercator.xToLon(330 + at + place + wide, 11), WebMercator.yToLat(720 + at, 11)), from, to)
        val kept get() = ask(depth)
        val asked get() = ask(held ?: depth)
        fun json() = mapOf("id" to id, "place" to place, "depth" to depth, "done" to done, "pinned" to pinned, "cancelled" to cancelled, "held" to held, "settled" to settled, "resumes" to resumes, "wide" to wide, "dem" to dem, "file" to file, "roads" to roads, "at" to at)

        companion object {
            fun of(m: Map<*, *>) = Rec(
                m["id"] as String, (m["place"] as Number).toInt(), (m["depth"] as Number).toInt(), m["done"] as Boolean, m["pinned"] as Boolean, m["cancelled"] as Boolean,
                (m["held"] as Number?)?.toInt(), m["settled"] as Boolean, m["resumes"] as Boolean, (m["wide"] as Number).toDouble(), m["dem"] as Boolean, m["file"] as Boolean, m["roads"] as Boolean, (m["at"] as Number).toDouble(),
            )
        }
    }

    /** What outlives a process and is not in the folder: the source, the clock, the loose tiles, and how far the user has got. */
    private class World {
        var name = "s"
        var public = false
        var map = "v1"
        var dem = "d1"
        var schema = MapSchema.OUTDOORS
        val none = HashSet<String>()
        val failing = HashSet<String>()

        /** Whether the source itself refuses the [failing] ones, or they are lost on the way. */
        var refuses = true
        var away = false

        /** What a request says while the source is [away]: the server's fetcher, or another. */
        var awayWords = "server unreachable (retry in 5 s)"

        /** T628: the tiles come through the app's own fetcher ([Away]); [waited] is called when a pass has waited so many ms. */
        var fetcher: OnlineFetcher? = null
        var waited: (Long) -> Unit = {}

        /** T586: the source is a phone nearby, as on a phone that has no other. */
        var nearby = false

        /** The tiles that a phone nearby has. */
        val peer = HashSet<String>()
        var clock = BlockClock.WRITTEN_MS + 1_000_000L * 1000
        val loose = HashMap<String, ByteArray>()
        val requests = ArrayList<String>()
        var acts = 0
        var automatic = false
        var limit: Long? = null
        var used = 0L
        var gated = emptySet<String>()

        /** T573c: the mover's own word instead ([MoveAhead.pending]). */
        var mover: (String) -> Boolean = { false }
        var known = true
        var tileBytes = 12

        /** A mounted map over all but the trunk; the datasets given up; the request at which the user cancels, and what. */
        var mapped = false
        var givenUp = emptySet<String>()

        /** T585: the file's area whose blocks are given up. */
        var updating: String? = null
        fun gaveUp(dataset: String, owner: String?) = dataset in givenUp || owner != null && owner == updating
        var cancelAt: Pair<Int, String>? = null

        /** Before each answer, with the number of the request. */
        var script: World.(Int) -> Unit = {}

        fun copy() = World().also { w ->
            w.name = name; w.public = public; w.map = map; w.dem = dem; w.schema = schema; w.none += none; w.failing += failing; w.refuses = refuses; w.away = away; w.clock = clock; w.loose += loose
            w.requests += requests; w.acts = acts; w.automatic = automatic; w.limit = limit; w.used = used; w.gated = gated; w.known = known; w.tileBytes = tileBytes; w.script = script
            w.mapped = mapped; w.givenUp = givenUp; w.updating = updating; w.cancelAt = cancelAt; w.awayWords = awayWords; w.peer += peer; w.nearby = nearby
        }

        fun copyOf(layer: BlockLayer) = "$name/${layer.route}" + (if (layer == BlockLayer.MAP) map else dem).let { if (it.isEmpty()) "" else "@$it" }

        fun bytes(layer: BlockLayer, name: String, times: Int = 0): ByteArray {
            val text = "$name $times".toByteArray().let { it + ByteArray(maxOf(0, tileBytes - it.size)) }
            return if (layer == BlockLayer.ELEVATION) PNG_HEAD + text + PNG_END else {
                // One layer of a vector tile, whatever is in it.
                var n = text.size
                val length = ArrayList<Byte>()
                while (n >= 0x80) { length += (n and 0x7f or 0x80).toByte(); n = n ushr 7 }
                byteArrayOf(0x1a) + length.toByteArray() + byteArrayOf(n.toByte()) + text
            }
        }
    }

    private class Loose(private val w: World) : HeldReader {
        private fun key(copy: String, z: Int, x: Int, y: Int, ext: String) = "$copy/$z/$x/$y.$ext"
        override fun read(copy: String, z: Int, x: Int, y: Int, ext: String) = w.loose[key(copy, z, x, y, ext)]
        override fun has(copy: String, z: Int, x: Int, y: Int, ext: String) = key(copy, z, x, y, ext) in w.loose
        override fun size(copy: String, z: Int, x: Int, y: Int, ext: String) = read(copy, z, x, y, ext)?.size?.toLong()
        override fun schema(copy: String, z: Int, x: Int, y: Int, ext: String) = if (ext == "pbf") MapSchema.OUTDOORS else null
        override fun hash(copy: String, z: Int, x: Int, y: Int, ext: String): ByteArray? = null
        override fun mask(copy: String, ext: String, key: CellKey) = 0L
        override fun spans(copy: String, ext: String, z: Int, y: Int, x0: Int, x1: Int, out: SpanList) = Unit
        override fun forEachKey(copies: List<String>, f: (String) -> Unit) = w.loose.keys.toList().filter { k -> copies.any { k.startsWith(it) } }.forEach(f)
    }

    /**
     * One process on folder [at]. [hook] is called at every step of every store and before every request; before it [watch] looks at every
     * delete, in every test with one thread, and tells of one that takes what somebody wants, with [label].
     */
    private inner class Phone(val at: File, val w: World, val parallel: Int = 1, paced: Boolean = false, var hook: (String, File?) -> Unit = { _, _ -> }) : LoopAreas {
        init { phones += this }
        override val lock = Any()
        private val file = File(at, "list.json")
        var recs: List<Rec>
        private var count: Long
        private var onDisk: ReleaseList.Saved
        var readable = true
        var writes = 0
        var label = ""

        init {
            val m = MiniJson.parseObject(file.readText())
            recs = (m["areas"] as List<*>).map { Rec.of(it as Map<*, *>) }
            count = (m["count"] as Number).toLong()
            onDisk = ReleaseList.Saved(recs.map { it.id }.toSet(), count)
        }

        private fun step(what: String, f: File?) {
            if (what !in setOf("READ_BACK", "ask")) writes++
            if (what == "DELETE" && f != null && parallel == 1) watch(f)
            hook(what, f)
        }

        val store = BlockStore(
            File(at, "blocks"), rename = { a, b -> step("RENAME", b); ReplaceFile.atomicRename(a, b) }, syncFolder = { step("FOLDER_SYNC", it) },
            step = { s, f -> step(s.name, f) }, clock = { BlockClock(w.clock, BlockClock.WRITTEN_MS) },
        )
        val held = BothStores(store, Loose(w))
        val ledger = BlockLedger(File(at, "blocks.ledger")) { s, f -> step("ledger $s", f) }
        val asks = Asks(File(at, "asks.json"), now = { w.clock }) { s, f -> step("asks $s", f) }
        private val phone get() = this
        private val saves = object : ReleaseList<List<Rec>> {
            override val lock get() = phone.lock
            override fun list() = recs.takeIf { readable }
            override fun saved() = if (readable) onDisk else null
            override fun put(list: List<Rec>, beside: List<Rec>?) { recs = list }
            override fun has(list: List<Rec>, record: String) = list.any { it.id == record }
            override val nextCount get() = count + 1
            override val saveBytes = 100L
            override fun wanted(list: List<Rec>) = keptBy(list)
            override fun wanted(list: List<Rec>, record: String) = keptBy(list.filter { it.id == record })
            override fun save() = phone.save()
        }
        val releases = ReleaseLog(File(at, "releases"), saves, now = { w.clock }, step = { s, f -> step("release $s", f) })
        var maps: (BlockKey) -> List<BlockCopy> = { k -> if (w.mapped && !k.isTrunk) listOf(BlockCopy("m", "map:m", 14, 0, origin = BlockOrigin.PACK)) else emptyList() }
        val ends = ArrayList<Reconciler.Ended>()
        val causes = ArrayList<Reconciler.Cause>()
        val tilePool = if (parallel > 1) Executors.newFixedThreadPool(6) else null

        private val src = object : LoopSource {
            override val public get() = w.public
            override val nearby get() = w.nearby
            override fun copyOf(layer: BlockLayer) = w.copyOf(layer)
            override fun ready() = w.known
            override val peers get() = if (w.peer.isEmpty()) emptyList() else listOf(
                BlockGather.From(w::copyOf) { tiles, answer ->
                    for (t in tiles) if (t.path in w.peer && !answer(t, Fetch.Hit(w.bytes(t.key.layer, "${w.copyOf(t.key.layer)}/${t.path}"), cached = false, copy = w.copyOf(t.key.layer), schema = w.schema))) break
                },
            )
            override fun get(t: BlockGather.Tile): Fetch = synchronized(w) {
                w.script(w, w.requests.size)
                w.cancelAt?.takeIf { it.first <= w.requests.size }?.let { w.cancelAt = null; cancel(it.second) }
                step("ask", null)
                w.clock += 10
                val copy = w.copyOf(t.key.layer)
                val name = "$copy/${t.path}"
                w.fetcher?.let { return@synchronized it.getForBlock(w.name, t.key.layer.route, t.path) }
                w.requests += name
                when {
                    w.away -> Fetch.Unavailable(w.awayWords)
                    t.path in w.failing -> if (w.refuses) Fetch.Unavailable("HTTP 403", reached = true) else Fetch.Unavailable("timeout")
                    t.path in w.none -> Fetch.Missing
                    else -> Fetch.Hit(w.bytes(t.key.layer, name, if ('@' in copy) 0 else w.requests.count { it == name }), cached = false, source = w.name, copy = copy, schema = w.schema.takeIf { t.key.layer == BlockLayer.MAP })
                }
            }
        }
        private val limit = object : LoopDay {
            override fun allowance() = RefreshAllowance(w.automatic, w.limit, w.used)
            override fun reached() = w.limit?.let { w.used >= it } ?: false
            override fun count(bytes: Long) { w.used += bytes }
        }

        /** When the back-off's timer goes. */
        var timer: Long? = null

        /** The run that a wake asked for. */
        var queued: Runnable? = null
        var onBegan: () -> Unit = {}

        /** What the loop logged. */
        val said = ArrayList<String>()
        val loop: Reconciler = Reconciler(
            store, held, this, releases, asks, ledger, { src }, dropLoose = { l -> step("drop loose", null); l.forEach { w.loose -= it } }, day = limit,
            maps = { maps(it) }, givenUp = { w.gaveUp(it.dataset, it.owner) }, now = { w.clock }, parallel = parallel, pool = tilePool,
            pace = if (paced) Pace({ w.clock }, later = { timer = it }) else null, told = { said += it }, execute = { queued = it },
            wait = { synchronized(w) { w.clock += it; w.waited(it) } },
        )


        // The list, for the loop.
        override fun list(): LoopAreas.Listing? = if (!readable) null else LoopAreas.Listing(
            recs.map { r ->
                LoopArea(
                    Want(r.id, r.id, r.place.toLong(), listOf(Ask.USER), r.kept.area.shape, ZoomTriple.of(r.kept.area), flags = WantFlags(keep = r.pinned)), r.kept.takeUnless { r.file }, r.asked.takeUnless { r.file }, r.done, r.pinned, r.cancelled,
                    gated = r.id in w.gated || w.mover(r.id), settled = r.settled, resumes = r.resumes,
                )
            },
            onDisk.count, files = { id -> if (recs.any { it.id == id && it.file }) filesOf(id) else null },
        )
        override fun setCancelled(id: String, on: Boolean): Boolean = (recs.firstOrNull { it.id == id }?.cancelled ?: false).also { change(id) { it.copy(cancelled = on) } }
        override fun began(area: LoopArea, tap: Asks.Tap?, cause: Reconciler.Cause): Boolean = true.also { change(area.id) { it.copy(pinned = true) }; causes += cause; onBegan() }

        /** The blocks that the file of area [id] brought. */
        fun filesOf(id: String) = BlockSet.of(store.all().filter { !it.isTrunkFile && it.meta.owner == id }.map { it.key })
        override fun ended(area: LoopArea, end: Reconciler.Ended) {
            ends += end
            if (end.whole) change(area.id) { it.copy(done = true, resumes = false) }
            if (end.looked) change(area.id) { it.copy(settled = true) }
        }
        private fun change(id: String, by: (Rec) -> Rec) = synchronized(lock) {
            val next = recs.map { if (it.id == id) by(it) else it }
            if (next != recs) put(next)
        }

        /** Thrown out of it, the list is as it was. */
        private fun put(next: List<Rec>) {
            val before = recs
            recs = next
            try { save() } catch (e: Exception) { recs = before; throw e }
        }

        fun save() {
            count++
            step("list", file)
            ReplaceFile.write(file, MiniJson.encode(mapOf("count" to count, "areas" to recs.map { it.json() }))) { a, b -> step("list RENAME", b); ReplaceFile.atomicRename(a, b) }
            onDisk = ReleaseList.Saved(recs.map { it.id }.toSet(), count)
        }

        // The user.
        fun tap(id: String) { if (!loop.tap(id)) throw IOException("the tap of $id was not stored") }
        fun add(r: Rec) = synchronized(lock) { if (recs.none { it.id == r.id }) put(recs + r) }
        fun remove(id: String) { if (recs.any { it.id == id }) releases.act(ReleaseLog.Kind.REMOVE, id) { l -> l.filterNot { it.id == id } }; loop.cancel(id) }
        fun removeFile(id: String) { if (recs.any { it.id == id }) releases.act(ReleaseLog.Kind.REMOVE, id, owner = id, files = filesOf(id)) { l -> l.filterNot { it.id == id } }; loop.cancel(id) }
        fun less(id: String, depth: Int) { if (recs.any { it.id == id }) releases.act(ReleaseLog.Kind.DETAIL, id) { l -> l.map { if (it.id == id) it.copy(id = "$id-", depth = depth) else it } } }

        /** What the last act with the caller's own deletes heard. */
        val heard = ArrayList<Pair<Int, Int>>()

        /** As a row's Remove does it: the caller deletes, and says how far it is. The tiles that went. */
        fun removeHere(id: String): Int = if (recs.none { it.id == id }) 0 else here(ReleaseLog.Kind.REMOVE, id, {}, { loop.removed(id) }) { l -> l.filterNot { it.id == id } }
        fun lessHere(id: String, depth: Int): Int = if (recs.none { it.id == id }) 0 else here(ReleaseLog.Kind.DETAIL, id, { asks.rename(id, "$id-") }) { l -> l.map { if (it.id == id) it.copy(id = "$id-", depth = depth) else it } }
        private fun here(kind: ReleaseLog.Kind, id: String, done: () -> Unit, then: () -> Unit = {}, change: (List<Rec>) -> List<Rec>): Int {
            val out = releases.act(kind, id, byCaller = true, done = done, change = change)
            if (out is ReleaseLog.Outcome.Failed) throw out.why
            then()
            return (out as ReleaseLog.Outcome.Done).entry?.let { loop.carry(it) { d, t -> heard += d to t } } ?: 0
        }

        fun more(id: String, depth: Int) = change(id) { it.copy(id = "$id+", depth = depth, done = false) }
        /** T625: an edit of the shape: [by] squares wider. */
        fun wider(id: String, by: Int, resumes: Boolean = false) = change(id) { it.copy(wide = it.wide + by, done = false, resumes = resumes) }
        /** "Later": the detail beyond [depth] waits. */
        fun later(id: String, depth: Int) = change(id) { it.copy(held = depth) }
        fun unsettle(id: String) = change(id) { it.copy(settled = false) }
        fun unpin(id: String) = change(id) { it.copy(pinned = false) }
        fun cancel(id: String) { loop.cancel(id) }

        /** A start of the job, or a wake [by] another: until it rests. What the user does next is later than all that was fetched. */
        fun rest(by: Reconciler.Waker = Reconciler.Waker.JOB) {
            do {
                again = false
                loop.wake("test", by)
                queued!!.also { queued = null }.run()
                w.clock += 1_000
            } while (again)
        }

        /** A stop or a full phone cut the run short: the next wake goes on, before the user does anything else. */
        var again = false

        /** All that a user could tell apart, and what the loop goes by; without the times. */
        fun state(): Map<String, Any?> = linkedMapOf(
            "files" to store.all().filter { it.isTrunkFile }.map { it.meta.owner },
            "blocks" to store.all().filter { !it.staged && !it.isTrunkFile }.map { h -> "${h.key} ${h.copyName} to ${h.copy.depth} ${store.content(h)?.tiles?.entries?.sortedBy { it.key }?.map { (i, t) -> i to t.bytes?.size }.hashCode()}" }.sorted(),
            "staged" to store.all().filter { it.staged }.map { "${it.key} ${it.copyName}" }.sorted(),
            "loose" to w.loose.keys.sorted(), "list" to recs.sortedBy { it.id }, "releases" to releases.open.map { it.kind }, "taps" to asks.all.map { it.area },
            "ledger" to keptBy(recs).walk().flatMap { (k, _) -> BlockLayer.entries.map { l -> ledger.of(k, "s/${l.route}").let { Triple(k, it.failedRuns, it.worse?.first) } } }.filter { it.second > 0 || it.third != null }.toList(),
            "standing" to recs.associate { r -> r.id to loop.standing(r.id)?.let { listOf(it.blocks, it.missing, it.newer, it.heldBack, it.tiles, it.tilesHeld, it.speaks, it.edges) } },
        )

        /** Every want is met, or the source is known not to give it. */
        fun assertMet(what: String) {
            for (r in recs) if (r.done) {
                val s = assertNotNull(loop.standing(r.id), what)
                assertEquals(listOf(0, 0), listOf(s.missing - s.heldBack, s.newer), "$what: ${r.id}")
                if (w.failing.isEmpty()) assertEquals(0, s.edges, "$what: at the edges of ${r.id}")
            }
        }

        /**
         * [f] is about to be deleted. By the list as the disk has it: a file nobody wants goes when a release names its block; else each tile
         * that is wanted lies in another file. A saved one also leaves a saved copy that is no worse: as deep as is wanted, of no lower rank and
         * no older version, unless it did not have all that is wanted, or its dataset was given up. A trunk file goes with its area alone, and
         * only when nobody wants a tile that lies in it and in no other saved file.
         */
        private fun watch(f: File) {
            val name = BlockName.parse(f.name) ?: return
            val list = (MiniJson.parseObject(file.readText())["areas"] as List<*>).map { Rec.of(it as Map<*, *>) }
            val kept = keptBy(list)
            fun of(h: BlockStore.Held) = File(store.root, h.id)
            if (name.trunkFile) {
                val owner = store.all().first { of(it) == f }.meta.owner
                assertTrue(list.none { it.id == owner } && releases.open.any { it.owner == owner }, "$label: the trunk file of $owner goes, and no release says so")
                val used = alone(f) { s -> kept.walk().map { it.first }.filter { k -> k.isTrunk && s.copies(k).any { it.inTrunkFile } && store.copies(k).none { h -> !h.staged && h.copy.depth != null && !(h.inTrunkFile && h.meta.owner == owner) } }.toList() }
                assertEquals(emptyList(), used, "$label: the trunk file of $owner goes, and these are wanted")
                return
            }
            val key = BlockKey(BlockLayer.entries.first { it.route == f.parentFile!!.parentFile!!.name }, name.z, name.x, name.y)
            val x = store.files(key).firstOrNull { of(it) == f } ?: return
            val others = store.files(key).filter { of(it) != f }
            val to = kept.depth(key)
            val said = "$label: ${if (x.staged) "staged " else ""}$key of ${x.copyName} to z${name.depth} goes, wanted to $to, beside ${others.map { "${it.id} of ${it.copyName}" }}"
            if (to == null && releases.open.any { it.blocks.shallowest(key) != null }) return
            val tiles = alone(f) { s -> s.tilesOf(s.all().single()) }
            val wanted = if (to == null) tiles else tiles - (tiles - BlockTiles.whole(key, to))
            assertEquals(0, (wanted - others.fold(BlockTiles()) { a, h -> a + store.tilesOf(h) }).count, "$said: tiles that lie nowhere else")
            if (x.staged || to == null) return
            val need = minOf(to, x.copy.depth ?: -1)
            fun rank(h: BlockStore.Held) = if (key.layer == BlockLayer.ELEVATION && !key.isTrunk) minOf(h.copy.rank, need) else h.copy.rank
            fun noOlder(h: BlockStore.Held) = w.clock < BlockClock.WRITTEN_MS || h.fetchedAtMs >= x.fetchedAtMs || h.meta == x.meta && x.meta.version.name != null
            assertTrue(
                others.any { h -> val d = h.copy.depth ?: -1; !h.staged && d >= need && (h.meta.dataset != x.meta.dataset && w.gaveUp(x.meta.dataset, x.meta.owner) || need < to && d >= to || rank(h) >= rank(x) && noOlder(h)) },
                "$said: none of them is as good",
            )
        }

        /** [f] by itself in a store: its own has given it up already. */
        private fun <T> alone(f: File, use: (BlockStore) -> T): T {
            val to = File(dir, "f${folders++}")
            val t = File(to, f.relativeTo(store.root).path).also { it.parentFile!!.mkdirs() }
            Files.createLink(t.toPath(), f.toPath())
            return BlockStore(to).use(use).also { to.deleteRecursively() }
        }
    }

    private fun keptBy(list: List<Rec>) = Blocks.wanted(list.filterNot { it.file }.map { it.kept }, Blocks.ELEVATION_TOP)

    private fun folder(vararg recs: Rec): File = File(dir, "f${folders++}").also { at ->
        at.mkdirs()
        File(at, "list.json").writeText(MiniJson.encode(mapOf("count" to 1, "areas" to recs.map { it.json() })))
    }

    private fun phone(w: World, vararg recs: Rec) = Phone(folder(*recs), w)

    /** [of] as a kill leaves it now: what is only ever replaced is shared, what is written in place is copied. */
    private fun freeze(of: File): File {
        val to = File(dir, "f${folders++}")
        of.walk().forEach { f ->
            val t = File(to, f.relativeTo(of).path)
            when {
                f.isDirectory -> t.mkdirs()
                f.name.endsWith(ReplaceFile.TMP_SUFFIX) || f.name == "blocks.ledger" -> f.copyTo(t)
                else -> Files.createLink(t.toPath(), f.toPath())
            }
        }
        return to
    }

    private fun tilesOf(set: BlockSet): List<String> = set.walk().flatMap { (k, depth) -> ArrayList<String>().also { l -> BlockTiles.forEach(k, depth) { z, x, y -> l += "${k.layer.route}/$z/$x/$y.${k.layer.ext}" } } }.toList()
    private fun asked(vararg recs: Rec, top: Int = Blocks.ELEVATION_TOP) = Blocks.wanted(recs.map { it.asked }, top)

    /** Requests without the version they were of. */
    private fun plain(requests: List<String>) = requests.map { it.substringAfter('/').replace(Regex("@[^/]*"), "") }

    private class Scenario(val name: String, val begin: Phone.() -> Unit, vararg val acts: Phone.() -> Unit)

    /** A scenario of more steps than this is killed at every third. */
    private val every = 60

    private val a = Rec("a")
    private val b = Rec("b", place = 1)
    private val scenarios = listOf(
        Scenario("a new area", {}, { add(a) }, { tap("a") }, { rest() }),
        Scenario("an area that overlaps, then the first goes", { w.fill(this, a) }, { add(b) }, { tap("b") }, { rest() }, { remove("a") }, { rest() }),
        Scenario("an update", { w.fill(this, a); w.map = "v2" }, { tap("a") }, { rest() }),
        Scenario("an update by itself, of two that overlap", { w.fill(this, a, b); w.map = "v2"; w.automatic = true }, { loop.opened() }, { rest() }),
        Scenario("a version in the middle", { w.fill(this, a); w.map = "v2"; w.script = { n -> if (n >= 3) map = "v3" } }, { tap("a") }, { rest() }, { tap("a") }, { rest() }),
        Scenario("less detail", { w.fill(this, a.copy(depth = 13)) }, { less("a", 12) }, { rest() }, { tap("a-") }, { rest() }),
        Scenario("a tile that fails and one that is none", { w.failing += "12/660/1440.pbf"; w.none += "12/661/1441.pbf" }, { add(a) }, { tap("a") }, { rest() }, { rest() }, { rest() }),
        Scenario("loose tiles, not yet moved", { w.loosen(a); add(a.copy(done = true, settled = false)); w.automatic = true }, { loop.opened() }, { rest() }),
        Scenario("the public host", { w.public = true; w.schema = MapSchema.PUBLIC }, { add(a) }, { tap("a") }, { rest() }),
        Scenario("a source without versions", { w.map = ""; w.dem = ""; w.fill(this, a); w.clock += 400 * day }, { tap("a") }, { rest() }),
        Scenario("remove, and another on the same ground", { w.fill(this, a) }, { remove("a") }, { add(a.copy(id = "c", place = 1)) }, { tap("c") }, { rest() }),
        Scenario("more detail", { w.fill(this, a) }, { more("a", 13) }, { tap("a+") }, { rest() }),
        Scenario("a cancel in the middle, then a tap", {}, { add(a) }, { w.cancelAt = 4 to "a" }, { tap("a") }, { rest() }, { w.cancelAt = null }, { tap("a") }, { rest() }),
        Scenario("a mounted map taken away", { w.mapped = true; w.fill(this, a) }, { w.mapped = false }, { tap("a") }, { rest() }),
        Scenario("what is worse than the blocks held", { w.fill(this, a); w.map = "v2"; w.schema = MapSchema.PUBLIC }, { tap("a") }, { rest() }, { tap("a") }, { rest() }),
        Scenario("the day's limit, then the next day", { w.fill(this, a, b); w.map = "v2"; w.automatic = true; w.limit = 60 }, { loop.opened() }, { rest() }, { w.clock += day; w.limit = null }, { loop.newDay() }, { rest() }),
        Scenario("a tap on an area that may be cleared", { w.fill(this, a); unpin("a"); w.map = "v2" }, { tap("a") }, { rest() }),
        Scenario("half of it loose, half in blocks", { w.fill(this, b); w.loosen(a); add(a.copy(done = true, settled = false)); w.automatic = true }, { loop.opened() }, { rest() }),
        Scenario("another address, the old one given up", { w.fill(this, a); w.name = "t"; w.givenUp = setOf("s/osm", "s/dem") }, { tap("a") }, { rest() }),
        Scenario("a download that goes on by itself", { add(a.copy(resumes = true)); w.automatic = true }, { loop.opened() }, { rest() }),
        Scenario("a tap while the maps are tidied", { w.fill(this, a); w.map = "v2"; w.gated = setOf("a") }, { tap("a") }, { rest() }, { w.gated = emptySet() }, { rest() }),
        Scenario("removed by a caller that deletes itself", { w.fill(this, a, b) }, { removeHere("a") }, { rest() }),
        Scenario("less detail by a caller that deletes itself", { w.fill(this, a.copy(depth = 13), b) }, { lessHere("a", 12) }, { rest() }, { tap("a-") }, { rest() }),
        Scenario("less detail, then removed", { w.fill(this, a.copy(depth = 13), b) }, { less("a", 12) }, { remove("a-") }, { rest() }),
        Scenario("a file's area with another over it", { w.unpack(this, "f", a) }, { add(a) }, { tap("a") }, { rest() }, { removeFile("f") }, { rest() }, { remove("a") }, { rest() }),
    )

    /** [recs] on the list, finished and held at the source's versions. */
    private fun World.fill(p: Phone, vararg recs: Rec) {
        for (r in recs) {
            p.add(r)
            assertTrue(p.loop.tap(r.id))
        }
        p.rest()
        assertTrue(p.recs.all { it.done }, "${p.recs}")
        requests.clear()
        p.ends.clear()
    }

    /** An unpacked file's area [id], with the maps of [over]: a trunk file and blocks. */
    private fun World.unpack(p: Phone, id: String, over: Rec) {
        val meta = BlockMeta.of("hash", BlockVersion(), BlockOrigin.FILE, id)
        fun tile(z: Int, x: Int, y: Int) = BlockTile(bytes(BlockLayer.MAP, "file/$z/$x/$y"), MapSchema.OUTDOORS)
        val trunk = ArrayList<Triple<Int, Int, Int>>()
        for ((k, depth) in keptBy(listOf(over)).walk().filter { it.first.layer == BlockLayer.MAP }) {
            if (k.isTrunk) BlockTiles.forEach(k, depth) { z, x, y -> trunk += Triple(z, x, y) } else {
                val tiles = HashMap<Int, BlockTile>()
                BlockTiles.forEach(k, depth) { z, x, y -> tiles[BlockTiles.index(k, z, x, y)] = tile(z, x, y) }
                p.store.commit(BlockContent(k, meta, clock, tiles))
            }
        }
        p.store.writeTrunk(BlockLayer.MAP, meta, clock, BlockPick.RANK_OUTDOORS) { t -> for ((z, x, y) in trunk.sortedBy { (z, x, y) -> TileIds.fromZxy(z, x, y) }) t.add(z, x, y, tile(z, x, y)) }
        p.add(Rec(id, file = true, done = true))
    }

    /** All that [r] asks for lies loose. */
    private fun World.loosen(r: Rec) = BlockLayer.entries.forEach { l ->
        for ((k, depth) in Blocks.wanted(listOf(r.asked), Blocks.ELEVATION_TOP).walk()) if (k.layer == l) BlockTiles.forEach(k, depth) { z, x, y -> "${copyOf(l)}/$z/$x/$y.${l.ext}".let { loose[it] = bytes(l, it) } }
    }

    private fun begun(s: Scenario): Phone = Phone(folder(), World()).also { it.label = "${s.name}, undisturbed"; s.begin(it) }

    private fun Phone.go(s: Scenario) {
        while (w.acts < s.acts.size) {
            s.acts[w.acts](this)
            w.acts++
        }
    }

    /** What lay in the folder and in the world at each step of [s], or [all] false of a long one at every third, and the state it ended in. */
    private fun steps(s: Scenario, all: Boolean = false, from: Int = 0): Pair<List<Triple<String, File, World>>, Phone> {
        var n = 0
        if (!all) begun(s).let { p -> p.hook = { _, _ -> n++ }; p.go(s); p.store.close() }
        val by = if (n > every) 3 else 1
        val p = begun(s)
        val out = ArrayList<Triple<String, File, World>>()
        var step = 0
        p.hook = { what, _ -> if ((step + from) % by == 0) out += Triple("${s.name}, step $step, $what", freeze(p.at), p.w.copy()); step++ }
        p.go(s)
        p.hook = { _, _ -> }
        return out to p
    }

    /** [f] for each scenario, with how many restarts that took; all that went wrong is told at once, the first of each. */
    private fun inEach(f: (Scenario) -> Int) {
        val wrong = ArrayList<String>()
        var n = 0
        for (s in scenarios) try {
            n += f(s)
        } catch (e: Throwable) {
            wrong += "${s.name}: $e"
        }
        assertTrue(wrong.isEmpty(), "$n restarts went well; ${wrong.size} of ${scenarios.size} scenarios did not:\n${wrong.joinToString("\n")}")
    }

    private fun assertState(want: Map<String, Any?>, got: Map<String, Any?>, what: String) {
        fun parts(v: Any?) = (v as? List<*>)?.toSet() ?: setOf(v)
        val differs = want.keys.filter { want[it] != got[it] }.map { "$it: ${parts(want[it]) - parts(got[it])} became ${parts(got[it]) - parts(want[it])}" }
        assertTrue(differs.isEmpty(), "$what: $differs")
    }

    /** Invariants 3 and 4: killed at any step, the next process ends where the undisturbed one did, and asks again only for the open block. */
    @Test
    fun aKillAtAnyStepEndsAsTheUndisturbedRun() = inEach { s ->
        val (steps, whole) = steps(s)
        val state = whole.state()
        whole.assertAtRest("${s.name}, undisturbed")
        assertTrue(steps.size >= 3, "${steps.size} steps")
        for ((what, at, w) in steps) {
            val before = w.requests.size
            val p = Phone(at, w)
            p.label = what
            p.loop.opened()
            p.go(s)
            p.rest()
            assertState(state, p.state(), what)
            val twice = w.requests.drop(before).filter { r -> r in w.requests.take(before) && w.failing.none { it in r } }
            assertTrue(twice.map { keyOf(it) }.distinct().size <= 1, "$what: asked twice for $twice")
            p.assertAtRest(what)
            p.store.close()
            at.deleteRecursively()
        }
        steps.size
    }

    /** Every want is met, and another run asks nobody and writes nothing. */
    private fun Phone.assertAtRest(what: String) {
        assertMet(what)
        val n = w.requests.size
        writes = 0
        rest()
        assertEquals(listOf(0, 0), listOf(w.requests.size - n, writes), "$what: requests and writes of one more run")
    }

    private fun keyOf(request: String): BlockKey = request.split('/').let { p -> BlockKey.of(BlockLayer.entries.first { it.route == p[1].substringBefore('@') }, p[2].toInt(), p[3].toInt(), p[4].substringBefore('.').toInt())!! }

    /** A stop keeps every tile that came; no room at any step loses nothing. Both end where the undisturbed run did. */
    @Test
    fun aStopOrAFullPhoneAtAnyStepLosesNothing() = inEach { s ->
        val (steps, whole) = steps(s, from = 1)
        val state = whole.state()
        for ((i, step) in steps.withIndex()) if (i % 3 != 2) {
            val (what, at, w) = step
            val before = w.requests.toList()
            val p = Phone(at, w)
            p.label = what
            var once = false
            p.hook = { h, _ ->
                if (!once && i % 3 == 0 && (h == "ask" || i % 2 == 0)) { once = true; p.again = true; p.loop.pause() }
                if (!once && i % 3 == 1 && h in setOf("WRITE", "list", "ledger APPEND", "asks WRITE", "release ENTRY")) { once = true; p.again = true; throw IOException("No space left on device") }
            }
            runCatching { p.loop.opened(); p.go(s) }.exceptionOrNull()?.let { if (it !is IOException) throw it }
            p.hook = { _, _ -> }
            p.go(s)
            p.rest()
            p.rest()
            val then = "$what, then ${if (i % 3 == 0) "a stop" else "no room"}"
            assertState(state, p.state(), then)
            val twice = w.requests.drop(before.size).let { l -> l.filter { r -> (l + before).count { it == r } > 1 && w.failing.none { it in r } } }
            assertTrue(twice.map { keyOf(it) }.distinct().size <= 1, "$then: asked twice for $twice")
            p.assertAtRest(then)
            p.store.close()
            at.deleteRecursively()
        }
        steps.size
    }

    /** Invariant 3: exactly what is missing is asked for, and a second run asks and writes nothing. */
    @Test
    fun aRunAsksForWhatIsMissingAndASecondForNothing() {
        val w = World()
        val p = phone(w, a)
        p.loop.tap("a")
        p.rest()
        assertEquals(tilesOf(asked(a)).sorted(), plain(w.requests).sorted())
        // Another area on part of the same ground: only what is new.
        w.requests.clear()
        p.add(b)
        p.loop.tap("b")
        p.rest()
        assertEquals((tilesOf(asked(a, b)) - tilesOf(asked(a)).toSet()).sorted(), plain(w.requests).sorted())
        p.assertMet("both")
        w.requests.clear()
        p.writes = 0
        p.loop.opened()
        p.rest()
        p.rest()
        assertEquals(listOf(0, 0), listOf(w.requests.size, p.writes))
        // A new version of the map asks for the map alone.
        w.map = "v2"
        assertEquals(asked(a).walk().count { it.first.layer == BlockLayer.MAP }, p.loop.standing("a")!!.newer)
        p.loop.tap("a")
        p.rest()
        assertEquals(tilesOf(asked(a)).filter { it.startsWith("osm") }.sorted(), plain(w.requests).sorted())
        assertEquals(emptyList(), p.asks.all)
    }

    /** An area whose tiles still lie loose costs no request and none of the day's limit; until it is through, its record speaks. */
    @Test
    fun aFinishedAreaNotYetMovedCostsNoRequest() {
        for (tapped in listOf(true, false)) {
            val w = World()
            w.loosen(a)
            w.automatic = true
            w.limit = 1
            w.used = 1 // the day's limit is spent
            val p = phone(w, a.copy(done = true, settled = false))
            assertFalse(p.loop.standing("a")!!.speaks)
            var spoke = false
            p.hook = { _, _ -> if (p.recs.single().let { !it.settled } && p.loop.standing("a")!!.speaks) spoke = true }
            if (tapped) p.loop.tap("a") else p.loop.opened()
            p.rest()
            assertEquals(listOf<Any>(0, 1L, 0), listOf(w.requests.size, w.used, w.loose.size), "tapped $tapped")
            assertFalse(spoke)
            val s = p.loop.standing("a")!!
            assertEquals(listOf<Any>(true, 0, 0, s.tiles), listOf(s.speaks, s.missing, s.newer, s.tilesHeld))
        }
    }

    /** A tile that an older app took from a mounted map is not said to be missing before a pass asked for it and it did not come. */
    @Test
    fun whatAnUpgradeLeftOutIsMissingOnceAPassFoundItSo() {
        val w = World()
        val p = phone(w, a.copy(done = true, settled = false))
        w.loosen(a)
        val hole = "s/osm@v1/12/660/1440.pbf"
        // As the mover leaves it: the block kept aside, without the one tile.
        val key = keyOf(hole)
        val tiles = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, 12) { z, x, y ->
            val name = "s/osm@v1/$z/$x/$y.pbf"
            val bytes = w.loose.remove(name)
            if (name != hole) tiles[BlockTiles.index(key, z, x, y)] = BlockTile(bytes, MapSchema.OUTDOORS)
        }
        p.store.stage(BlockContent(key, BlockGather.metaOf("s/osm@v1"), w.clock, tiles))
        w.failing += "12/660/1440.pbf"
        p.rest()
        assertEquals(listOf<Any>(0, false, true), listOf(w.requests.size, p.loop.standing("a")!!.speaks, p.recs.single().done), "nobody asked")
        p.loop.tap("a")
        p.rest()
        assertEquals(setOf(hole), w.requests.toSet())
        assertEquals(listOf<Any>(true, 1, true), p.loop.standing("a")!!.let { listOf(it.speaks, it.missing, p.recs.single().done) })
        w.failing.clear()
        p.rest()
        p.assertMet("it came")
        assertEquals(setOf(hole), w.requests.toSet())
    }

    /** What the download's end once did by itself: an Update killed before the older blocks went leaves none after the next start. */
    @Test
    fun anUpdateKilledBeforeTheOlderBlocksWentLeavesNone() {
        val (steps, _) = steps(scenarios.first { it.name == "an update" }, all = true)
        val between = steps.filter { (_, at, w) -> BlockStore(File(at, "blocks")).use { s -> s.all().groupBy { it.key }.values.any { l -> l.count { !it.staged } > 1 } } && w.acts == 1 }
        assertTrue(between.isNotEmpty())
        for ((what, at, w) in between) {
            // A start alone, with the source out of reach.
            w.known = false
            val p = Phone(at, w)
            val had = p.store.all().filter { !it.staged }.groupBy({ it.key }, { it.copyName })
            p.rest()
            assertEquals(had.mapValues { (_, names) -> listOf(names.max()) }, p.store.all().filter { !it.staged }.groupBy({ it.key }, { it.copyName }), "$what: the newer one stays")
        }
    }

    // ---- The public host ----

    @Test
    fun thePublicHostIsAskedForATapAlone() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC; automatic = true }
        val p = phone(w, a.copy(resumes = true), b.copy(done = true))
        p.loop.opened()
        p.rest()
        assertEquals(emptyList(), w.requests.toList(), "an unfinished area, and a finished one that misses all its blocks")
        p.loop.tap("a")
        p.rest()
        assertEquals(tilesOf(asked(a, top = Blocks.TRUNK_TOP)).sorted(), plain(w.requests).sorted())
        w.requests.clear()
        w.map = "v2"
        p.rest()
        assertEquals(emptyList(), w.requests.toList())
        // A server's coarse elevation stays wanted, and is not asked of the public host.
        assertTrue(tilesOf(asked(a)).size > tilesOf(asked(a, top = Blocks.TRUNK_TOP)).size)
    }

    /** Invariant 10: one tap, whatever is killed and restarted in it, asks the host for no more than its grant. */
    @Test
    fun aTapOverManyKillsKeepsToItsGrant() {
        class Killed : Error("killed")
        for (big in listOf(false, true)) {
            val w = World().apply { public = true; schema = MapSchema.PUBLIC; if (big) tileBytes = 100_000 }
            var at = folder(a.copy(depth = 14, wide = 6.0, dem = false, at = 0.3))
            var p = Phone(at, w)
            assertTrue(p.loop.tap("a"))
            var kills = 0
            var bytes = 0L
            while (kills < 12) {
                val end = w.requests.size + if (big) 37 else 211
                p.hook = { h, _ -> if (h == "ask" && w.requests.size >= end) throw Killed() }
                val frozen = runCatching { p.rest() }.exceptionOrNull()
                if (frozen == null) break
                kills++
                p.hook = { _, _ -> }
                p.store.close()
                at = freeze(at)
                p = Phone(at, w)
            }
            p.hook = { _, _ -> }
            p.rest()
            assertTrue(p.ends.lastOrNull()?.reason.let { it == null || it == Reconciler.Reason.GRANT })
            bytes += w.requests.size.toLong() * (if (big) 100_004 else 0)
            assertTrue(w.requests.size <= AreaLimit.DIRECT_MAX_TILES && bytes <= AreaLimit.DIRECT_MAX_BYTES, "${w.requests.size} requests, $bytes bytes")
            assertTrue(if (big) bytes > AreaLimit.DIRECT_MAX_BYTES / 3 else w.requests.size > AreaLimit.DIRECT_MAX_TILES / 3, "$kills kills left ${w.requests.size} requests")
            // Nothing more until the next tap, which has a grant of its own.
            val n = w.requests.size
            p.rest()
            assertEquals(n, w.requests.size)
            assertFalse(p.recs.single().done)
            p.loop.tap("a")
            p.rest()
            assertTrue(w.requests.size > n)
        }
    }

    /** T573b: the roads rows that a tap brought spend what the area leaves of its grant, and the rest goes on with the next Continue. */
    @Test
    fun whatATapBringsKeepsToItsGrantAndComesAfterIt() {
        for (public in listOf(true, false)) {
            val w = World().apply { this.public = public; if (public) schema = MapSchema.PUBLIC }
            val area = a.copy(depth = 14, wide = 6.0, at = 0.3)
            val row = b.copy(place = 20, depth = 14, wide = 4.0, at = 0.3)
            val p = phone(w, area, row)
            fun map(vararg r: Rec) = tilesOf(asked(*r)).filterTo(HashSet()) { it.startsWith("osm") }
            val ofArea = map(area)
            val ofRow = map(row) - ofArea
            val all = map(area, row).size
            fun rec(id: String) = p.recs.single { it.id == id }
            // The row's tap is the older one, and still it waits for the area.
            p.loop.tap("b", Asks.By.APP, with = "a")
            p.loop.tap("a")
            var taps = 1
            while (true) {
                val n = w.requests.count { "/osm" in it }
                p.rest()
                val came = w.requests.count { "/osm" in it } - n
                if (!public) break
                assertTrue(came <= AreaLimit.DIRECT_MAX_TILES, "tap $taps: $came requests")
                if (!rec("a").done) assertEquals(0, plain(w.requests).count { it in ofRow }, "the area first")
                val still = w.requests.size
                p.loop.opened()
                p.rest()
                assertEquals(still, w.requests.size, "nothing without a tap")
                if (rec("a").done && rec("b").done || taps == 9) break
                p.loop.tap("a")
                taps++
            }
            assertTrue(rec("a").done && rec("b").done, "public $public, after $taps taps")
            assertEquals(all, w.requests.count { "/osm" in it }, "each tile once")
            assertTrue(ofArea.size > AreaLimit.DIRECT_MAX_TILES, "${ofArea.size}")
            if (public) assertEquals(AreaLimit.taps(all.toLong(), 0L).count, taps, "$all tiles")
        }
    }

    /** T573c: the tiles of the blocks of [r] that the others of [beside] do not ask for. */
    private fun only(r: Rec, vararg beside: Rec) = tilesOf(asked(r)).toSet() - tilesOf(asked(*beside)).toSet()

    /** The runs that a wake asked for, and no other: what nobody wakes hangs. */
    private fun Phone.woken() {
        var n = 0
        while (true) {
            val r = queued ?: return
            queued = null
            r.run()
            w.clock += 1_000
            assertTrue(++n < 50, "it does not come to rest")
        }
    }

    /** All of [first] was asked for before any of [then]. */
    private fun assertInOrder(w: World, first: Set<String>, then: Set<String>, said: String) {
        val came = plain(w.requests)
        assertTrue(came.any { it in first } && came.any { it in then }, "$said: both were asked for")
        assertTrue(came.indexOfLast { it in first } < came.indexOfFirst { it in then }, "$said: the area first, then its roads")
    }

    /**
     * T573c: after a restart the mover may still have the area ahead of it: the roads row that the area's tap brought waits with it and does not spend the
     * grant first. However the mover ends, its own wake is enough for both.
     */
    @Test
    fun whatATapBringsWaitsWhileTheMoverHasItsArea() {
        val row = b.copy(place = 20)
        for (how in listOf("normally", "stopped", "throws", "passes the area by")) {
            val w = World().apply { public = true; schema = MapSchema.PUBLIC }
            val p = phone(w, a, row)
            val ahead = MoveAhead({ p.loop.wake("moved") }) { false }
            w.mover = ahead::pending
            fun waits() {
                p.woken()
                assertEquals(emptyList(), w.requests, "$how: both wait")
            }
            runCatching {
                ahead.during(listOf("a", "another")) { passed ->
                    p.tap("a")
                    assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
                    waits()
                    p.loop.opened()
                    waits()
                    when (how) {
                        "normally" -> { passed("another"); waits(); passed("a") }
                        "throws" -> throw IOException("the mover fails")
                        "passes the area by" -> {
                            passed("a")
                            p.woken()
                            assertEquals(listOf("a", "b"), p.recs.filter { it.done }.map { it.id }, "$how: while the mover goes on")
                        }
                    }
                }
            }.exceptionOrNull().let { assertEquals(if (how == "throws") "the mover fails" else null, it?.message, how) }
            p.woken()
            assertEquals(listOf("a", "b"), p.recs.filter { it.done }.map { it.id }, how)
            assertEquals(emptyList(), p.asks.all, how)
            assertInOrder(w, only(a, row), only(row, a), how)
            assertEquals(1, p.said.count { it == "row b waits: the mover still has its area a" }, "$how: ${p.said}")
        }
    }

    /** T573c: while the mover still has the area, a cancel or a Remove of it, or the end of its tap for another reason, leaves no row that waits for it. */
    @Test
    fun aRowDoesNotWaitForAnAreaWhoseTapIsOver() {
        val row = b.copy(place = 20)
        val other = Rec("other", place = 40)
        for (how in listOf("cancelled", "removed", "its tap dropped")) for (brought in listOf(1, 2)) {
            val said = "$how, brought by $brought"
            val w = World().apply { public = true; schema = MapSchema.PUBLIC }
            val p = phone(w, a, row, other)
            w.gated = setOf("a")
            if (brought == 2) assertTrue(p.loop.tap("b", Asks.By.APP, with = "other"))
            assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
            p.tap("a")
            p.woken()
            assertEquals(emptyList(), w.requests, "$said: both wait")
            when (how) {
                "cancelled" -> p.cancel("a")
                "removed" -> { p.releases.act(ReleaseLog.Kind.REMOVE, "a") { l -> l.filterNot { it.id == "a" } }; p.loop.removed("a"); p.loop.wake("release") }
                else -> { assertTrue(p.asks.drop("a", unfinished = true)); p.loop.wake("list") }
            }
            p.woken()
            // The mover has the area to the end of the test. The row that the area alone brought ends with its cancel and its Remove.
            val goes = how == "its tap dropped" || brought == 2
            assertEquals(if (goes) listOf("b") else emptyList(), p.recs.filter { it.done }.map { it.id }, said)
            assertEquals(emptyList(), p.asks.all, said)
            assertEquals(goes, plain(w.requests).any { it in only(row, a, other) }, said)
            assertFalse(plain(w.requests).any { it in only(a, row, other) }, "$said: nothing of the area")
        }
    }

    /** T573c: a roads row that the user tapped himself waits for no area; and on a server of one's own, with no grant to share, none does. */
    @Test
    fun aRowOfItsOwnAndOneOnAServerDoNotWait() {
        val row = b.copy(place = 20)
        for (how in listOf("tapped alone", "tapped after the area brought it", "on a server")) {
            val w = World().apply { if (how != "on a server") { public = true; schema = MapSchema.PUBLIC } }
            val p = phone(w, a, row)
            w.gated = setOf("a")
            p.tap("a")
            if (how != "tapped alone") assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
            if (how != "on a server") p.tap("b")
            p.woken()
            assertEquals(listOf("b"), p.recs.filter { it.done }.map { it.id }, how)
            assertEquals(listOf("a"), p.asks.all.map { it.area }, "$how: the area's tap stays")
            assertEquals(emptyList(), p.said, how)
            w.gated = emptySet()
            p.loop.wake("moved")
            p.woken()
            assertEquals(listOf("a", "b"), p.recs.filter { it.done }.map { it.id }, how)
        }
    }

    /** T573b: a cancel or a Remove of an area ends the roads rows its tap brought, on a server too, where they would go on by themselves; one asked for by Get goes on. */
    @Test
    fun whatATapBroughtEndsWithItsCancelAndItsRemove() {
        val row = b.copy(place = 20, resumes = true)
        val own = Rec("own", place = 40, resumes = true)
        val ofRow = tilesOf(asked(row)) - tilesOf(asked(a, own))
        for (public in listOf(true, false)) for (remove in listOf(false, true)) for (begun in listOf(false, true)) {
            val said = "public $public, remove $remove, begun $begun"
            val w = World().apply { this.public = public; if (public) schema = MapSchema.PUBLIC }
            val p = phone(w, a, row, own)
            fun done() = p.recs.filter { it.done }.map { it.id }
            p.tap("a")
            assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
            fun act() { if (!remove) p.cancel("a") else { p.releases.act(ReleaseLog.Kind.REMOVE, "a") { l -> l.filterNot { it.id == "a" } }; p.loop.removed("a") } }
            if (begun) {
                // The area is done and its row under way.
                p.hook = { h, _ -> if (h == "ask" && plain(w.requests).any { it in ofRow }) { p.hook = { _, _ -> }; act() } }
                p.rest()
            } else act()
            assertEquals(emptyList(), p.asks.all, said)
            p.tap("own")
            p.rest()
            val n = plain(w.requests).count { it in ofRow }
            p.loop.opened()
            p.rest()
            assertEquals(n, plain(w.requests).count { it in ofRow }, said)
            assertTrue(n in (if (begun) 1..2 else 0..0), "$said: $n")
            assertEquals(listOf("own") + (if (begun && !remove) listOf("a") else emptyList()), done().sortedByDescending { it }, said)
            // After a restart too.
            val q = Phone(freeze(p.at), w.copy())
            val before = q.w.requests.size
            q.loop.opened()
            q.rest()
            assertEquals(before, q.w.requests.size, said)
            // The next tap on the area takes the row along again; so does its own.
            if (remove) p.tap("b") else p.tap("a")
            p.rest()
            assertEquals(p.recs.map { it.id }, done(), said)
        }
    }

    /** T573c: the last area's Remove takes a row that came with one, also where the user had cancelled the row itself. */
    @Test
    fun aRowCancelledByItselfIsStillOneThatCame() {
        val p = phone(World(), a, b.copy(place = 20, resumes = true))
        p.tap("a")
        assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
        p.cancel("b")
        assertTrue(p.asks.cameWith("b"))
        p.tap("a")
        assertNull(p.asks.of("b"))
        p.loop.removed("b")
        assertFalse(p.asks.cameWith("b"))
    }

    /** A finished area has no tap any more; its Remove cut by a kill after the list was saved ends its row at the next start all the same. */
    @Test
    fun aRemoveCutByAKillEndsTheRowOfAFinishedArea() {
        val row = b.copy(place = 20, resumes = true)
        val ofRow = tilesOf(asked(row)) - tilesOf(asked(a))
        for (public in listOf(true, false)) {
            val w = World().apply { this.public = public; if (public) schema = MapSchema.PUBLIC }
            val p = phone(w, a, row)
            p.tap("a")
            assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
            var cut: java.io.File? = null
            p.hook = { h, _ ->
                if (h == "ask" && plain(w.requests).any { it in ofRow }) {
                    p.hook = { _, _ -> }
                    p.releases.act(ReleaseLog.Kind.REMOVE, "a") { l -> l.filterNot { it.id == "a" } }
                    cut = freeze(p.at)
                }
            }
            p.rest()
            val q = Phone(cut!!, w.copy())
            assertEquals(listOf("b"), q.asks.all.map { it.area }, "public $public: the row's tap is there, the area's is not")
            val before = q.w.requests.size
            q.loop.opened()
            q.rest()
            assertEquals(before, q.w.requests.size, "public $public")
            assertEquals(emptyList(), q.asks.all, "public $public")
        }
    }

    @Test
    fun aRowThatAnotherAreasTapBroughtTooGoesOn() {
        val row = b.copy(place = 20)
        val other = Rec("other", place = 40)
        for (gone in listOf("a", "other")) for (remove in listOf(false, true)) {
            val p = phone(World(), a, row, other)
            p.tap("a")
            assertTrue(p.loop.tap("b", Asks.By.APP, with = "a"))
            p.tap("other")
            assertTrue(p.loop.tap("b", Asks.By.APP, with = "other"))
            if (remove) p.removeHere(gone) else p.cancel(gone)
            p.rest()
            assertEquals(listOf("a", "b", "other") - gone, p.recs.filter { it.done }.map { it.id }, "$gone, remove $remove")
            assertEquals(emptyList(), p.asks.all)
        }
    }

    /** A kill at any step of the cancel leaves the row as the area: both go on, or neither. */
    @Test
    fun aCancelCutShortByAKillEndsTheRowToo() {
        val row = b.copy(place = 20, resumes = true)
        for (public in listOf(true, false)) {
            val w = World().apply { this.public = public; if (public) schema = MapSchema.PUBLIC }
            val p = phone(w, a.copy(resumes = true), row)
            p.tap("a")
            p.loop.tap("b", Asks.By.APP, with = "a")
            val at = ArrayList<File>()
            p.hook = { _, _ -> at += freeze(p.at) }
            p.cancel("a")
            p.hook = { _, _ -> }
            at += freeze(p.at)
            val ended = at.map { Phone(it, w.copy()) }.count { q ->
                val cancelled = q.recs.first { it.id == "a" }.cancelled
                q.loop.opened()
                q.rest()
                if (cancelled) assertEquals(listOf<Any>(0, emptyList<Asks.Tap>()), listOf(q.w.requests.size, q.asks.all), "public $public") else assertTrue(q.recs.all { it.done }, "public $public")
                cancelled
            }
            assertTrue(ended in 2 until at.size, "$ended of ${at.size}")
        }
    }

    /** T573b: what the row says of the taps is what they turn out to be, and what the card says before is the same. */
    @Test
    fun asManyTapsAsTheRowSays() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC }
        val r = a.copy(depth = 14, wide = 6.0, at = 0.3)
        val p = phone(w, r)
        val map = tilesOf(asked(r)).count { it.startsWith("osm") }.toLong()
        fun left() = p.loop.standing("a")!!.mapLeft
        assertTrue(map > AreaLimit.DIRECT_MAX_TILES)
        assertEquals(map, left())
        val cost = p.loop.cost(r.kept)
        assertEquals(listOf(map, p.loop.standing("a")!!.mapBytesLeft), listOf(cost.mapTiles, cost.mapBytes))
        val said = AreaLimit.taps(left(), 0L).count // the tiles of this source are tiny
        var taps = 0
        while (!p.recs.single().done && taps < 9) {
            p.loop.tap("a")
            taps++
            p.rest()
            assertEquals(map - w.requests.count { "/osm" in it }, left(), "tap $taps")
        }
        assertEquals(said, taps)
        assertEquals(0L, left())
    }

    // ---- T625: tiles that are only old by age ----

    /** [r], whole, of a source that names no versions, and 40 days later: its map tiles are old by age alone. Large tiles make a tap's grant small. */
    private fun aged(r: Rec, public: Boolean = true, large: Boolean = false): Phone {
        val w = World().apply { map = ""; dem = ""; this.public = public; if (public) schema = MapSchema.PUBLIC; if (large) tileBytes = 100_000 }
        val p = phone(w, r)
        for (n in 1..20) if (!p.recs.single().done) { p.tap("a"); p.rest(); p.spentGoes() }
        assertTrue(p.recs.single().done)
        w.clock += 40 * day
        w.requests.clear()
        p.ends.clear()
        assertTrue(p.loop.standing("a")!!.newer > 0)
        return p
    }

    /** As [LoopRecords.ended]: a tap that has spent its grant goes. */
    private fun Phone.spentGoes() { if (ends.lastOrNull()?.reason == Reconciler.Reason.GRANT) for (t in asks.all) asks.drop(t.area, t) }

    private fun osmOf(r: Rec) = tilesOf(asked(r)).filterTo(HashSet()) { it.startsWith("osm") }

    @Test
    fun aWiderAreaAsksForItsNewGroundAlone() {
        for (public in listOf(true, false)) {
            val p = aged(a.copy(depth = 14), public)
            val w = p.w
            val had = tilesOf(keptBy(p.recs)).toSet()
            p.wider("a", 1)
            val said = p.loop.cost(p.recs.single().kept)
            p.tap("a")
            p.rest()
            assertEquals(emptyList(), plain(w.requests).filter { it in had }, "public $public: nothing that was here")
            assertEquals(osmOf(p.recs.single()) - had, plain(w.requests).filterTo(HashSet()) { it.startsWith("osm") })
            assertEquals(listOf(w.requests.size.toLong(), 0L), listOf(said.tiles, said.renews), "what was said before")
            assertTrue(p.recs.single().done)
            assertEquals(emptyList(), p.asks.all)
            assertTrue(p.loop.standing("a")!!.newer > 0, "what is old stays so")
        }
    }

    /** A Save puts the wider area on the list a while before its tap: a wake between the two does not begin it, so the tap's pass brings, and counts, all. */
    @Test
    fun aWakeBetweenASaveAndItsTapBeginsNothing() {
        val p = phone(World()).also { it.w.fill(it, a) }
        val w = p.w
        fun widened() { w.requests.clear(); p.causes.clear(); p.ends.clear(); p.wider("a", 1, resumes = true) }
        p.loop.beforeTap("a") {
            widened()
            p.rest()
            assertEquals(listOf(0, 0), listOf(w.requests.size, p.ends.size), "before the tap")
            p.tap("a")
        }
        p.rest()
        assertEquals(listOf(Reconciler.Cause.TAP), p.causes)
        assertEquals(w.requests.size, p.ends.single().fetched)
        assertTrue(w.requests.isNotEmpty() && p.recs.single().done)
        // Where its tap is refused, or something throws, it goes on by itself.
        runCatching { p.loop.beforeTap("a") { widened(); error("refused") } }
        p.queued!!.also { p.queued = null }.run()
        assertEquals(listOf(Reconciler.Cause.RESUME), p.causes)
        assertTrue(w.requests.isNotEmpty() && p.recs.single().done)
    }

    /** The grant ends the Save, and each Continue goes on in a new process. */
    @Test
    fun aWiderAreaContinuedAsksForItsNewGroundAlone() {
        var p = aged(a.copy(depth = 14, wide = 1.05, dem = false), large = true)
        val w = p.w
        val had = osmOf(p.recs.single())
        p.wider("a", 3)
        val new = osmOf(p.recs.single()) - had
        val cost = p.loop.cost(p.recs.single().kept)
        assertEquals(listOf(new.size.toLong(), 0L), listOf(cost.mapTiles, cost.renews))
        var taps = 0
        while (!p.recs.single().done && taps < 20) {
            p.tap("a")
            taps++
            p = Phone(p.at, w) // killed right after the tap
            p.rest()
            p.spentGoes()
            p = Phone(p.at, w)
            assertEquals(emptyList(), plain(w.requests).filter { it in had }, "tap $taps")
            assertEquals(new.size - plain(w.requests).toSet().size.toLong(), p.loop.standing("a")!!.mapLeft.let { if (p.recs.single().done) 0L else it }, "tap $taps: what the row counts its taps by")
        }
        assertEquals(new, plain(w.requests).toSet())
        assertTrue(taps >= 2, "$taps taps")
        assertEquals(AreaLimit.taps(cost.mapTiles, new.size * 100_004L).count, taps)
    }

    @Test
    fun aNewAreaTakesTheOldTilesOfItsGroundAsTheyAre() {
        val p = aged(a)
        val had = tilesOf(keptBy(p.recs)).toSet()
        p.add(a.copy(id = "n", wide = 1.05))
        p.tap("n")
        p.rest()
        assertTrue(p.w.requests.isNotEmpty())
        assertEquals(emptyList(), plain(p.w.requests).filter { it in had })
        assertTrue(p.recs.all { it.done })
    }
    /** An Update's tap says so: what is old comes, and what the area lacks. Its grant ends it, a kill comes between, and Continue, which says nothing, brings the rest. */
    @Test
    fun anUpdateThatRanOutOfItsTapRenewsTheRestAtTheNext() {
        for (wider in listOf(false, true)) { // finished, or with new ground that the first tap does not get done either
            var p = aged(a.copy(depth = 14, wide = 1.05, dem = false).let { if (wider) it else it.copy(wide = 5.05) }, large = true)
            val w = p.w
            if (wider) p.wider("a", 3)
            val all = osmOf(p.recs.single())
            val cost = p.loop.cost(p.recs.single().kept, update = true)
            assertEquals(all.size.toLong(), cost.mapTiles)
            var taps = 0
            while ((taps == 0 || p.asks.isUpdating("a")) && taps < 20) {
                assertTrue(p.loop.tap("a", update = if (taps == 0) true else null))
                taps++
                p = Phone(p.at, w)
                p.rest()
                p.spentGoes()
                p = Phone(p.at, w)
                val rest = p.loop.standing("a")!!
                val over = rest.mapLeft - (all.size - plain(w.requests).toSet().size) // an older block counts whole until all of its new tiles are here
                assertTrue(over in 0L until 2 * 85, "wider $wider, tap $taps: the next taps are counted by ${rest.mapLeft}, $over more than are left")
            }
            assertEquals(all, plain(w.requests).toSet(), "wider $wider")
            assertEquals(0, p.loop.standing("a")!!.newer)
            assertTrue(taps >= 2, "$taps taps")
            // The old block that a tap ends in is begun again by the next: its first tiles are then older than that tap.
            val twice = w.requests.size - w.requests.toSet().size
            assertTrue(twice < taps * 85, "wider $wider: $twice of ${all.size} tiles twice in $taps taps")
            assertEquals(AreaLimit.taps(cost.mapTiles + twice, (all.size + twice) * 100_004L).count, taps)
            assertTrue(p.recs.single().done)
        }
    }

    /** A tap that says nothing, on an area that has all its ground, is as an Update's; so is the tap of a file written before taps said it. */
    @Test
    fun aTapOnAnAreaThatLacksNothingRenews() {
        val p = aged(a)
        val cost = p.loop.cost(p.recs.single().kept)
        assertEquals(osmOf(a).size.toLong(), cost.renews)
        assertEquals(0L, p.loop.cost(p.recs.single().kept, update = false).tiles)
        p.tap("a")
        assertTrue(p.asks.of("a")!!.update)
        p.rest()
        assertEquals(osmOf(a), plain(p.w.requests).toSet())
        assertEquals(0, p.loop.standing("a")!!.newer)
    }

    /** What the source names a newer version of comes with a Save too, or the area would be of two versions. */
    @Test
    fun aWiderAreaRenewsWhatTheSourceNamesNewer() {
        val w = World()
        val p = phone(w, a)
        w.fill(p, a)
        w.map = "20990101_000000_pt"
        w.requests.clear()
        p.wider("a", 1)
        assertTrue(p.loop.cost(p.recs.single().kept, update = false).renews > 0)
        assertTrue(p.loop.tap("a", update = false))
        p.rest()
        assertEquals(osmOf(p.recs.single()), plain(w.requests).filterTo(HashSet()) { it.startsWith("osm") })
    }
    // end T625

    // ---- Failures ----

    @Test
    fun aBlockThatFailsThreePassesIsHeldBackUntilATap() {
        val w = World().apply { failing += "12/660/1440.pbf" }
        val p = phone(w, a)
        p.loop.tap("a")
        fun failures() = w.requests.count { "12/660/1440.pbf" in it }
        for (run in 1..3) {
            p.rest()
            assertEquals(2 * run, failures(), "once, and once more in the pass")
        }
        assertEquals(emptyList(), p.asks.all, "a tap ends when all that is left is held back")
        assertEquals(1, p.loop.standing("a")!!.heldBack)
        p.rest()
        assertEquals(6, failures())
        p.loop.tap("a")
        p.rest()
        assertEquals(8, failures())
        w.failing.clear()
        p.rest()
        assertTrue(p.recs.single().done)
        assertEquals(tilesOf(asked(a)).size + 8, w.requests.size, "nothing else was asked for twice")
        // Losing the source holds nothing back.
        val x = World().apply { away = true }
        val q = phone(x, a)
        q.loop.tap("a")
        repeat(4) { q.rest() }
        assertEquals(Reconciler.Reason.NETWORK, q.ends.last().reason)
        assertEquals(0, q.loop.standing("a")!!.heldBack)
        x.away = false
        q.rest()
        assertTrue(q.recs.single().done)
    }

    /** Three outages in the public host's words, each long or with few tiles left: nothing is held back, the tap stays, and the next run ends it. */
    @Test
    fun anOutageHoldsNothingBackAndTakesNoTap() {
        for (wide in listOf(0.05, 1.5)) for (few in listOf(false, true)) {
            val w = World().apply { public = true; schema = MapSchema.PUBLIC; awayWords = "ConnectException: Failed to connect" }
            val r = a.copy(wide = wide)
            val what = "wide $wide, few $few"
            val p = phone(w, r)
            p.loop.tap("a")
            val at = if (few) tilesOf(asked(r, top = Blocks.TRUNK_TOP)).size - 4 else 3
            w.script = { n -> if (n >= at) away = true }
            repeat(3) {
                p.rest()
                assertEquals(Reconciler.Reason.NETWORK, p.ends.last().reason, what)
                assertEquals(listOf<Any>(0, listOf("a")), listOf(p.loop.standing("a")!!.heldBack, p.asks.all.map { it.area }), what)
                assertNull(p.queued, "$what: the loop does not wake itself")
            }
            w.script = {}
            w.away = false
            p.rest()
            assertTrue(p.recs.single().done, what)
            assertEquals(emptyList(), p.asks.all, what)
        }
    }

    // T628
    /** What a server was asked, and how often a connect to it failed, while it is away from [awayFrom] to [awayTo] on the phone's clock. */
    private class Away(val w: World, cache: File) {
        var awayFrom = Long.MAX_VALUE
        var awayTo = Long.MAX_VALUE
        var refused = 0

        /** The connection of the request after so many answers breaks off, once. */
        var breaksAt = Int.MAX_VALUE
        val fetcher = OnlineFetcher("http://${w.name}", TileCache(cache, 1 shl 20, { false }), { url ->
            if (w.clock in awayFrom until awayTo) { refused++; throw ConnectFailed("connection refused") }
            val at = url.substringAfter("http://${w.name}/")
            if (at == "version") HttpReply(200, MiniJson.encode(mapOf("osm" to w.map, "dem" to w.dem)).toByteArray()) else {
                val layer = BlockLayer.entries.first { at.startsWith("${it.route}/") }
                val name = "${w.copyOf(layer)}/${at.substringAfter('/')}"
                if (w.requests.size >= breaksAt) { breaksAt = Int.MAX_VALUE; throw java.io.IOException("unexpected end of stream") }
                w.requests += name
                HttpReply(200, w.bytes(layer, name), mapOf("x-dystopo-schema" to w.schema.key, "x-dystopo-version" to if (layer == BlockLayer.MAP) w.map else w.dem))
            }
        }, clock = { w.clock }).also { it.pins = VersionPins.None; w.fetcher = it }
    }

    /** A server away for 2 s in the middle of a download, or at the last tiles: it ends whole, and no tile is asked for twice. */
    @Test
    fun aShortOutagePausesNoDownload() {
        for (parallel in listOf(1, 3)) for (few in listOf(false, true)) {
            val what = "$parallel at once, few left $few"
            val w = World()
            val r = a.copy(depth = 13, wide = 1.5)
            val p = Phone(folder(r), w, parallel)
            val net = Away(w, File(dir, "net${folders++}"))
            net.fetcher.checkVersions()
            val all = tilesOf(asked(r))
            val at = if (few) all.size - 4 else 20
            w.script = { _ -> if (w.requests.size >= at && net.awayFrom == Long.MAX_VALUE) { net.awayFrom = clock; net.awayTo = clock + 2_000 } }
            p.tap("a")
            p.rest()
            assertEquals(listOf(Reconciler.Reason.DONE), p.ends.map { it.reason }, "$what: ${p.ends.last().why}")
            assertTrue(p.recs.single().done && net.refused > 0, what)
            assertEquals(all.sorted(), plain(w.requests).sorted(), what)
            assertEquals(emptyList(), p.asks.all, what)
            assertTrue(p.ends.single().failed <= 6, "$what: ${p.ends.single().failed} failed")
        }
    }

    /** As the network comes back (T638's run after airplane mode): the server answered last a minute ago and is away for 0.3 s more, so its first failed connect marks it down. */
    @Test
    fun aServerAwayAsTheDownloadStartsPausesItNot() {
        for (parallel in listOf(1, 3)) {
            val w = World()
            val r = a.copy(depth = 13, wide = 1.5)
            val p = Phone(folder(r), w, parallel)
            val net = Away(w, File(dir, "net${folders++}"))
            net.fetcher.checkVersions()
            w.clock += 60_000
            net.awayFrom = w.clock
            net.awayTo = w.clock + 300
            p.tap("a")
            p.rest()
            val end = p.ends.single()
            assertEquals(Reconciler.Reason.DONE, end.reason, "$parallel at once: ${end.why}, ${end.failed} failed")
            assertTrue(net.refused > 0 && end.failed <= parallel, "$parallel at once: refused ${net.refused}, failed ${end.failed}")
            assertEquals(tilesOf(asked(r)).sorted(), plain(w.requests).sorted())
        }
    }

    /** A request whose connection breaks off, in the middle of a download or at its last tile, is made again by the same run. */
    @Test
    fun aConnectionThatBreaksOffPausesNoDownload() {
        for (last in listOf(false, true)) {
            val w = World()
            val r = a.copy(depth = 13, wide = 1.5)
            val p = phone(w, r)
            val net = Away(w, File(dir, "net${folders++}"))
            net.fetcher.checkVersions()
            val all = tilesOf(asked(r))
            net.breaksAt = if (last) all.size - 1 else 20
            p.tap("a")
            p.rest()
            val end = p.ends.single()
            assertEquals(listOf<Any?>(Reconciler.Reason.DONE, 1, true), listOf(end.reason, end.failed, p.recs.single().done), "last $last: ${end.why}")
            assertEquals(all.sorted(), plain(w.requests).sorted(), "last $last")
        }
    }

    /** One that stays away: the download pauses a minute after its last answer, having asked a few times; then it goes on. */
    @Test
    fun aServerThatStaysAwayPausesTheDownloadWithinAMinute() {
        val w = World()
        val p = phone(w, a.copy(depth = 13, wide = 1.5))
        val net = Away(w, File(dir, "net${folders++}"))
        net.fetcher.checkVersions()
        w.script = { _ -> if (w.requests.size >= 20 && net.awayFrom == Long.MAX_VALUE) net.awayFrom = clock }
        p.tap("a")
        p.rest()
        val took = w.clock - 1_000 - net.awayFrom // [rest]'s own second
        assertEquals(Reconciler.Reason.NETWORK, p.ends.single().reason)
        assertTrue(took in 35_000..Reconciler.MOST_AWAY_MS + 1_000, "$took ms")
        assertTrue(net.refused <= 6, "asked ${net.refused} times")
        assertEquals(listOf<Any>(0, listOf("a")), listOf(p.loop.standing("a")!!.heldBack, p.asks.all.map { it.area }))
        net.awayTo = w.clock
        w.clock += 60_000
        p.rest()
        assertTrue(p.recs.single().done)
        assertEquals(emptyList(), p.asks.all)
    }

    /** A cancel and a stop by the system end the wait at once. */
    @Test
    fun aStopEndsTheWaitForAServerThatIsAway() {
        for (cancel in listOf(true, false)) {
            val w = World()
            val p = phone(w, a.copy(depth = 13, wide = 1.5))
            val net = Away(w, File(dir, "net${folders++}"))
            net.fetcher.checkVersions()
            w.script = { _ -> if (w.requests.size >= 20 && net.awayFrom == Long.MAX_VALUE) net.awayFrom = clock }
            val waits = ArrayList<Long>()
            w.waited = { ms -> waits += ms; if (waits.size == 2) { if (cancel) p.cancel("a") else p.loop.pause() } }
            p.tap("a")
            p.rest()
            assertEquals(if (cancel) Reconciler.Reason.CANCELLED else Reconciler.Reason.PAUSED, p.ends.single().reason)
            assertEquals(2, waits.size, "no step more")
            assertTrue(waits.sum() <= 500, "$waits")
        }
    }
    // end T628

    /** A stretch the source cannot give, longer than the stall: the rest of the area comes all the same. */
    @Test
    fun aStretchThatAlwaysFailsDoesNotKeepTheRestFromComing() {
        val w = World()
        val p = phone(w, a.copy(depth = 14, wide = 1.5, dem = false, at = 0.3))
        val all = tilesOf(asked(p.recs.single()))
        w.failing += all.map { it.substringAfter('/') }.filter { it.startsWith("14/") && it.split('/')[1].toInt() shr 3 == 330 }
        p.loop.tap("a")
        repeat(2) { p.rest() }
        // Nor does it keep another area from its turn, tapped later.
        p.add(b.copy(place = 5, dem = false))
        p.tap("b")
        p.rest()
        assertEquals(listOf("a" to false, "b" to true), p.recs.map { it.id to it.done })
        repeat(8) { p.rest() }
        val came = p.store.all().filter { !it.isTrunkFile && asked(p.recs.first { r -> r.id == "a" }).depth(it.key) != null }.sumOf { p.store.tilesOf(it).count }
        assertEquals(all.size - w.failing.size, came)
        // Each of its two blocks failed three runs, and that was all.
        assertEquals(listOf<Any>(2, emptyList<String>()), listOf(p.loop.standing("a")!!.heldBack, p.asks.all.map { it.area }))
        val n = w.requests.size
        p.rest()
        assertEquals(n, w.requests.size)
    }

    /** A source that refuses all of a large area is asked in three runs, not in three for each of its blocks; what the other source gives beside it changes nothing. */
    @Test
    fun aSourceThatRefusesAnAreaIsAskedInThreeRuns() {
        for (dem in listOf(false, true)) {
            val w = World()
            val r = a.copy(depth = 14, wide = 6.5, dem = dem, at = 0.3)
            val maps = tilesOf(asked(r)).filter { it.startsWith("osm") }.map { it.substringAfter('/') }
            assertTrue(asked(r).walk().count { !it.first.isTrunk && it.first.layer == BlockLayer.MAP } >= 49)
            w.failing += maps
            var p = phone(w, r)
            fun again() { p.store.close(); p = Phone(p.at, w) } // every run is a process of its own
            fun runs(n: Int) = List(n) { val before = w.requests.size; again(); p.rest(); w.requests.drop(before).count { r -> "/osm" in r } }
            val each = Reconciler.STALL_TILES
            p.tap("a")
            // The elevation that comes between the overview's tiles makes the first run a little longer.
            runs(5).let { assertTrue(it[0] in each..2 * each && it.drop(1) == listOf(each, each, 0, 0), "dem $dem: $it") }
            assertEquals(emptyList(), p.asks.all)
            assertEquals(asked(r).walk().count { it.first.layer == BlockLayer.MAP }, p.loop.standing("a")!!.let { it.heldBack + it.edges })
            // A tap begins anew; so does another version, for the next tap or refresh.
            p.tap("a")
            assertEquals(listOf(each, each), runs(2), "dem $dem")
            w.map = "v2"
            assertEquals(listOf(each, each, each, 0), runs(4), "dem $dem")
            // One tile that comes, and it is counted from the beginning.
            p.tap("a")
            runs(2)
            w.failing -= w.requests.last().substringAfter('/').substringAfter('/')
            assertEquals(2 * each, runs(1).single(), "dem $dem")
            assertEquals(listOf(each, each, each, 0), runs(4), "dem $dem")
            w.failing.clear()
            p.tap("a")
            again()
            p.rest()
            assertTrue(p.recs.single().done)
            p.assertMet("dem $dem")
        }
    }

    /** One that refuses the elevation and the map alike is asked in three runs as well, though neither layer has a stall's tiles by itself. */
    @Test
    fun aSourceThatRefusesBothLayersIsAskedInThreeRuns() {
        val w = World()
        val r = a.copy(depth = 14, wide = 6.5, at = 0.3)
        w.failing += tilesOf(asked(r)).map { it.substringAfter('/') }
        var p = phone(w, r)
        fun again() { p.store.close(); p = Phone(p.at, w) } // every run is a process of its own
        fun runs(n: Int) = List(n) { val before = w.requests.size; again(); p.rest(); w.requests.size - before }
        val each = Reconciler.STALL_TILES
        p.tap("a")
        runs(6).let { assertTrue(it[0] in each..2 * each && it.drop(1) == listOf(each, each, 0, 0, 0), "$it") }
        assertEquals(setOf("osm", "dem"), w.requests.map { it.substringAfter('/').substringBefore('/').substringBefore('@').take(3) }.toSet(), "both were asked")
        assertEquals(emptyList(), p.asks.all)
        w.failing.clear()
        p.tap("a")
        again()
        p.rest()
        assertTrue(p.recs.single().done)
    }

    /** 60 tiles in a row, more than the stall takes: refused by the source itself they are held back after three runs, like one tile; lost on the way never. */
    @Test
    fun aRefusedStretchIsHeldBackAndALostOneIsNot() {
        for (refuses in listOf(true, false)) {
            val w = World().apply { this.refuses = refuses }
            val p = phone(w, a.copy(depth = 14, dem = false, at = 0.3))
            val bad = tilesOf(asked(p.recs.single())).map { it.substringAfter('/') }.filter { it.startsWith("14/") }.take(60)
            assertEquals(60, bad.size)
            w.failing += bad
            p.loop.tap("a")
            val asked = List(5) { val n = w.requests.size; p.rest(); w.requests.drop(n).count { r -> r.substringAfter('/').substringAfter('/') in w.failing } }
            val what = "refuses $refuses: $asked"
            assertTrue(asked.take(3).all { it in Reconciler.STALL_TILES..60 }, what)
            if (refuses) {
                assertEquals(listOf(0, 0), asked.drop(3), what)
                assertEquals(listOf<Any>(1, emptyList<String>()), listOf(p.loop.standing("a")!!.heldBack, p.asks.all.map { it.area }), what)
                p.loop.tap("a") // starts anew
            } else {
                assertTrue(asked.drop(3).all { it > 0 }, what)
                assertEquals(listOf<Any>(0, listOf("a")), listOf(p.loop.standing("a")!!.heldBack, p.asks.all.map { it.area }), what)
            }
            w.failing.clear()
            p.rest()
            assertTrue(p.recs.single().done, what)
            p.assertMet(what)
        }
    }

    /** What throws ends the pass and not the app: the reason is kept, and the tap. */
    @Test
    fun whatThrowsKeepsTheTapAndTheProcess() {
        for (e in listOf(IOException("No space left on device"), IllegalStateException("a fault"))) for (where in listOf("began", "commit", "ended")) {
            val w = World()
            val p = phone(w, a, b)
            p.loop.tap("a")
            p.loop.tap("b")
            var armed = true
            p.onBegan = { if (armed && where == "began") { armed = false; throw e } }
            p.hook = { h, _ -> if (armed && (where == "commit" && h == "WRITE" || where == "ended" && h == "list" && p.recs.any { it.done })) { armed = false; throw e } }
            p.rest()
            val what = "$e at $where"
            assertFalse(armed, what)
            if (where != "commit") assertEquals(e.message, p.loop.trouble, what)
            assertTrue(p.asks.of("a") != null || p.recs.first { it.id == "a" }.done, what)
            repeat(2) { p.rest() }
            assertNull(p.loop.trouble, what)
            assertTrue(p.recs.all { it.done } && p.asks.all.isEmpty(), what)
        }
    }

    /** T586: the only source is a phone nearby: it fills what is missing, and nothing says that what it has is newer than what is here, however old that is. */
    @Test
    fun aPhoneNearbyRenewsNothing() {
        val p = phone(World())
        val w = p.w
        w.fill(p, a)
        val had = p.store.all().map { it.id }.toSet()
        w.requests.clear()
        w.nearby = true
        w.name = "p"
        w.map = ""
        w.dem = ""
        w.clock += 400 * day
        w.automatic = true
        p.loop.opened()
        p.rest()
        p.tap("a")
        p.rest()
        assertEquals(emptyList(), w.requests.toList())
        assertEquals(0, p.loop.standing("a")!!.newer)
        p.add(b)
        p.tap("b")
        p.rest()
        assertTrue(w.requests.isNotEmpty(), "what is missing is asked for")
        assertTrue(p.store.all().map { it.id }.containsAll(had))
    }

    /** A stop kept some of the detail aside, "Later" was answered, and a phone nearby gives a part of the rest: the detail is in one file with it now, and stays. */
    @Test
    fun whatAPhoneNearbyGaveStaysWhereItIsDeeperThanTheBlock() {
        val w = World()
        val key = BlockKey(BlockLayer.MAP, 11, 330, 720)
        val p = phone(w, a.copy(depth = 13, held = 12, dem = false))
        val tiles = HashMap<Int, BlockTile>()
        BlockTiles.forEach(key, 13) { z, x, y -> if (z == 11 || z == 13 && tiles.size < 4) tiles[BlockTiles.index(key, z, x, y)] = BlockTile(w.bytes(BlockLayer.MAP, "s/osm@v1/$z/$x/$y.pbf"), MapSchema.OUTDOORS) }
        p.store.stage(BlockContent(key, BlockGather.metaOf("s/osm@v1"), w.clock, tiles))
        w.peer += "12/660/1440.pbf"
        p.loop.tap("a")
        p.rest()
        assertTrue(w.requests.none { "12/660/1440.pbf" in it } && w.requests.any { "12/661/1440.pbf" in it }, "both gave of it")
        assertEquals(listOf<Int?>(12), p.store.files(key).filter { !it.staged }.map { it.copy.depth })
        assertEquals(3, p.store.staged(key).fold(BlockTiles()) { s, h -> s + p.store.tilesOf(h) }.let { it - BlockTiles.whole(key, 12) }.count)
    }

    /** A clock before the app's own build: an update tap fetches once, and one that waits until the clock is right is done then. */
    @Test
    fun anUpdateIsTappedWhileTheClockIsBehind() {
        for (waits in listOf(false, true)) {
            val w = World()
            val p = phone(w)
            w.fill(p, a)
            val right = w.clock
            w.clock = 5 * day
            w.map = "v2"
            val maps = tilesOf(asked(a)).count { it.startsWith("osm") }
            if (waits) w.known = false
            p.tap("a")
            p.rest()
            if (waits) {
                w.clock = right + day
                w.known = true
                p.rest()
            }
            repeat(2) {
                assertEquals(maps, w.requests.size, "waits $waits")
                assertEquals(emptyList(), p.asks.all)
                p.assertMet("waits $waits")
                p.tap("a")
                p.rest()
            }
        }
    }

    @Test
    fun whatIsWorseIsAskedForOnceAVersion() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        // The server lost its own map and gives the public one.
        w.schema = MapSchema.PUBLIC
        w.map = "v2"
        val maps = tilesOf(asked(a)).count { it.startsWith("osm") }
        repeat(3) {
            p.loop.tap("a")
            p.rest()
            assertEquals(maps, w.requests.size)
        }
        assertEquals(setOf("s/osm@v1"), p.store.all().filter { it.layer == BlockLayer.MAP }.map { it.copyName }.toSet())
        assertEquals(emptyList(), p.asks.all)
        w.map = "v3"
        w.schema = MapSchema.OUTDOORS
        p.loop.tap("a")
        p.rest()
        assertEquals(setOf("s/osm@v3"), p.store.all().filter { it.layer == BlockLayer.MAP }.map { it.copyName }.toSet())
    }

    /** Two servers behind one address that answer in turn: each block is fetched once a tap. */
    @Test
    fun twoVersionsInTurnEndTheTap() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        w.map = "v2"
        w.script = { n -> map = if ((n / 5) % 2 == 0) "v2" else "v3" }
        p.loop.tap("a")
        repeat(3) { p.rest() }
        val maps = tilesOf(asked(a)).count { it.startsWith("osm") }
        assertEquals(emptyList(), w.requests.groupBy { it }.filterValues { it.size > 1 }.keys.toList(), "no tile twice of one version")
        assertTrue(w.requests.size <= 2 * maps, "${w.requests.size} requests for $maps tiles")
        val n = w.requests.size
        p.rest()
        assertEquals(n, w.requests.size)
        assertTrue(p.recs.single().done)
    }

    @Test
    fun aListThatCannotBeReadStopsEverything() {
        val w = World()
        val p = phone(w)
        w.fill(p, a, b)
        w.map = "v2"
        val state = p.store.all().map { it.id }.toSet()
        p.releases.act(ReleaseLog.Kind.REMOVE, "b") { l -> l.filterNot { it.id == "b" } }
        p.loop.tap("a")
        p.readable = false
        p.rest()
        assertEquals(state, p.store.all().map { it.id }.toSet())
        assertEquals(emptyList(), w.requests.toList())
        // In the middle of a pass too: what came is kept aside.
        p.readable = true
        p.hook = { h, _ -> if (h == "ask" && w.requests.size == 3) p.readable = false }
        p.rest()
        assertEquals(Reconciler.Reason.UNREADABLE, p.ends.last().reason)
        p.hook = { _, _ -> }
        p.readable = true
        p.rest()
        p.assertMet("read again")
        assertEquals(w.requests.toSet().size, w.requests.size)
    }

    @Test
    fun aDamagedTileIsFetchedOnce() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        val h = p.store.all().first { it.layer == BlockLayer.MAP && !it.key.isTrunk }
        p.store.close()
        File(p.store.root, h.id).let { f -> f.writeBytes(f.readBytes().also { it[it.size - 1]++ }) }
        val q = Phone(p.at, w)
        assertNull(q.store.content(q.store.files(h.key).single()))
        assertEquals(1, q.loop.standing("a")!!.let { it.missing + it.edges })
        q.loop.tap("a")
        q.rest()
        assertEquals(1, w.requests.size)
        q.assertMet("mended")
        q.store.close()
        Phone(p.at, w).let { it.loop.opened(); it.rest() }
        assertEquals(1, w.requests.size)
    }

    // ---- Whose turn ----

    /** The system's stop holds wherever it comes, between two areas too, and whatever wakes the loop meanwhile; the user or the job's next start goes on. */
    @Test
    fun aStopBetweenTwoAreasHolds() {
        val c = Rec("c", place = 2)
        fun begun() = phone(World()).also { p -> p.w.fill(p, c); p.remove("c"); p.add(a); p.add(b); p.tap("a"); p.tap("b") }
        var n = 0
        var steps = 0
        begun().let { p -> p.hook = { h, _ -> if (h != "ask" && p.loop.at == null) steps++ }; p.rest() }
        assertTrue(steps > 8, "$steps")
        for (k in 0 until steps) for (woken in listOf(null, Reconciler.Waker.OTHER, Reconciler.Waker.JOB, Reconciler.Waker.USER)) {
            val p = begun()
            var step = 0
            var asked = -1
            p.hook = { h, _ -> if (h != "ask" && p.loop.at == null && step++ == k) { p.loop.pause(); woken?.let { p.loop.wake("meanwhile", it) }; asked = p.w.requests.size } }
            p.rest()
            assertEquals(asked, p.w.requests.size, "step $k, woken $woken: asked after the stop")
            n += p.w.requests.size
            p.rest(Reconciler.Waker.OTHER)
            if (woken == null || woken == Reconciler.Waker.OTHER) {
                assertEquals(asked, p.w.requests.size, "step $k, woken $woken: a wake by nobody who may")
                p.rest(if (k % 2 == 0) Reconciler.Waker.JOB else Reconciler.Waker.USER)
            }
            assertTrue(p.recs.all { it.done } && p.asks.all.isEmpty(), "step $k, woken $woken")
        }
        assertTrue(n > 0, "one stop at least came after the first area")
    }

    /** What the user stopped begins again by the user alone, though the system stops the job as well and starts it again. */
    @Test
    fun aStopByTheUserWaitsForTheUser() {
        val p = phone(World(), a)
        p.loop.tap("a")
        p.loop.pause(theUser = true)
        p.loop.pause()
        for (by in listOf(Reconciler.Waker.OTHER, Reconciler.Waker.JOB, null)) {
            if (by == null) p.loop.opened() // to look at the map is no wish to go on
            p.rest(by ?: Reconciler.Waker.OTHER)
            assertEquals(listOf<Any>(0, listOf("a")), listOf(p.w.requests.size, p.asks.all.map { it.area }), "$by")
        }
        p.rest(Reconciler.Waker.USER)
        assertTrue(p.recs.single().done)
    }

    /** After a stop by the system the app opened again goes on. */
    @Test
    fun anOpeningGoesOnAfterAStopByTheSystem() {
        val p = phone(World(), a)
        p.loop.tap("a")
        p.loop.pause()
        p.loop.opened()
        p.rest(Reconciler.Waker.OTHER)
        assertTrue(p.recs.single().done)
    }

    /** T619: a pass that used the budget up ends, only the one over that area, and what came stays; at the last tile the area is whole all the same. */
    @Test
    fun aPassOverTheBudgetEndsAndKeepsWhatCame() {
        val all = tilesOf(asked(a)).size
        for ((at, whole) in listOf(20 to false, all - 1 to true)) {
            val w = World()
            val p = phone(w, a)
            p.tap("a")
            w.script = { n -> if (n == 5) p.loop.overBudget("b"); if (n == at) p.loop.overBudget("a") }
            p.rest()
            val end = p.ends.first()
            assertEquals(listOf<Any?>(Reconciler.Reason.BUDGET, whole, whole, false), listOf(end.reason, end.whole, end.finished, end.looked), "at $at of $all")
            assertTrue(p.store.all().isNotEmpty())
            w.script = {}
            p.tap("a")
            p.rest()
            p.assertMet("at $at")
            assertTrue(w.requests.size < all + 85, "what came is not asked for again: ${w.requests.size} for $all")
        }
        val end = Reconciler.Ended(Reconciler.Reason.BUDGET, null, 0, 1, 7, 1, 0, false, null)
        assertFalse(end.finished, "a block failed three times")
        assertFalse(Reconciler.Ended(Reconciler.Reason.CANCELLED, null, 0, 0, 7, 0, 0, false, null).finished)
    }

    /** A stop in the middle keeps the tap, and the next start asks for nothing twice. */
    @Test
    fun aPauseKeepsTheTap() {
        val w = World()
        val p = phone(w, a)
        p.tap("a")
        w.script = { n -> if (n == 5) p.loop.pause() }
        p.rest()
        assertEquals(Reconciler.Reason.PAUSED, p.ends.last().reason)
        assertEquals(listOf("a"), p.asks.all.map { it.area })
        w.script = {}
        p.rest()
        assertTrue(p.recs.single().done)
        assertEquals(tilesOf(asked(a)).size, w.requests.size)
        assertEquals(w.requests.size, w.requests.distinct().size)
    }

    /** Only the elevation is newer: no map tile is asked for. */
    @Test
    fun anElevationUpdateAsksNoMapTile() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        w.requests.clear()
        w.dem = "d2"
        p.tap("a")
        p.rest()
        assertTrue(w.requests.isNotEmpty() && w.requests.all { "@d2/" in it }, w.requests.take(3).toString())
        p.assertMet("renewed")
    }

    /** What the app asks for itself, or renews by itself, is counted for no tap of the user's. */
    @Test
    fun aRoadsRowSpendsNoTapOfTheUser() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC }
        val p = phone(w, Rec("r", roads = true), a)
        assertTrue(p.loop.tap("r", Asks.By.APP))
        w.clock += 1_000
        p.tap("a")
        var looked = 0
        w.script = { _ ->
            if (p.loop.at == "r") {
                looked++
                assertEquals(emptyMap(), p.asks.of("a")!!.spent)
            }
        }
        p.rest()
        assertTrue(looked > 0 && p.recs.all { it.done })
    }

    @Test
    fun anAutomaticPassNeverSpendsATap() {
        val w = World()
        val p = phone(w)
        w.fill(p, a, b)
        p.causes.clear()
        w.map = "v2"
        w.automatic = true
        // The user taps the other one while the app renews the first by itself.
        var first: String? = null
        fun other() = if (first == "a") "b" else "a"
        w.script = { _ ->
            if (first == null) {
                first = p.loop.at
                p.loop.tap(other())
            }
            if (p.loop.at == first) assertEquals(emptyMap(), p.asks.of(other())?.spent.orEmpty())
        }
        p.loop.opened()
        p.rest()
        p.rest()
        assertEquals(Reconciler.Cause.REFRESH, p.causes.first())
        assertTrue(Reconciler.Cause.TAP in p.causes)
        p.assertMet("both renewed")
        assertEquals(0, p.asks.all.size)
    }

    /** The area whose refresh was cancelled stays as it is, whatever day it is and however often the app is opened; a tap takes the cancel back for good. */
    @Test
    fun nothingButATapTakesACancelBack() {
        val w = World().apply { automatic = true }
        var p = phone(w)
        w.fill(p, a, b.copy(place = 4))
        w.map = "v2"
        p.loop.opened()
        p.loop.cancel("a")
        assertEquals(listOf(true, false), p.recs.map { it.cancelled })
        fun newer() = p.recs.map { p.loop.standing(it.id)!!.newer > 0 }
        p.rest()
        assertEquals(listOf(true, false), newer())
        w.clock += day
        p.loop.newDay()
        p.rest()
        assertEquals(listOf(true, false), newer())
        for (anew in listOf(false, true)) {
            if (anew) { p.store.close(); p = Phone(p.at, w) }
            p.loop.opened()
            p.rest()
            assertEquals(listOf(true, false), newer(), "another process: $anew")
        }
        p.tap("a")
        p.rest()
        assertEquals(listOf(false, false), newer())
        w.map = "v3"
        p.loop.opened()
        p.rest()
        assertEquals(listOf(false, false), newer(), "it is refreshed again")
    }

    /** An area whose tiles lie in a staged file alone reads as complete, for the map reads that file too; with one of them gone it does not. */
    @Test
    fun whatCountsAsHeldIsWhatTheMapDraws() {
        val key = BlockKey(BlockLayer.MAP, 11, 330, 720)
        val own = OwnGround(a.asked).tiles(key, 12)
        assertEquals(2, own.count)
        for (lost in listOf(null, (0 until 5).last { own.has(it) })) {
            val w = World()
            val p = phone(w, a.copy(done = true))
            for ((k, depth) in asked(a).walk()) {
                val copy = w.copyOf(k.layer)
                val tiles = HashMap<Int, BlockTile>()
                BlockTiles.forEach(k, depth) { z, x, y -> BlockTiles.index(k, z, x, y).let { i -> if (k != key || own.has(i) && i != lost) tiles[i] = BlockTile(w.bytes(k.layer, "$copy/$z/$x/$y"), MapSchema.OUTDOORS) } }
                BlockContent(k, BlockGather.metaOf(copy), w.clock, tiles).let { if (k == key) p.store.stage(it) else p.store.commit(it) }
            }
            var drawn = 0
            BlockTiles.forEach(key, 12) { z, x, y -> if (own.has(BlockTiles.index(key, z, x, y)) && p.held.read("s/osm@v1", z, x, y, "pbf") != null) drawn++ }
            val s = p.loop.standing("a")!!
            assertEquals(if (lost == null) listOf(2, 0, 1) else listOf(1, 1, 0), listOf(drawn, s.missing, s.edges), "without $lost")
            assertEquals(lost == null, s.tilesHeld == s.tiles)
        }
    }

    /** A finished area whose record speaks yet, and which lacks only what lies beyond its own shape: its blocks speak from now on, and nobody is asked. */
    @Test
    fun anAreaThatLacksOnlyItsEdgesSettles() {
        for (public in listOf(true, false)) {
            val w = World().apply { this.public = public; if (public) schema = MapSchema.PUBLIC }
            val p = phone(w, a.copy(done = true, settled = false))
            val own = OwnGround(a.asked)
            for ((k, depth) in asked(a, top = if (public) Blocks.TRUNK_TOP else Blocks.ELEVATION_TOP).walk()) if (k.isTrunk || own.tiles(k, depth).count > 0) {
                val copy = w.copyOf(k.layer)
                val tiles = HashMap<Int, BlockTile>()
                BlockTiles.forEach(k, depth) { z, x, y -> tiles[BlockTiles.index(k, z, x, y)] = BlockTile(w.bytes(k.layer, "$copy/$z/$x/$y"), if (k.layer == BlockLayer.MAP) w.schema else MapSchema.UNKNOWN) }
                p.store.commit(BlockContent(k, BlockGather.metaOf(copy), w.clock, tiles))
            }
            assertFalse(p.loop.standing("a")!!.speaks)
            p.rest()
            assertEquals(listOf<Any>(0, true, true), listOf(w.requests.size, p.recs.single().settled, p.recs.single().done), "public $public")
            assertTrue(p.loop.standing("a")!!.let { it.speaks && it.missing == 0 && it.edges > 0 }, "public $public")
            // They are fetched with the next tap all the same.
            p.tap("a")
            p.rest()
            p.assertMet("public $public")
            assertEquals(0, p.loop.standing("a")!!.edges)
        }
    }

    /** A download whose own ground came is finished, though the source refuses a tile beyond it; that one is tried as often as any. */
    @Test
    fun aDownloadIsFinishedWithoutATileBeyondItsShape() {
        val w = World().apply { failing += "12/661/1441.pbf" }
        val p = phone(w, a)
        p.tap("a")
        p.rest()
        assertEquals(listOf(true, true), listOf(p.recs.single().done, p.ends.last().whole))
        assertEquals(listOf("a"), p.asks.all.map { it.area })
        repeat(4) { p.rest() }
        assertEquals(6, w.requests.count { "12/661/1441.pbf" in it })
        assertEquals(emptyList(), p.asks.all)
    }

    /** "Less detail" asks for nothing that the area does not have: neither its row nor the loop finds anything to fetch. */
    @Test
    fun lessDetailLacksNothing() {
        for (tapped in listOf(true, false)) {
            val w = World()
            val p = phone(w)
            w.fill(p, a.copy(depth = 13))
            p.less("a", 12)
            p.rest()
            val s = p.loop.standing("a-")!!
            assertEquals(listOf<Any?>(true, 0, 0, 0, 0, 1.0, 100.0), listOf(s.speaks, s.missing, s.lacking, s.newer, s.edges, s.share, s.percentDone))
            if (tapped) p.tap("a-") else { w.automatic = true; p.loop.opened() }
            p.rest()
            assertEquals(emptyList(), w.requests.toList(), "tapped $tapped")
            p.assertMet("tapped $tapped")
        }
    }

    /** A square that the wider margin of an earlier build brought: nobody asks for it any more, so it is not renewed; only a release would take it, so it stays. */
    @Test
    fun whatAnOlderMarginBroughtStaysAsItIs() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        val beyond = BlockKey(BlockLayer.MAP, 11, 328, 720)
        assertNull(asked(a).depth(beyond))
        val tiles = HashMap<Int, BlockTile>()
        BlockTiles.forEach(beyond, 12) { z, x, y -> tiles[BlockTiles.index(beyond, z, x, y)] = BlockTile(w.bytes(BlockLayer.MAP, "s/osm@v1/$z/$x/$y.pbf"), MapSchema.OUTDOORS) }
        p.store.commit(BlockContent(beyond, BlockGather.metaOf("s/osm@v1"), w.clock, tiles))
        w.map = "v2"
        p.tap("a")
        p.rest()
        p.assertMet("renewed")
        assertTrue(w.requests.isNotEmpty() && w.requests.none { keyOf(it) == beyond })
        assertEquals(listOf("s/osm@v1"), p.store.files(beyond).map { it.copyName })
    }

    /** A cancel of an automatic refresh between two passes holds, and past the next opening, until a tap. */
    @Test
    fun aCancelOfARefreshHoldsBetweenTwoAreas() {
        val far = b.copy(place = 4)
        val own = (tilesOf(asked(far)) - tilesOf(asked(a)).toSet()).toSet()
        fun begun() = phone(World()).also { p -> p.w.fill(p, a, far); p.w.map = "v2"; p.w.automatic = true; p.loop.opened() }
        var steps = 0
        begun().let { p -> p.onBegan = { steps++ }; p.hook = { h, _ -> if (h != "ask" && p.loop.at == null) steps++ }; p.rest() }
        for (k in 0 until steps) {
            val p = begun()
            var step = 0
            var asked = -1
            fun here() { if (step++ == k) { asked = p.w.requests.size; p.cancel("b") } }
            p.onBegan = { here() }
            p.hook = { h, _ -> if (h != "ask" && p.loop.at == null) here() }
            p.rest()
            p.rest()
            p.onBegan = {}
            p.hook = { _, _ -> }
            p.loop.opened()
            p.rest()
            if (asked >= 0) assertEquals(emptyList(), plain(p.w.requests.drop(asked)).filter { it in own }, "step $k")
            p.tap("b")
            p.rest()
            p.assertMet("tapped after step $k")
        }
    }

    /** T572b's mover: overview tiles that an older app kept, above all that an area wants, are renewed with it, and nobody misses them. */
    @Test
    fun theOverviewAboveIsRenewedAndNeverMissed() {
        val kept = listOf(BlockKey(BlockLayer.MAP, 7, 330 shr 4, 720 shr 4), BlockKey(BlockLayer.ELEVATION, 5, 330 shr 6, 720 shr 6))
        val paths = listOf("7/20/45.pbf", "5/5/11.png")
        for (versions in listOf(true, false)) for (refused in listOf(false, true)) for (tapped in listOf(true, false)) {
            val label = "versions $versions, refused $refused, tapped $tapped"
            val w = World()
            if (!versions) { w.map = ""; w.dem = "" }
            val p = phone(w)
            w.fill(p, a)
            for (k in kept) p.store.commit(BlockContent(k, BlockGather.metaOf(w.copyOf(k.layer)), w.clock, mapOf(0 to BlockTile(w.bytes(k.layer, "old"), if (k.layer == BlockLayer.MAP) MapSchema.OUTDOORS else MapSchema.UNKNOWN))))
            fun lies(k: BlockKey) = p.store.content(p.store.files(k).single())!!.tiles.getValue(0).bytes!!.toList()
            val old = kept.map(::lies)
            fun ask() { if (tapped) p.tap("a") else { w.automatic = true; p.loop.opened() }; p.rest() }
            ask()
            assertEquals(emptyList(), w.requests, label) // nothing is newer, and what is not held above is not missing
            assertEquals(listOf(0, 0, 0), p.loop.standing("a")!!.let { listOf(it.missing, it.edges, it.newer) }, label)
            if (versions) { w.map = "v2"; w.dem = "d2" } else w.clock += 400 * day
            if (refused) w.failing += paths
            ask()
            assertEquals(paths.toSet(), w.requests.map { it.substringAfter('/').substringAfter('/') }.filter { it.substringBefore('/').toInt() < if (it.endsWith("pbf")) 8 else 6 }.toSet(), label)
            assertEquals(!refused, kept.map(::lies).zip(old).all { (now, before) -> now != before }, label)
            val end = p.ends.last()
            assertEquals(listOf<Any?>(Reconciler.Reason.DONE, 0, 0, 0, true), listOf(end.reason, end.left, end.heldBack, end.edges, end.whole), label)
            assertEquals(emptyList(), p.asks.all, label)
            assertEquals(listOf(0, 0, 0, 0), p.loop.standing("a")!!.let { listOf(it.missing, it.edges, it.newer, it.heldBack) }, label)
            val n = w.requests.size
            p.loop.wake("again")
            p.rest()
            assertEquals(n, w.requests.size, label)
        }
    }

    /** A roads row wants z7 alone, which lies above every other area's trunk: there it is its own, and missing until it is fetched. */
    @Test
    fun aRoadsRowIsFetchedAboveTheTrunk() {
        for (beside in listOf(false, true)) for (refused in listOf(false, true)) {
            val label = "beside another $beside, refused $refused"
            val w = World()
            val p = phone(w)
            if (beside) w.fill(p, a)
            p.add(Rec("r", roads = true))
            assertEquals(1, p.loop.standing("r")!!.missing, label)
            if (refused) w.failing += "7/20/45.pbf"
            p.tap("r")
            p.rest()
            assertEquals(listOf("s/osm@v1/7/20/45.pbf"), w.requests.distinct(), label)
            assertEquals(if (refused) 1 else 0, p.loop.standing("r")!!.missing, label)
            assertEquals(if (refused) 1 else 0, p.ends.last().left, label)
            assertEquals(!refused, p.recs.single { it.id == "r" }.done, label)
        }
    }

    /**
     * A source that is away for a day, and something that wakes the loop every minute: it is asked a few times and not a thousand, the timer
     * comes at its time, and what the user does in between is not kept waiting.
     */
    @Test
    fun theBackOffSpacesTheRuns() {
        for (kind in listOf("a tap", "an unfinished area", "the automatic refresh", "a tap at the public host")) {
            val w = World()
            val p = Phone(folder(), w, paced = true)
            when (kind) {
                "a tap" -> p.add(a)
                "a tap at the public host" -> { p.add(a); w.public = true; w.schema = MapSchema.PUBLIC }
                "an unfinished area" -> p.add(a.copy(resumes = true))
                else -> { w.fill(p, a); w.map = "v2"; w.dem = "d2"; w.automatic = true }
            }
            w.away = true
            val asked = ArrayList<Long>()
            fun run() {
                p.queued?.let { r ->
                    p.queued = null
                    val n = w.requests.size
                    val at = w.clock
                    r.run()
                    if (w.requests.size > n) asked += at
                }
            }
            if (kind.startsWith("a tap")) p.tap("a") else p.loop.opened()
            run()
            val begin = asked.single()
            while (w.clock < begin + day) {
                p.timer?.takeIf { it <= w.clock }?.let { p.timer = null; p.loop.wake("back-off") }
                p.loop.wake("something")
                run()
                w.clock += 60_000
            }
            assertTrue(asked.size in 10..20, "$kind: ${asked.map { (it - begin) / 1000 }}")
            asked.zipWithNext().map { (x, y) -> y - x }.forEachIndexed { i, gap ->
                val wait = ResumeCheck.BACKOFF_MS.let { it[minOf(i, it.lastIndex)] }
                assertTrue(gap in wait..wait + 125_000, "$kind: ${asked.map { (it - begin) / 1000 }}")
            }
            assertTrue(assertNotNull(p.timer, kind) > w.clock, kind)

            val n = asked.size
            p.loop.wake("something")
            run()
            assertEquals(n, asked.size, kind)
            p.tap("a")
            run()
            assertEquals(n + 1, asked.size, "$kind: a tap")
            p.loop.opened()
            run()
            assertEquals(n + 2, asked.size, "$kind: an opening")
            w.away = false
            p.loop.wake("something")
            run()
            assertEquals(n + 2, asked.size, "$kind: the source is back, and nobody knows")
            w.clock = p.timer!!
            p.loop.wake("back-off")
            run()
            p.assertMet(kind)
            assertTrue(p.recs.single().done, kind)
            assertEquals(emptyList(), p.asks.all, kind)
        }
    }

    /** A tile that the source refuses is tried in three runs, and the second and the third wait their time. */
    @Test
    fun aTileThatFailsIsTriedAtItsTimes() {
        val w = World()
        val p = Phone(folder(), w, paced = true)
        p.add(a)
        w.failing += "12/660/1440.pbf"
        p.tap("a")
        val begin = w.clock
        val asked = ArrayList<Long>()
        while (w.clock < begin + day) {
            p.queued?.let { r ->
                p.queued = null
                val n = w.requests.size
                val at = w.clock
                r.run()
                if (w.requests.size > n) asked += (at - begin) / 1000
            }
            w.clock += 10_000
            p.loop.wake("something")
        }
        assertEquals(3, asked.size, "$asked")
        assertTrue(asked[1] in 30L..45L && asked[2] - asked[1] in 120L..135L, "$asked")
    }

    /** While the back-off holds, what a Remove let go goes all the same. */
    @Test
    fun aReleaseWaitsForNoBackOff() {
        val w = World()
        val p = Phone(folder(), w, paced = true)
        w.fill(p, a, b)
        w.map = "v2"
        w.away = true
        p.tap("a")
        p.queued!!.also { p.queued = null }.run()
        w.requests.clear()
        p.releases.act(ReleaseLog.Kind.REMOVE, "b") { l -> l.filterNot { it.id == "b" } }
        p.loop.wake("the list")
        p.queued!!.run()
        assertEquals(emptyList(), w.requests.toList())
        assertEquals(emptyList(), p.releases.open.map { it.name })
        assertEquals(asked(a).walk().map { it.first.toString() }.toSet(), p.store.all().filter { !it.staged }.map { it.key.toString() }.toSet())
    }

    /** Once the record says that it is cancelled, a kill brings no download back, and no update. */
    @Test
    fun aCancelCutShortByAKillHolds() {
        for (update in listOf(false, true)) {
            val w = World()
            val p = phone(w)
            if (update) { w.fill(p, a); w.map = "v2" } else p.add(a.copy(resumes = true))
            p.tap("a")
            val at = ArrayList<File>()
            p.hook = { _, _ -> at += freeze(p.at) }
            p.cancel("a")
            p.hook = { _, _ -> }
            at += freeze(p.at)
            val held = at.map { Phone(it, w.copy()) }.count { q ->
                val cancelled = q.recs.single().cancelled
                q.loop.opened()
                q.rest()
                if (cancelled) assertEquals(listOf<Any>(0, emptyList<Asks.Tap>(), true), listOf(q.w.requests.size, q.asks.all, q.recs.single().cancelled), "update $update")
                cancelled
            }
            assertTrue(held in 2 until at.size, "update $update: $held of ${at.size}")
        }
    }

    /** A cancelled area that is removed leaves nothing of the cancel to one that comes with the same id, a country's roads row: it is renewed by itself like any other. */
    @Test
    fun aRemovedAreaTakesItsCancelAlong() {
        val w = World()
        val p = phone(w, a)
        p.tap("a")
        p.cancel("a")
        p.remove("a")
        p.loop.removed("a")
        p.rest()
        p.add(a)
        assertTrue(p.loop.tap("a", Asks.By.APP))
        p.rest()
        assertTrue(p.recs.single().done, "the app's own tap was always served")
        w.map = "v2"
        w.automatic = true
        p.loop.opened()
        p.rest()
        assertEquals(Reconciler.Cause.REFRESH, p.causes.last())
        p.assertMet("renewed")
    }

    private val Phone.savedTiles get() = store.all().filter { !it.staged }.sumOf { store.tilesOf(it).count }

    /** The row's own Remove says how far it is, and deletes also while the loop is stopped; it begins nothing that was stopped. */
    @Test
    fun aCallerDeletesWhatItsActLetGo() {
        for (stopped in listOf(false, true)) {
            val w = World()
            val p = phone(w)
            w.fill(p, a.copy(depth = 13), b)
            if (stopped) p.loop.pause(theUser = true)
            var before = p.savedTiles
            assertEquals(0, p.lessHere("a", 12).let { gone -> (before - p.savedTiles - gone).also { assertTrue(gone > 0) } }, "less, stopped $stopped")
            assertEquals(0, p.heard.first().first)
            assertEquals(1, p.heard.map { it.second }.distinct().size)
            assertEquals(p.heard.last().second, p.heard.last().first)
            p.heard.clear()
            before = p.savedTiles
            val gone = p.removeHere("a-")
            assertEquals(listOf(before - p.savedTiles, 0 to gone, gone to gone), listOf(gone, p.heard.first(), p.heard.last()), "remove, stopped $stopped")
            assertTrue(gone > 0)
            assertEquals(asked(b).walk().map { it.first.toString() }.toSet(), p.store.all().map { it.key.toString() }.toSet())
            assertEquals(emptyList(), p.releases.open)
            assertEquals(stopped, p.loop.isStopped)
            assertNotNull(p.queued, "the loop looks at the list again").run()
            assertEquals(emptyList(), w.requests.toList())
        }
    }

    /** What the caller could not delete, the loop does; and what came for the loop meanwhile was not lost. */
    @Test
    fun whatACallerLeavesTheLoopTakesUp() {
        val c = Rec("c", place = 3)
        val w = World()
        val p = phone(w)
        w.fill(p, a.copy(depth = 13), b, c)
        var full = true
        p.hook = { h, _ -> if (h == "WRITE" && full) { full = false; p.remove("c"); throw IOException("No space left on device") } }
        p.lessHere("a", 12) // a cut is a write
        assertFalse(full)
        assertEquals(2, p.releases.open.size)
        p.hook = { _, _ -> }
        p.queued!!.run()
        assertEquals(emptyList(), p.releases.open)
        assertEquals(asked(a.copy(depth = 12), b).walk().toMap(), p.store.all().associate { it.key to it.copy.depth!! })
        assertEquals(emptyList(), w.requests.toList())
    }

    /** What a Remove left goes while the loop is stopped too, and that begins no download that the user or the system stopped. */
    @Test
    fun whatIsLeftOfARemoveGoesWithoutLiftingAStop() {
        for (theUser in listOf(true, false)) {
            val w = World()
            val p = phone(w)
            w.fill(p, a)
            p.add(b)
            p.tap("b")
            p.loop.pause(theUser)
            val e = (p.releases.act(ReleaseLog.Kind.REMOVE, "a", byCaller = true) { l -> l.filterNot { it.id == "a" } } as ReleaseLog.Outcome.Done).entry!!
            p.releases.giveBack(e)
            p.rest(Reconciler.Waker.OTHER)
            assertEquals(emptyList(), p.releases.open, "by the user $theUser")
            assertEquals(listOf<Any>(true, 0, listOf("b")), listOf(p.loop.isStopped, w.requests.size, p.asks.all.map { it.area }), "by the user $theUser")
            p.rest(Reconciler.Waker.USER)
            assertTrue(p.recs.single().done, "by the user $theUser")
        }
    }

    /** Beside a pass over another area: the pass leaves the caller's entry alone, and ends whole. */
    @Test
    fun aPassGoesOnBesideACallersRelease() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        p.add(b)
        p.tap("b")
        var entry: ReleaseLog.Entry? = null
        w.script = { n -> if (n == 3) entry = (p.releases.act(ReleaseLog.Kind.REMOVE, "a", byCaller = true) { l -> l.filterNot { it.id == "a" } } as ReleaseLog.Outcome.Done).entry }
        p.rest()
        assertTrue(p.recs.single().done)
        assertEquals(listOf(entry), p.releases.open)
        val all = p.savedTiles
        assertEquals(all, p.loop.carry(entry!!) + p.savedTiles)
        assertEquals(asked(b).walk().map { it.first.toString() }.toSet(), p.store.all().map { it.key.toString() }.toSet())
    }

    /** Removed while it is at work, in the middle of a block: no tile is asked for after the one under way, and its tap is gone at once, so that an area which comes with the same id is not begun for it. */
    @Test
    fun aRemoveTakesItsTapAlong() {
        val x = World()
        val r = a.copy(depth = 14)
        val q = phone(x, r)
        val at = tilesOf(asked(r)).size - 30
        var left: List<Asks.Tap>? = null
        x.script = { n -> if (n == at) { q.releases.act(ReleaseLog.Kind.REMOVE, "a") { emptyList() }; q.loop.removed("a"); left = q.asks.all } }
        q.tap("a")
        q.rest()
        assertEquals(emptyList(), left)
        assertEquals(listOf(0, 0, at + 1), listOf(q.asks.all.size, q.recs.size, x.requests.size))
    }

    /** Download, Cancel, Download: the second tap is served, whatever becomes of the process; the app's own tap takes no cancel back. */
    @Test
    fun aTapAfterACancelIsServed() {
        val w = World()
        var p = phone(w, a.copy(resumes = true))
        p.cancel("a")
        p.rest()
        p.loop.tap("a", Asks.By.APP)
        p.rest()
        assertEquals(emptyList(), w.requests.toList())
        p.tap("a")
        assertFalse(p.recs.single().cancelled)
        p = Phone(p.at, w)
        p.rest()
        assertTrue(p.recs.single().done)
        // One that could not be stored leaves the cancel.
        val q = phone(World(), a.copy(cancelled = true))
        q.hook = { h, _ -> if (h == "asks WRITE") throw IOException("No space left on device") }
        assertFalse(q.loop.tap("a"))
        assertTrue(q.recs.single().cancelled)
    }

    /** A download killed half way, a new version, and the automatic refresh off: only what is missing is fetched, and then the row offers the rest. */
    @Test
    fun aDownloadThatGoesOnByItselfUpdatesNothing() {
        class Killed : Error("killed")
        val w = World()
        val r = a.copy(wide = 1.5, resumes = true)
        val p = phone(w, r)
        p.hook = { h, _ -> if (h == "ask" && w.requests.size == tilesOf(asked(r)).size / 2) throw Killed() }
        assertTrue(runCatching { p.rest() }.exceptionOrNull() is Killed)
        p.hook = { _, _ -> }
        p.store.close()
        w.map = "v2"
        w.dem = "d2"
        val q = Phone(freeze(p.at), w)
        val saved = q.store.all().filter { !it.staged }.map { it.key }.toSet()
        assertTrue(saved.size > 3)
        w.requests.clear()
        q.rest()
        assertTrue(q.recs.single().done && w.used == 0L)
        assertEquals(emptyList(), w.requests.filter { keyOf(it) in saved })
        assertEquals(listOf<Any>(true, 0, saved.size), q.loop.standing("a")!!.let { listOf(it.speaks, it.missing, it.newer) })
        val n = w.requests.size
        q.rest()
        assertEquals(n, w.requests.size)
        q.tap("a")
        q.rest()
        q.assertMet("tapped")
    }

    /** The pass that only writes down that an area is whole asks nobody, though the source has something new by then. */
    @Test
    fun thePassOfAnUnsettledAreaAsksNobody() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC }
        val p = phone(w)
        w.fill(p, a)
        p.unsettle("a")
        p.store.close()
        val q = Phone(p.at, w)
        q.onBegan = { w.map = "v2"; w.dem = "d2" }
        q.rest()
        assertEquals(1, q.ends.size)
        assertEquals(emptyList(), w.requests.toList())
        assertFalse(q.recs.single().settled, "it needs something after all")
    }

    @Test
    fun theDaysLimitStopsTheAppAndNotATap() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        w.map = "v2"
        w.automatic = true
        w.limit = 60
        p.loop.opened()
        p.rest()
        assertEquals(Reconciler.Reason.DAY, p.ends.last().reason)
        assertTrue(w.used >= 60 && w.requests.size <= 5, "the open block is finished: ${w.requests.size}")
        assertTrue(p.recs.single().done, "a finished area stays finished")
        val used = w.used
        p.loop.tap("a")
        p.rest()
        p.assertMet("tapped")
        assertEquals(used, w.used)
    }

    /** How long a refresh takes is told of every area that is kept up to date, also of one that this opening's run has passed. */
    @Test
    fun theDaysThatARefreshTakesAreKnown() {
        val w = World()
        val p = phone(w)
        w.fill(p, a, b)
        w.map = "v2"
        assertEquals(emptyMap(), p.loop.days(), "nothing is fetched automatically")
        w.automatic = true
        assertEquals(mapOf("a" to 1, "b" to 1), p.loop.days(), "without a limit")
        w.limit = 60
        p.loop.opened()
        p.rest()
        p.loop.days().let { assertTrue(it.getValue("a") >= 2 && it.getValue("b") >= 2, "$it") }
        w.public = true
        assertEquals(emptyMap(), p.loop.days(), "the public host")
        w.public = false
        p.loop.tap("a")
        p.rest()
        assertEquals(setOf("b"), p.loop.days().keys)
        p.loop.tap("b")
        p.rest()
        assertEquals(emptyMap(), p.loop.days(), "nothing is older")
    }

    /** The notification's worker stays while the loop is at work, also before it has an area. */
    @Test
    fun theLoopSaysWhetherItIsAtWork() {
        val w = World()
        val p = phone(w, a)
        assertFalse(p.loop.busy)
        p.loop.tap("a")
        assertTrue(p.loop.busy, "a run is asked for")
        p.onBegan = { assertTrue(p.loop.busy) }
        w.script = { n -> if (n == 2) { script = { _ -> }; p.loop.pause() } }
        assertFalse(p.loop.isStopped)
        p.queued!!.run()
        p.queued = null
        assertEquals(Reconciler.Reason.PAUSED, p.ends.last().reason)
        assertEquals(false to true, p.loop.busy to p.loop.isStopped)
        p.loop.wake("the network")
        assertTrue(p.loop.isStopped, "that begins nothing")
        p.rest()
        assertFalse(p.loop.isStopped)
        p.assertMet("gone on")
    }

    @Test
    fun aPassSaysWhyItBegins() {
        val w = World()
        val p = phone(w, a.copy(resumes = true))
        p.rest()
        assertEquals(listOf(Reconciler.Cause.RESUME), p.causes)
        w.map = "v2"
        p.tap("a")
        p.rest()
        w.map = "v3"
        w.automatic = true
        p.loop.opened()
        p.rest()
        assertEquals(listOf(Reconciler.Cause.TAP, Reconciler.Cause.REFRESH), p.causes.drop(1))
        w.automatic = false
        p.unsettle("a")
        p.rest()
        assertEquals(Reconciler.Cause.SILENT, p.causes.last())
    }

    /** What the budget is asked: also of an area that is not on the list yet. */
    @Test
    fun whatAPassWouldBringIsKnownBeforeIt() {
        val w = World()
        val p = phone(w)
        val maps = asked(a).walk().filter { it.first.layer == BlockLayer.MAP }.sumOf { (k, d) -> BlockTiles.whole(k, d).count.toLong() }
        val all = tilesOf(asked(a)).size.toLong()
        p.loop.cost(a.kept).let {
            assertEquals(listOf<Any>(maps, 0L, false, all, 0L), listOf(it.mapTiles, it.replaces, it.elevationOnly, it.tiles, it.ofMaps))
            assertTrue(it.adds > 0)
        }
        w.fill(p, a)
        p.loop.cost(a.kept).let { assertEquals(listOf<Any>(0L, 0L, 0L, false), listOf(it.adds, it.replaces, it.mapTiles, it.elevationOnly)) }
        assertTrue(p.loop.cost(b.kept).mapTiles in 1 until maps, "the trunk of its neighbour is there")
        w.dem = "d2"
        p.loop.cost(a.kept).let {
            assertEquals(listOf<Any>(0L, true), listOf(it.mapTiles, it.elevationOnly))
            assertTrue(it.adds > 0 && it.replaces > 0, "the older tiles go")
        }
        w.map = "v2"
        p.loop.cost(a.kept).let { assertEquals(listOf<Any>(maps, false), listOf(it.mapTiles, it.elevationOnly)) }
    }

    /** A pass fetches a block as deep as anyone who asks wants it: so does the figure say, also while the deeper area beside it waits. */
    @Test
    fun aDeeperNeighbourThatWaitsCountsInTheBlocksShared() {
        val w = World()
        val deep = a.copy(depth = 14)
        val p = phone(w, deep)
        val ask = Rec("n", depth = 12).kept
        fun tiles(depth: (BlockKey, Int) -> Int) = asked(Rec("n", depth = 12)).walk().sumOf { (k, d) -> BlockTiles.whole(k, depth(k, d)).count.toLong() }
        val alone = tiles { _, d -> d }
        val shared = tiles { k, d -> maxOf(d, asked(deep).depth(k) ?: d) }
        assertTrue(shared > alone)
        assertEquals(shared, p.loop.cost(ask).tiles)
        p.cancel("a")
        assertEquals(alone, p.loop.cost(ask).tiles, "one that is cancelled asks for nothing")
        p.add(Rec("n", depth = 12))
        p.tap("n")
        p.rest()
        assertEquals(alone, w.requests.size.toLong())
    }

    /** What a map has does not come, and it is said how much that is: it goes with the map. */
    @Test
    fun theTilesOfAMapAreCountedApart() {
        val w = World().apply { mapped = true }
        val p = phone(w)
        val (under, rest) = asked(a).walk().map { it.first to BlockTiles.whole(it.first, it.second).count.toLong() }.partition { !it.first.isTrunk }
        p.loop.cost(a.kept).let { assertEquals(listOf(rest.sumOf { it.second }, under.sumOf { it.second }), listOf(it.tiles, it.ofMaps)) }
        w.mapped = false
        w.fill(p, a)
        w.mapped = true
        p.loop.cost(a.kept).let { assertEquals(listOf(0L, 0L), listOf(it.tiles, it.ofMaps), "the area has them itself") }
    }

    /** For the debug routes: an area's blocks as the loop sees them, those it is told to hold back, and what a refresh would fetch. */
    @Test
    fun theLoopSaysHowAnAreasBlocksStand() {
        val w = World()
        val p = phone(w, a)
        assertEquals(asked(a).walk().map { it.first }.toList(), p.loop.blocksOf("a").map { it.key })
        assertTrue(p.loop.blocksOf("a").all { it.state == BlockState.MISSING })
        assertEquals(emptyList(), p.loop.blocksOf("nobody"))
        w.fill(p, a)
        assertTrue(p.loop.blocksOf("a").all { it.state == BlockState.MET })
        w.map = "v2"
        val older = p.loop.blocksOf("a").filter { it.state == BlockState.STALE }.map { it.key }
        assertEquals(asked(a).walk().map { it.first }.filter { it.layer == BlockLayer.MAP }.toList(), older)
        assertTrue(older.none { p.loop.isHeldBack(it) })
        p.loop.holdBack(older.take(1))
        assertEquals(older.take(1), older.filter { p.loop.isHeldBack(it) })
        w.map = "v3"
        assertTrue(older.none { p.loop.isHeldBack(it) }, "of that version only")
        // The refresh's plan, also of a public source when it is asked for so; nothing begins.
        w.automatic = true
        assertEquals(older.toSet(), p.loop.planned()!!.first.automatic.map { it.need.key }.toSet())
        w.public = true
        assertNull(p.loop.planned())
        assertEquals(setOf("a"), p.loop.planned(anyway = true)!!.second.keys)
        assertFalse(p.loop.busy)
    }

    @Test
    fun aGatedAreaWaitsAndATapIsKept() {
        val w = World().apply { gated = setOf("a"); automatic = true }
        val p = phone(w, a)
        p.loop.tap("a")
        p.loop.opened()
        p.rest()
        assertEquals(listOf(0, 1), listOf(w.requests.size, p.asks.all.size))
        w.gated = emptySet()
        p.rest()
        assertTrue(p.recs.single().done)
    }

    @Test
    fun aRaiseLeftForLaterIsNotFetchedAndLosesNothing() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        p.remove("a")
        p.add(a.copy(id = "c", depth = 13, held = 12, done = true))
        p.rest()
        p.loop.tap("c")
        w.requests.clear()
        p.rest()
        assertTrue(w.requests.none { "/13/" in it })
        p.assertMet("at the depth it holds")
        // What of the detail is held already stays, through an update too.
        val x = World()
        val q = phone(x)
        x.fill(q, a.copy(depth = 13))
        fun depths() = q.store.all().filter { it.layer == BlockLayer.MAP && !it.key.isTrunk }.associate { "${it.key} ${it.copyName}" to it.copy.depth }
        val before = depths()
        assertTrue(before.values.any { it == 13 })
        q.later("a", 12)
        q.rest()
        assertEquals(before, depths())
        x.map = "v2"
        q.tap("a")
        q.rest()
        assertEquals(before.mapKeys { it.key.replace("@v1", "@v2") }, depths())
    }

    @Test
    fun aMountedMapMeetsItsGround() {
        val w = World()
        val p = phone(w, a.copy(dem = false))
        p.maps = { k -> if (k.isTrunk) emptyList() else listOf(BlockCopy("m", "map:m", 14, 0, origin = BlockOrigin.PACK)) }
        p.loop.tap("a")
        p.rest()
        assertTrue(w.requests.all { keyOf(it).isTrunk } && w.requests.isNotEmpty())
        // The map is taken away: its ground is missing, and nothing else.
        w.requests.clear()
        p.maps = { emptyList() }
        assertTrue(p.loop.standing("a")!!.let { it.speaks && it.missing > 0 && it.newer == 0 })
        p.loop.tap("a")
        p.rest()
        assertTrue(w.requests.none { keyOf(it).isTrunk })
    }

    /** A map removed after the upgrade: the area says that some is missing, and the public host is asked for none of it before a tap. */
    @Test
    fun aRemovedMapAsksThePublicHostForNothingByItself() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC; automatic = true; mapped = true }
        val p = phone(w)
        w.fill(p, a.copy(dem = false))
        assertEquals(0, p.loop.standing("a")!!.missing)
        w.mapped = false
        val q = Phone(p.at, w)
        q.loop.opened()
        q.rest()
        assertEquals(emptyList(), w.requests.toList())
        assertTrue(q.loop.standing("a")!!.let { it.speaks && it.lacking > 0 && it.newer == 0 } && q.recs.single().done)
        q.loop.tap("a")
        q.rest()
        assertTrue(w.requests.isNotEmpty() && w.requests.none { keyOf(it).isTrunk })
        q.assertMet("after its tap")
    }

    /** An area inside a file's: the file's trunk stays when its own area is removed, and goes once the other is too. */
    @Test
    fun aFilesTrunkStaysWhileAnotherAreaWantsIt() {
        val w = World().apply { public = true; schema = MapSchema.PUBLIC }
        val p = phone(w)
        w.unpack(p, "f", a)
        p.add(a.copy(dem = false))
        p.tap("a")
        p.rest()
        assertEquals(emptyList(), w.requests.toList(), "the file has it all")
        val state = p.state().getValue("blocks")
        p.removeFile("f")
        p.rest()
        assertEquals(listOf<String?>("f"), p.state().getValue("files"))
        assertEquals(state, p.state().getValue("blocks"))
        p.assertMet("without the file's area")
        val q = Phone(p.at.also { p.store.close() }, w)
        q.rest()
        assertEquals(0, q.loop.standing("a")!!.missing)
        q.remove("a")
        q.rest()
        assertEquals(emptyList(), q.store.all().map { it.id })
        assertEquals(emptyList(), q.releases.open.map { it.name })
        assertEquals(emptyList(), w.requests.toList())
    }

    /** "Update from ...": the old source's blocks go with the new ones' commits, and one that does not come keeps it. */
    @Test
    fun aDatasetGivenUpIsReplacedBlockByBlock() {
        val w = World()
        val p = phone(w)
        w.fill(p, a)
        w.name = "t"
        p.loop.tap("a")
        p.rest()
        assertEquals(emptyList(), w.requests.toList(), "another source alone is no reason")
        w.failing += "12/660/1440.pbf"
        w.givenUp = setOf("s/osm", "s/dem")
        p.loop.tap("a")
        p.rest()
        val saved = p.store.all().filter { !it.staged }
        assertEquals(listOf("s/osm@v1" to keyOf("t/osm@v1/12/660/1440.pbf")), saved.filter { it.copyName.startsWith("s/") }.map { it.copyName to it.key })
        assertEquals(asked(a).walk().count(), saved.size)
    }

    /** T585: "Update from ..." of a file's area: once the area in its place is whole, the file's trunk goes too, and a tile that did not come keeps it. */
    @Test
    fun aFilesTrunkGoesOnceTheAreaInItsPlaceHasItsOwn() {
        for (fails in listOf(false, true)) {
            val w = World().apply { public = true; schema = MapSchema.PUBLIC }
            val p = phone(w)
            w.unpack(p, "f", a)
            w.updating = "f"
            val trunk = asked(a).walk().map { it.first }.first { it.isTrunk && it.layer == BlockLayer.MAP }
            if (fails) w.failing += "${trunk.z}/${trunk.x}/${trunk.y}.pbf"
            p.add(a)
            p.tap("a")
            p.rest()
            p.removeFile("f")
            p.rest()
            assertEquals(if (fails) listOf<String?>("f") else emptyList(), p.state().getValue("files"), "fails: $fails")
            assertEquals(if (fails) 1 else 0, p.releases.open.size)
            assertTrue(p.store.copies(trunk).isNotEmpty())
            if (!fails) p.assertMet("in the file's place")
        }
    }

    /** T585: two areas of one file, one of them updated, both ways round: neither a commit nor the end of the pass takes a block of the other. */
    @Test
    fun aFileThatTwoAreasShareStaysWithTheOther() {
        for ((gone, stays) in listOf("f" to "g", "g" to "f")) for (deeper in listOf(false, true)) {
            val said = "$gone goes, deeper: $deeper"
            val w = World()
            val p = phone(w)
            for (id in listOf("f", "g")) w.unpack(p, id, a)
            fun of(id: String) = p.store.all().filter { it.meta.owner == id }.map { it.id }.toSet()
            val before = of(stays)
            w.updating = gone
            // As deep as the file the other's copy will do, and only the end of the pass looks at the block; deeper, a commit does.
            val new = a.copy(id = "n", depth = if (deeper) 13 else 12)
            p.add(new)
            p.tap("n")
            p.rest()
            assertEquals(deeper, w.requests.any { "/osm" in it && "/13/" in it }, said)
            assertEquals(before, of(stays), said)
            assertEquals(emptySet(), p.store.all().filter { it.meta.owner == gone && !it.isTrunkFile }.map { it.id }.toSet(), said)
            p.removeFile(gone)
            p.rest()
            assertEquals(emptySet(), of(gone), said)
            assertEquals(before, of(stays), said)
            p.assertMet(said)
            w.updating = null
            p.remove("n")
            p.removeFile(stays)
            p.rest()
            assertEquals(emptyList(), p.store.all().map { it.id }, said)
        }
    }

    // ---- With its threads ----

    /** Three blocks at once and six tiles: a Remove in the middle leaves nothing of the area and all of the other. */
    @Test
    fun aRemoveBesideThreeOpenBlocks() {
        for (round in 0 until 25) {
            val w = World()
            val p = Phone(folder(), w, parallel = 3)
            w.fill(p, b)
            p.add(a)
            p.loop.tap("a")
            val at = 1 + round % 8
            val removed = java.util.concurrent.CountDownLatch(1)
            var remover: Thread? = null
            w.script = { n -> if (n == at) remover = thread { p.remove("a"); removed.countDown() } }
            p.rest()
            remover?.join()
            p.rest()
            assertEquals(listOf("b"), p.recs.map { it.id }, "round $round")
            assertEquals(asked(b).walk().map { it.first.toString() }.toSet(), p.store.all().map { it.key.toString() }.toSet(), "round $round")
            p.assertMet("round $round")
        }
    }

    private companion object {
        private fun bytesOf(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
        val PNG_HEAD = bytesOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val PNG_END = bytesOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82)
    }
}
