package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.areas.AreaCopies
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.AutoResume
import io.github.jasondorjeshort.dystopo.app.areas.CachedRows
import io.github.jasondorjeshort.dystopo.app.areas.ReleaseLog
import io.github.jasondorjeshort.dystopo.app.areas.WantedBlocks
import io.github.jasondorjeshort.dystopo.app.areas.freeBlocks
import io.github.jasondorjeshort.dystopo.app.areas.freeNamed
import io.github.jasondorjeshort.dystopo.app.areas.keptAsk
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.Unpacker
import io.github.jasondorjeshort.dystopo.app.blocks.ext
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.SchemaMarks
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockPlan
import io.github.jasondorjeshort.dystopo.areas.BlockRelease
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.CommitAct
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.pmtiles.ByteSink
import io.github.jasondorjeshort.dystopo.pmtiles.Compression
import io.github.jasondorjeshort.dystopo.pmtiles.PmtilesWriter
import io.github.jasondorjeshort.dystopo.pmtiles.TileIds
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T586: transfers into a phone that has areas of its own, over the real [PeerHost], [WantedBlocks], [BlockPlan], [AreaCopies] and removal. One rule is held in
 * all of them: what counts as held for an area can be read by that area, whoever brought it and whatever is removed since.
 */
class PeerBlocksHostTest {
    private val stores = ArrayList<BlockStore>()
    private val dirs = ArrayList<File>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    private val now = 1_800_000_000_000L
    private val home = "http://192.168.1.20:8765"
    private val other = "http://10.0.0.9:8765"

    private val v1 = "20261101_000000_pt"
    private val v2 = "20261201_000000_pt"
    private val v3 = "20261220_000000_pt"

    /** A box of z11 squares and parts of them, near Paradise on Rainier. */
    private fun box(x0: Double, x1: Double, depth: Int = 14) =
        AreaOfInterest(AreaShape.Box(WebMercator.xToLon(x0, 11), WebMercator.yToLat(720.8, 11), WebMercator.xToLon(x1, 11), WebMercator.yToLat(720.2, 11)), 8, depth)

    /** What the other phone sends, and this phone's own area over a part of it and the square beside it. */
    private val theirs = box(330.2, 330.8)
    private val mine = box(330.5, 331.5)

    private fun tile(key: BlockKey, i: Int, schema: MapSchema, seed: Int) = when (key.layer) {
        BlockLayer.ELEVATION -> sourceTile(key.layer, byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 0, 0, 0, 1, 0) +
            Random(i + key.x + seed).nextBytes(40) + byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae.toByte(), 0x42, 0x60, 0x82.toByte()), MapSchema.UNKNOWN)
        BlockLayer.MAP -> sourceTile(key.layer, VectorTile(listOf(Layer("water$i-$seed", emptyList()))).encode(), schema)
    }

    private fun content(server: String, key: BlockKey, depth: Int, version: String, schema: MapSchema, owner: String? = null, fetchedAt: Long = 1_791_000_000_000): BlockContent {
        val levels = BlockTiles.whole(key, depth)
        return BlockContent(
            key, BlockMeta.of("${OnlineFetcher.keyFor(server)}/${key.layer.route}", BlockVersion(version, PackPrecedence.versionMs(version)), BlockOrigin.SOURCE, owner, emptyMap()), fetchedAt,
            (0 until 85).filter { levels.has(it) }.associateWith { tile(key, it, schema, version.hashCode() + server.hashCode()) }, depth.takeIf { key.layer == BlockLayer.ELEVATION },
        )
    }

    private fun record(a: AreaOfInterest, source: String?, version: String?, name: String = "Mine") = Areas.Record(
        a.id, name, a, 5L, state = "done", source = source, blocksOnly = true, madeInBlocks = true,
        versions = if (source == null || version == null) emptyMap() else mapOf(OnlineFetcher.keyFor(source) to BlockLayer.entries.associate { OnlineFetcher.VERSION_OF.getValue(it.route) to version }),
    )

    private fun newStore() = File(Files.createTempDirectory("peer").toFile().also { dirs += it }, "blocks").let { BlockStore(it) }.also { stores += it }

    /** The phone that shares [area] as [server] gave it. */
    private inner class Sender(server: String, version: String, schema: MapSchema, val area: AreaOfInterest = theirs, val device: String = "bbbbbbbb") {
        val store = newStore()
        val r = record(area, server, version, "Paradise and Muir")
        val shelf = PeerShelf({ store }, { listOf(r) }, "salt $device")
        init { for ((k, depth) in Blocks.wanted(listOf(keptAsk(r)!!), Blocks.ELEVATION_TOP).walk()) store.commit(content(server, k, depth, version, schema)) }

        val token = shelf.token(area.id)

        fun answer(path: String): PeerReply {
            val q = path.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val p = path.substringBefore('?').removePrefix("/peer/areas/").split('/')
            val r = if (p[1] == "blocks") shelf.blocks(p[0])?.let { io.github.jasondorjeshort.dystopo.app.Response.json(it) } ?: return PeerReply(404, "", ByteArray(0))
            else shelf.block(p[0], p[2], p.drop(3).map { it.toIntOrNull() }, q)
            return PeerReply(r.status, r.contentType, r.body)
        }
    }

    /** The phone that receives, with [server] as its own map source at [version]. */
    private inner class Phone(val server: String? = home, var version: String = v2, val schema: MapSchema = MapSchema.PUBLIC) : PeerApp {
        val store = newStore()
        private val cache = TileCache(File(dirs.last(), "tiles"), 1L shl 26)
        val held = BothStores(store, LooseTiles(cache, { CachedRows() }) { object : SchemaMarks {
            override fun mark(tileKey: String, schema: MapSchema) = Unit
            override fun schemaOf(tileKey: String): MapSchema? = null
        } })
        val lock = Any()
        var all = emptyList<Areas.Record>()
        val wants = WantedBlocks { all }

        override fun records() = all
        override fun put(r: Areas.Record) { all = all.filter { it.id != r.id } + r }
        override fun update(id: String, change: (Areas.Record) -> Areas.Record) { all = all.map { if (it.id == id) change(it) else it } }
        var downloading: String? = null
        var replacing: String? = null
        override fun isDownloading(id: String) = id == downloading
        override fun isReplacing(id: String) = id == replacing

        /** Null: the source has not said its versions yet. */
        var said: Boolean = true
        override fun source() = server?.let { PeerApp.Source(it, OnlineFetcher.keyFor(it), if (said) BlockLayer.entries.associate { l -> OnlineFetcher.VERSION_OF.getValue(l.route) to version } else emptyMap()) }
        var counted: Long? = 0L
        override fun bytes(r: Areas.Record) = counted
        override var used = 0L
        override var budgetMb = 1024L
        override var free = 1L shl 40
        override fun wanted() = wants.now()
        /** T587: the blocks of an opened file's or a former pack's area by its id, as [MapFiles.blocksOf] has it; null: no such area. */
        var ofFile: (String) -> BlockSet? = { null }
        override fun blocksOfFile(id: String): BlockSet? = ofFile(id)
        override fun isGivenUp(copy: BlockCopy) = false

        fun host(device: String) = PeerHost(device, this, { now })

        fun plan() = wants.now().let { w ->
            BlockPlan(
                w.most, w.generation, now, { k -> store.copies(k).map { it.copy } }, { k -> server?.let { SourceOffer("${OnlineFetcher.keyFor(it)}/${k.layer.route}", BlockVersion(version, PackPrecedence.versionMs(version))) } },
                ownWanted = { id -> ofFile(id) ?: all.firstOrNull { it.id == id }?.let { Blocks.wanted(listOf(keptAsk(it)!!), Blocks.ELEVATION_TOP) } },
                asked = Blocks.wanted(all.mapNotNull(::keptAsk), Blocks.ELEVATION_TOP), builtMs = BlockClock.WRITTEN_MS,
            )
        }

        /** The area [a] downloaded as the loop does it: what is met is not fetched, what comes goes by the plan. How many blocks were fetched. */
        fun download(a: AreaOfInterest): Int {
            put(record(a, server, version))
            return fill(a)
        }

        /** What the loop still fetches of the area [a], which is on the list. */
        fun fill(a: AreaOfInterest): Int {
            var n = 0
            for ((k, depth) in Blocks.wanted(listOf(keptAsk(all.single { it.id == a.id })!!), Blocks.ELEVATION_TOP).walk()) {
                if (plan().met(k)) continue
                val c = content(server!!, k, depth, version, schema, fetchedAt = 1_796_500_000_000)
                val act = plan().commit(k, BlockCopy("arrived", c.meta.dataset, c.depth, c.rank, c.meta.version, c.fetchedAtMs)) as CommitAct.Commit
                store.commit(c, act.frees.map { it.id })
                n++
            }
            return n
        }

        val asked = ArrayList<String>()

        fun get(s: Sender): PeerIntake {
            asked.clear()
            val i = PeerIntake(store, { asked += it; s.answer(it) }, host(s.device), { now })
            val end = i.run(s.token)
            assertEquals(PeerIntake.Reason.DONE to true, end.reason to end.whole, "${end.why} ${i.lastBad}")
            return i
        }

        /** Remove, as the app does it. */
        fun remove(a: AreaOfInterest) {
            val before = all
            all = all.filter { it.id != a.id }
            freeBlocks(store, BlockRelease(wants.now().generation, wants.outgrown(before, all, a.id)), { plan() }, lock)
        }

        /** Of the area [a] the loop has nothing to fetch, and every tile of it can be read: by the pick's parts and by the copies' names. */
        fun wholeAndReadable(a: AreaOfInterest, what: String) {
            val r = all.single { it.id == a.id }
            val names = BlockLayer.entries.associate { l -> l.route to Areas.copiesOf(r, l.route, listOfNotNull(server?.let { "${OnlineFetcher.keyFor(it)}/${l.route}@$version" })) }
            val copies = AreaCopies(r, names, held, { AreaPins.cover(r.area) }, { emptyList() }, { null }, kept = true)
            val cover = AreaPins.cover(r.area)
            val lacking = ArrayList<String>()
            for ((k, depth) in Blocks.wanted(listOf(keptAsk(r)!!), Blocks.ELEVATION_TOP).walk()) {
                assertTrue(plan().met(k), "$what: the loop would fetch $k")
                val parts = HeldBlock.of(k, copies.partsOf(k)).parts
                BlockTiles.forEach(k, depth) { z, x, y ->
                    if (z < r.area.minZoom || cover[z]?.contains(x, y) != true) return@forEach
                    val i = BlockTiles.index(k, z, x, y)
                    if (parts.none { it.tiles.has(i) && held.read(it.copy.id, z, x, y, k.layer.ext) != null }) lacking += "$k $z/$x/$y by the pick"
                    if (names.getValue(k.layer.route).none { held.read(it, z, x, y, k.layer.ext) != null }) lacking += "$k $z/$x/$y by name"
                }
            }
            assertEquals(emptyList(), lacking.take(3), "$what: ${lacking.size} unreadable")
        }
    }

    // 1.
    @Test
    fun anAreaHereReadsTheBetterBlocksThatTookItsPlace() {
        for ((what, schema, version) in listOf(Triple("outdoors over public", MapSchema.OUTDOORS, v1), Triple("newer", MapSchema.PUBLIC, v3))) {
            val p = Phone()
            p.download(mine)
            p.wholeAndReadable(mine, "$what, before")
            val i = p.get(Sender(other, version, schema))
            assertTrue(i.written > 0)
            p.wholeAndReadable(mine, "$what, after")
            p.wholeAndReadable(theirs, "$what, the received one")
            p.remove(theirs)
            p.wholeAndReadable(mine, "$what, once the received one is gone")
        }
    }

    // 2.
    @Test
    fun anAreaDownloadedOverAReceivedOneOutlivesIt() {
        val p = Phone()
        p.get(Sender(other, v3, MapSchema.OUTDOORS))
        val n = p.download(mine)
        assertTrue(n > 0, "the square beside it")
        assertTrue(n < Blocks.wanted(listOf(keptAsk(record(mine, home, v2))!!), Blocks.ELEVATION_TOP).walk().count(), "what was here is not fetched")
        p.wholeAndReadable(mine, "both here")
        p.remove(theirs)
        p.wholeAndReadable(mine, "the received one gone")
    }

    // 3.
    @Test
    fun aNewerVersionOfTheSameSourceIsReadByAll() {
        val p = Phone()
        p.download(mine)
        p.get(Sender(home, v3, MapSchema.PUBLIC))
        p.wholeAndReadable(mine, "after")
        p.wholeAndReadable(theirs, "the received one")
        p.remove(theirs)
        p.wholeAndReadable(mine, "the received one gone")
    }

    @Test
    fun anOlderVersionOfTheSameSourceReplacesOnlyWhatIsLessDeep() {
        val p = Phone()
        p.download(mine)
        val before = p.store.all().associateBy { it.key }
        val i = p.get(Sender(home, v1, MapSchema.PUBLIC))
        val now = p.store.all().associateBy { it.key }
        val gone = before.filter { (k, h) -> now[k]?.id != h.id }.keys
        // At the area's edge its own went no deeper than elsewhere is asked: only for a deeper one, which it reads as well, does a newer block go.
        for (k in gone) assertTrue(now.getValue(k).copy.depth!! > before.getValue(k).copy.depth!!, "a newer block went for ${now[k]?.copy}")
        assertTrue(gone.size < before.size / 4, "${gone.size} of ${before.size}")
        assertTrue(i.held > 0)
        val here = before.filterKeys { it !in gone }.values.map { "/block/${it.key.layer.route}/${it.key.z}/${it.key.x}/${it.key.y}?" }
        assertEquals(1, p.asked.count { a -> here.any { it in a } }, "none is asked for but the one that brings the record: ${p.asked}")
        assertEquals(p.store.all().size, p.store.all().map { it.key }.toSet().size, "one copy of each")
        p.wholeAndReadable(mine, "after")
        p.wholeAndReadable(theirs, "the received one")
        p.remove(theirs)
        assertEquals(before.keys, p.store.all().map { it.key }.toSet())
        p.wholeAndReadable(mine, "the received one gone")
    }

    @Test
    fun twoReceivedAreasKeepEachOthersBlocks() {
        for ((what, first, second) in listOf(Triple("newer first", v3, v1), Triple("older first", v1, v3))) for (server in listOf(home, other)) {
            val p = Phone()
            p.get(Sender(server, first, MapSchema.OUTDOORS))
            val had = p.store.all().map { it.id }.toSet()
            p.get(Sender(server, second, MapSchema.OUTDOORS, mine))
            if (first == v3) assertTrue(p.store.all().map { it.id }.containsAll(had), "$what, $server: no older one takes a newer one's place")
            p.wholeAndReadable(theirs, "$what, $server: the first")
            p.wholeAndReadable(mine, "$what, $server: the second")
            p.remove(mine)
            p.wholeAndReadable(theirs, "$what, $server: the first alone")
            p.get(Sender(server, second, MapSchema.OUTDOORS, mine))
            p.remove(theirs)
            p.wholeAndReadable(mine, "$what, $server: the second alone")
        }
    }

    /** T619's rule for a finished area: its size is what it takes, whatever the other phone's list said. */
    @Test
    fun aFinishedAreasSizeIsWhatItTakes() {
        val r = record(theirs, home, v1).copy(state = "partial", error = PeerTransfers.NOT_FINISHED, estimateBytes = 500L)
        for (counted in listOf(400L, 600L)) PeerTransfers.finished(r, counted).let { assertEquals(listOf<Any?>("done", null, counted, counted), listOf(it.state, it.error, it.bytes, it.estimateBytes)) }
        assertEquals(500L, PeerTransfers.finished(r, null).estimateBytes)
    }

    // 6.
    /** A block of this phone's own source is the source's to renew, at whatever version it came; another's is kept, as nobody here can fetch it again. */
    @Test
    fun whatTheOwnSourceHasTooIsRenewedFromIt() {
        for ((server, renewed) in listOf(home to true, other to false)) for (said in listOf(true, false)) {
            val p = Phone(version = v2, schema = MapSchema.OUTDOORS)
            p.said = said
            p.get(Sender(server, v1, MapSchema.OUTDOORS))
            p.wholeAndReadable(theirs, "$server, said $said")
            val stale = p.plan().toRefresh().count()
            assertEquals(if (renewed) p.store.all().size else 0, stale, "$server, said $said")
        }
        // Also in the transfer itself while the source has not said its version.
        val p = Phone()
        p.said = false
        p.get(Sender(home, v1, MapSchema.PUBLIC))
        p.get(Sender(other, v3, MapSchema.OUTDOORS, device = "cccccccc"))
        assertEquals(p.store.all().size, p.store.all().map { it.key }.toSet().size, "the better took their place")
        val q = Phone()
        q.get(Sender(other, v1, MapSchema.PUBLIC))
        q.get(Sender(home, v3, MapSchema.OUTDOORS, device = "cccccccc"))
        assertTrue(q.store.all().groupBy { it.key }.values.all { it.size == 2 }, "what nobody can fetch again stays while its area is there")
    }

    // 7. The record a transfer makes, and what it is refused for.
    @Test
    fun theRecordOfAReceivedArea() {
        for ((server, version) in listOf(home to v1, other to v2, null to null)) {
            val p = Phone(server = server)
            var began: Areas.Record? = null
            val s = Sender(home, v1, MapSchema.PUBLIC)
            val list = PeerListing.parse(io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.encode(s.shelf.blocks(s.token)!!))
            val place = PeerHost("bbbbbbbb", p, { now }) { began = it }.begin(PeerRecord("Paradise and Muir", theirs), list)
            val r = p.all.single()
            assertEquals(r, began)
            assertEquals(listOf(theirs.id, theirs.id), listOf(r.id, place.id))
            assertEquals(listOf<Any?>("Paradise and Muir", "partial", server, PeerTransfers.NOT_FINISHED, AutoResume.STOP_FAILURES), listOf(r.name, r.state, r.source, r.error, r.autoResume?.stopped))
            assertTrue(r.blocksOnly && r.madeInBlocks && r.pinned)
            assertEquals(list.items.sumOf { it.bytes }, r.estimateBytes)
            assertEquals(0L, r.bytes)
            // The version most blocks have, where they are the own source's; no other phone's name is written down, as nothing is read by it.
            assertEquals(if (server == null) emptyMap() else mapOf(OnlineFetcher.keyFor(server) to BlockLayer.entries.associate { OnlineFetcher.VERSION_OF.getValue(it.route) to version }), r.versions)
        }
    }

    @Test
    fun aTransferIntoAnAreaThatIsHereKeepsItsRecord() {
        val p = Phone()
        p.put(record(theirs, home, v2, "My own name").copy(bytes = 5, pinned = false))
        p.get(Sender(other, v3, MapSchema.OUTDOORS))
        val r = p.all.single()
        assertEquals(listOf<Any?>("My own name", "done", home, 5L, true), listOf(r.name, r.state, r.source, r.bytes, r.pinned))
        assertEquals(record(theirs, home, v2).versions, r.versions)
        p.wholeAndReadable(theirs, "after")
    }

    @Test
    fun whatATransferIsRefusedFor() {
        val s = Sender(home, v1, MapSchema.PUBLIC)
        val size = PeerListing.parse(io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.encode(s.shelf.blocks(s.token)!!)).items.sumOf { it.bytes }
        val here = record(theirs, home, v2)
        fun refused(what: String, why: String, old: Areas.Record? = null, change: Phone.() -> Unit = {}) {
            val p = Phone()
            old?.let(p::put)
            p.change()
            val i = PeerIntake(p.store, { s.answer(it) }, p.host("bbbbbbbb"), { now })
            val end = i.run(s.token)
            assertEquals(PeerIntake.Reason.REFUSED, end.reason, what)
            assertTrue(end.why!!.contains(why), "$what: ${end.why}")
            assertEquals(listOfNotNull(old), p.all, "$what: the list is as it was")
            assertEquals(0, p.store.all().size, what)
        }
        refused("over the budget", "Raise the budget in Settings › Storage") { used = 1024L shl 20 }
        refused("over the budget with its own size known", "offline budget is in use", here) { used = 1024L shl 20; counted = size - 1 }
        refused("no room", "free.") { free = 1L shl 20 }
        refused("more detail on its way", "is downloading this area itself now", here.copy(raise = Areas.Record.Raise(8, 13, null, deferred = true)))
        refused("being downloaded", "is downloading this area itself now", here) { downloading = theirs.id }
        refused("an entry of a newer app", NeedsNewerApp.USER_SENTENCE, here.copy(opaque = Areas.Record.Opaque(emptyMap(), "newer")))
        refused("a map file's", "in its map file", here.copy(pack = "rainier"))
        refused("replacing a file", PeerTransfers.REPLACING, here) { replacing = theirs.id }
        // What fits because it is here already.
        val p = Phone()
        p.put(here)
        p.used = 1024L shl 20
        p.counted = size
        p.get(s)
        assertFailsWith<PeerRefused> { PeerHost("b", Phone(), { now }).begin(PeerRecord("Roads", AreaOfInterest(theirs.shape, 7, 7)), PeerListing(emptyList(), emptyList())) }
    }

    @Test
    fun aRemoveFreesWhatArrived() {
        for (server in listOf(home, other, null)) {
            val p = Phone(server = server)
            p.get(Sender(home, v1, MapSchema.OUTDOORS))
            assertTrue(p.store.all().isNotEmpty())
            p.remove(theirs)
            assertEquals(emptyList(), p.store.all().map { "${it.key}" }, "$server")
        }
        // A cut one too, and beside another area only what that one asks for stays.
        val p = Phone()
        p.download(mine)
        val s = Sender(other, v3, MapSchema.OUTDOORS)
        var n = 0
        assertEquals(PeerIntake.Reason.CANCELLED, PeerIntake(p.store, { n++; s.answer(it) }, p.host("bbbbbbbb"), { now }, cancelled = { n > 12 }).run(s.token).reason)
        assertTrue(p.all.any { it.id == theirs.id && it.state == "partial" })
        p.remove(theirs)
        p.wholeAndReadable(mine, "after a cut one")
        val asked = Blocks.wanted(listOf(keptAsk(p.all.single())!!), Blocks.ELEVATION_TOP)
        assertEquals(emptyList(), p.store.all().filter { asked.depth(it.key) == null }.map { "${it.key}" })
    }

    /** An opened file's block counts for the loop as any other's, so an area over it reads it, also while the file itself is off. */
    @Test
    fun anAreaReadsAnOpenedFilesBlocks() {
        val p = Phone()
        p.download(mine)
        val k = Blocks.wanted(listOf(keptAsk(p.all.single())!!)).walk().first { !it.first.isTrunk && it.first.layer == BlockLayer.MAP }.first
        val was = p.store.copies(k).single()
        val c = p.store.content(was)!!
        p.store.commit(BlockContent(k, BlockMeta.of("f00d", BlockVersion(null, 1_700_000_000_000), BlockOrigin.FILE, "file", emptyMap()), 1_701_000_000_000, c.tiles))
        val names = mapOf("osm" to Areas.copiesOf(p.all.single(), "osm", emptyList()), "dem" to emptyList())
        fun parts() = AreaCopies(p.all.single(), names, p.held, { AreaPins.cover(mine) }, { emptyList() }, { null }, kept = true).partsOf(k).map { it.copy.id }
        assertEquals(listOf(was.copyName), parts(), "where the area has its own, the file is left to its own map")
        p.store.delete(was.id)
        assertEquals(listOf("f00d"), parts())
        p.wholeAndReadable(mine, "with the file's")
    }

    /** A map file (PMTiles) of [layer] with every tile that a block over [a] has, but those from z13 on of its first square, and [seed] in each. */
    private fun mapFile(layer: BlockLayer, a: AreaOfInterest, seed: Int): File {
        fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()
        val map = layer == BlockLayer.MAP
        val w = PmtilesWriter(if (map) TileType.MVT else TileType.PNG, if (map) Compression.GZIP else Compression.NONE, Compression.GZIP, ::gzip)
        val units = Blocks.wanted(listOf(keptAsk(record(a, home, v1))!!), Blocks.ELEVATION_TOP).walk().filter { it.first.layer == layer }.toList()
        val short = units.first { !it.first.isTrunk }.first
        for ((k, depth) in units) BlockTiles.forEach(k, depth) { z, x, y ->
            if (k != short || z < 13) w.addTile(TileIds.fromZxy(z, x, y), tile(k, BlockTiles.index(k, z, x, y), MapSchema.OUTDOORS, seed).bytes!!.let { if (map && it[0] != 0x1f.toByte()) gzip(it) else it })
        }
        val dir = Files.createTempDirectory("file").toFile().also { dirs += it }
        return File(dir, "paradise-${layer.route}.pmtiles").also { f ->
            f.outputStream().use { out -> w.finish(ByteSink { out.write(it) }, """{"name":"Paradise","dystopo:profile":"outdoors"}""") }
            f.setLastModified(1_700_000_000_000)
        }
    }

    /** T587: a former pack's area and one from another phone over the same ground, whichever came first: each reads all of its own, and a Remove of the one takes nothing of the other. */
    @Test
    fun aFilesAreaAndAReceivedOneLeaveEachOtherAlone() {
        val made = BlockLayer.entries.map { mapFile(it, theirs, 587) }
        for (server in listOf(home, other, null)) for (version in listOf(v1, v3)) for (fileFirst in listOf(true, false)) {
            val what = "$server, $version, ${if (fileFirst) "the file" else "the other phone"} first"
            val p = Phone(server = server)
            val u = Unpacker(p.store)
            val sets = HashMap<BlockLayer, String>()
            fun blocks() = BlockSet.EMPTY.let { sets.entries.fold(it) { all, (l, d) -> all.plus(u.wanted(l, d, "file")) } }
            var here = false
            p.ofFile = { id -> if (here && id == "file") blocks() else null }
            val s = Sender(home, version, MapSchema.OUTDOORS)
            fun file() {
                here = true
                for ((l, f) in BlockLayer.entries.zip(made)) u.unpack(f, "file").let { assertTrue(it.account.complete, "$what: ${it.account.missing}"); sets[l] = it.meta.dataset }
            }
            fun fileIsWhole(where: String) = made.forEach { f -> u.account(f, "file").let { assertTrue(it.complete, "$what, $where: ${it.missing} ${it.named}") } }
            if (fileFirst) { file(); p.get(s) } else { p.get(s); file() }
            fileIsWhole("both")
            p.fill(theirs)
            fileIsWhole("both, the loop done")
            p.wholeAndReadable(theirs, "$what, both")

            p.remove(theirs)
            fileIsWhole("the received one removed")
            assertEquals(setOf(BlockOrigin.FILE), p.store.all().map { it.meta.origin }.toSet(), "$what: nothing but the file's stays")

            p.get(s)
            p.fill(theirs)
            val gone = blocks()
            here = false
            fun carried() = freeNamed(p.store, ReleaseLog.Entry("file", "file", 0L, 0L, "file", gone, "file"), { p.plan() }, p.lock)
            carried() // what the received area reads of it stays, and keeps the entry open
            if (server != null) p.fill(theirs)
            p.wholeAndReadable(theirs, "$what, the file removed")

            p.remove(theirs)
            assertTrue(carried(), "$what: with nobody left the file's own go")
            assertEquals(emptyList(), p.store.all().map { it.id }, "$what: nothing stays for nobody")
        }
    }

    @Test
    fun nothingIsCalledAsTheNameForAll() {
        assertTrue(BothStores.isAny(BothStores.any("osm")))
        for (s in listOf("http://+any", "http://any", "+any/osm")) assertFalse(BothStores.isAny("${OnlineFetcher.keyFor(s)}/osm"), s)
        assertNull(Phone().held.read(BothStores.any("osm"), 11, 330, 720, "pbf"))
    }
}
