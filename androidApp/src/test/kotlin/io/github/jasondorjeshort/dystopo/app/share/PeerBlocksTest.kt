package io.github.jasondorjeshort.dystopo.app.share

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.keptAsk
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockFile
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockOrigin
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.mvt.Layer
import io.github.jasondorjeshort.dystopo.mvt.VectorTile
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.ZoneOffset
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T586: an area from one phone's blocks to another's, cut and lied to. Mount Rainier, public. */
class PeerBlocksTest {
    private val stores = ArrayList<BlockStore>()
    private val dirs = ArrayList<File>()

    @AfterTest
    fun cleanup() {
        stores.forEach { it.close() }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun store() = BlockStore(File(Files.createTempDirectory("peer").toFile().also { dirs += it }, "blocks")).also { stores += it }

    private val now = 1_800_000_000_000L
    private val server = "http://192.168.1.20:8765"
    private val area = AreaOfInterest(AreaShape.Box(WebMercator.xToLon(330.2, 11), WebMercator.yToLat(720.8, 11), WebMercator.xToLon(330.8, 11), WebMercator.yToLat(720.2, 11)), 8, 14)
    private fun record(a: AreaOfInterest = area, name: String = "Paradise and Muir", state: String = "done") =
        Areas.Record(id = a.id, name = name, area = a, createdAt = 1, state = state, source = server)

    private fun png(seed: Int, size: Int = 40): ByteArray = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 0, 0, 0, 1, 0) +
        Random(seed).nextBytes(size) + byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae.toByte(), 0x42, 0x60, 0x82.toByte())

    private fun pbf(name: String) = VectorTile(listOf(Layer(name, emptyList()))).encode()
    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun tile(key: BlockKey, i: Int, big: Boolean): BlockTile = when (key.layer) {
        BlockLayer.ELEVATION -> sourceTile(key.layer, png(i + key.x, if (big) 3_000_000 else 40), MapSchema.UNKNOWN)
        BlockLayer.MAP -> sourceTile(key.layer, gzip(pbf("water$i")), MapSchema.OUTDOORS)
    }

    private fun content(key: BlockKey, depth: Int, dataset: String = "$server/${key.layer.route}", version: BlockVersion = BlockVersion("v1", 1_790_000_000_000), big: Boolean = false, fetchedAt: Long = 1_791_000_000_000): BlockContent {
        val levels = BlockTiles.whole(key, depth)
        val tiles = (0 until 85).filter { levels.has(it) }.associateWith { tile(key, it, big && it == 0) }
        val meta = BlockMeta.of(dataset, version, BlockOrigin.SOURCE, "trip-7", mapOf("credits" to "OpenStreetMap", "profile" to "outdoors 9"))
        return BlockContent(key, meta, fetchedAt, tiles, depth.takeIf { key.layer == BlockLayer.ELEVATION })
    }

    /** One phone that shares: [had] keeps what of the area it has. */
    private fun shelf(r: Areas.Record = record(), s: BlockStore = store(), had: (BlockKey) -> Boolean = { true }): PeerShelf {
        val ask = keptAsk(r)!!
        val big = Blocks.wanted(listOf(ask)).walk().first { it.first.layer == BlockLayer.ELEVATION && !it.first.isTrunk }.first
        for ((k, depth) in Blocks.wanted(listOf(ask), Blocks.ELEVATION_TOP).walk()) if (had(k)) s.commit(content(k, depth, big = k == big), emptyList()) { true }
        return PeerShelf({ s }, { listOf(r) }, "salt")
    }

    /** What the sealed link does with a path, over [shelf]. */
    private fun answer(shelf: PeerShelf, path: String): PeerReply {
        val q = path.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val p = path.substringBefore('?').removePrefix("/peer/areas/").split('/')
        val r = if (p[1] == "blocks") shelf.blocks(p[0])?.let { io.github.jasondorjeshort.dystopo.app.Response.json(it) } ?: return PeerReply(404, "", ByteArray(0))
        else shelf.block(p[0], p[2], p.drop(3).map { it.toIntOrNull() }, q)
        return PeerReply(r.status, r.contentType, r.body)
    }

    /** The phone that asks. */
    private inner class Phone(val store: BlockStore = store(), val key: String? = "other", val version: String = "v2") : PeerIntake.Host {
        var record: Areas.Record? = null
        var refuse: String? = null

        /** Opened files' areas, and those of them that an area of the source takes the place of. */
        var files = emptySet<String>()
        var updating = emptySet<String>()
        var ticks = 0L
        var cancelled = false
        var path: (String) -> Unit = {}
        val waits = ArrayList<Long>()

        override fun begin(record: PeerRecord, listing: PeerListing): PeerIntake.Place {
            refuse?.let { throw PeerRefused(it) }
            this.record = record(record.area, record.name, "partial")
            return PeerIntake.Place(record.area.id, record.area, PeerNames("bbbbbbbb", key))
        }

        override fun lists() = (record?.let { listOf(AreaAsk.of(it.area)) } ?: emptyList()).let { a ->
            PeerIntake.Lists(Blocks.wanted(a, Blocks.ELEVATION_TOP), 1, { it.owner in updating }) { id -> if (id in files) BlockSet.EMPTY else if (id == record?.id) Blocks.wanted(a, Blocks.ELEVATION_TOP) else null }
        }

        override fun offer(layer: BlockLayer) = key?.let { SourceOffer("$it/${layer.route}", BlockVersion(version)) }

        fun intake(get: (String) -> PeerReply) = PeerIntake(store, { path(it); get(it) }, this, { now }, { ticks }, { ticks += it; waits += it }, { cancelled })
        fun ask() = Blocks.wanted(listOf(AreaAsk.of(record!!.area)))
    }

    @Test
    fun anAreaArrivesWholeUnderTheNameOfTheOtherPhone() {
        val a = store()
        val shelf = shelf(s = a)
        val b = Phone()
        val i = b.intake { answer(shelf, it) }
        val end = i.run(shelf.token(area.id))
        assertEquals(PeerIntake.Reason.DONE, end.reason, "${end.why} ${i.lastBad}")
        assertTrue(end.whole)
        assertEquals(0, i.bad)
        assertEquals(i.blocks, i.written)
        assertEquals("Paradise and Muir", b.record!!.name)
        assertEquals(area.id, b.record!!.id)
        for ((k, depth) in b.ask().walk()) {
            val held = b.store.copies(k).single()
            assertTrue(held.copy.completeTo(depth), "$k")
            assertEquals(BlockOrigin.PEER, held.meta.origin)
            assertEquals("${PeerNames("bbbbbbbb", "other").phoneKey}/${k.layer.route}", held.copyName)
            assertEquals("OpenStreetMap", held.meta.record["credits"])
            if (!k.isTrunk) assertContentEquals(a.content(a.copies(k).single())!!.tiles.getValue(0).bytes, b.store.content(held)!!.tiles.getValue(0).bytes)
        }
    }

    @Test
    fun theListSaysNeitherNameNorPlaceAndTheRecordComesOnlyWithTiles() {
        val shelf = shelf()
        val token = shelf.token(area.id)
        val row = shelf.rows().single()
        assertEquals(setOf("id", "bytes", "blocks", "detail", "dataMs", "whole"), row.keys)
        assertEquals(true, row["whole"])
        assertEquals(1_790_000_000_000, row["dataMs"])
        assertFalse(area.id in MiniJson.encode(row), "the id is a hash of the shape")
        val list = MiniJson.encode(shelf.blocks(token)!!)
        for (secret in listOf("Paradise", area.id, server, "192.168", "trip-7", "profile")) assertFalse(secret in list, secret)
        val l = PeerListing.parse(list)
        val first = l.items.first()
        val path = "/peer/areas/$token/block/${first.key.layer.route}/${first.key.z}/${first.key.x}/${first.key.y}"
        val plain = answer(shelf, "$path?tag=${first.tag}")
        assertNull(plain.number("record"))
        val open = BlockFile.open({ at, n -> plain.body.copyOfRange(at.toInt(), at.toInt() + n) }, plain.body.size.toLong())
        assertNull(open.meta.owner, "whose it was stays here")
        assertEquals("phone", open.meta.dataset)
        assertEquals(mapOf("credits" to "OpenStreetMap"), open.meta.record)
        val with = answer(shelf, "$path?tag=${first.tag}&record=1")
        val n = with.number("record")!!.toInt()
        assertTrue(with.body.size > n, "tiles come with it")
        assertEquals(setOf("name", "area"), MiniJson.parseObject(with.body.copyOfRange(0, n).decodeToString()).keys)
        assertNull(answer(shelf, "$path?tag=${first.tag}&record=1&from=5").number("record"))
        assertEquals(409, answer(shelf, "$path?tag=0000000000000000").status)
        assertEquals(404, answer(shelf, "/peer/areas/${area.id}/blocks").status, "the area's own id opens nothing")
        assertEquals(404, answer(shelf, "/peer/areas/$token/block/osm/11/0/0?tag=${first.tag}").status, "a block beside the area")
    }

    @Test
    fun onlyFinishedMapAreasAreShared() {
        val s = store()
        for (r in listOf(record(state = "partial"), record().copy(pack = "rainier"))) assertEquals(emptyList(), PeerShelf({ s }, { listOf(r) }).rows())
        assertEquals(emptyList(), PeerShelf({ s }, { listOf(record()) }).rows(), "nothing of it is here")
        val some = shelf(had = { it.layer == BlockLayer.MAP })
        assertEquals(false, some.rows().single()["whole"])
        val end = Phone().let { b -> b.intake { answer(some, it) }.run(some.token(area.id)) }
        assertEquals(PeerIntake.Reason.DONE to false, end.reason to end.whole)
    }

    @Test
    fun aCutTransferGoesOnAtTheByteItHadReached() {
        val shelf = shelf()
        val b = Phone()
        val froms = ArrayList<String>()
        var fail = 0
        val i = b.intake { p ->
            froms += p
            if ("from=${PeerBlocks.CHUNK}&" in p && fail++ < 3) throw IOException("cut")
            answer(shelf, p)
        }
        val end = i.run(shelf.token(area.id))
        assertEquals(PeerIntake.Reason.DONE to true, end.reason to end.whole)
        assertEquals(17_000L, b.ticks, "2, 5 and 10 s")
        assertEquals(1, i.cuts)
        val big = froms.filter { "from=${PeerBlocks.CHUNK}&" in it }
        assertEquals(4, big.size, "the first piece was not asked for again")
        assertEquals(1, big.toSet().size)
        assertEquals(1, froms.count { "record=1" in it })
    }

    @Test
    fun aTransferThatStoppedFetchesOnlyTheRestLater() {
        val shelf = shelf()
        val b = Phone()
        var n = 0
        val i = b.intake { p -> if (++n > 6) throw IOException("gone"); answer(shelf, p) }
        assertEquals(PeerIntake.Reason.CUT, i.run(shelf.token(area.id)).reason)
        assertTrue(b.ticks in 60_000..PeerIntake.PATIENCE_MS, "it waited about two minutes: ${b.ticks}")
        val had = b.store.all().size
        assertTrue(had in 1..6)
        assertTrue(i.doneBytes < i.totalBytes)
        val again = b.intake { answer(shelf, it) }
        val end = again.run(shelf.token(area.id))
        assertEquals(PeerIntake.Reason.DONE to true, end.reason to end.whole)
        assertEquals(had, again.held)
        val third = b.intake { answer(shelf, it) }
        third.run(shelf.token(area.id))
        assertTrue(third.written == 0 && third.received < 100_000)
        assertEquals(b.store.all().size, b.store.all().map { it.key }.toSet().size, "one copy of each")
    }

    @Test
    fun stopRemoveAndANewCodeEndIt() {
        val shelf = shelf()
        val stopped = Phone()
        assertEquals(PeerIntake.Reason.CANCELLED, stopped.intake { p -> answer(shelf, p).also { if (stopped.store.all().size == 2) stopped.cancelled = true } }.run(shelf.token(area.id)).reason)
        val removed = Phone()
        assertEquals(PeerIntake.Reason.GONE, removed.intake { p -> answer(shelf, p).also { if (removed.store.all().size == 2) removed.record = null } }.run(shelf.token(area.id)).reason)
        assertTrue(removed.store.all().size <= 2)
        val code = Phone()
        assertEquals(PeerIntake.Reason.CODE, code.intake { throw ShareClient.WrongCodeException("no") }.run(shelf.token(area.id)).reason)
        assertEquals(0L, code.ticks, "a wrong code is not tried again")
        val full = Phone().apply { refuse = "too much" }
        val end = full.intake { answer(shelf, it) }.run(shelf.token(area.id))
        assertEquals("too much", end.why)
        assertEquals(0, full.store.all().size)
    }

    /** [change] is what the other phone sends instead of a block's file. */
    private fun lied(change: (BlockKey, ByteArray) -> ByteArray): Pair<PeerIntake, Phone> {
        val shelf = shelf()
        val b = Phone()
        val i = b.intake { p ->
            val r = answer(shelf, p.replace("len=${PeerBlocks.CHUNK}", "len=4000000"))
            if ("/block/" !in p) return@intake r
            val n = r.number("record")?.toInt() ?: 0
            val (z, x, y) = p.substringBefore('?').split('/').takeLast(3).map { it.toInt() }
            val file = change(BlockKey(if ("/osm/" in p) BlockLayer.MAP else BlockLayer.ELEVATION, z, x, y), r.body.copyOfRange(n, r.body.size))
            PeerReply(206, "application/octet-stream; first=0; total=${file.size}" + if (n > 0) "; record=$n" else "", r.body.copyOfRange(0, n) + file)
        }
        assertFalse(i.run(shelf.token(area.id)).whole)
        return i to b
    }

    @Test
    fun aBlockThatIsNotWhatItSaysIsNotKept() {
        fun none(what: String, change: (BlockKey, ByteArray) -> ByteArray) {
            val (i, b) = lied(change)
            assertEquals(0, b.store.all().size, "$what: ${i.lastBad}")
            assertEquals(i.blocks, i.bad, what)
        }
        none("a flipped byte") { _, f -> f.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() } }
        none("cut short") { _, f -> f.copyOf(f.size - 3) }
        none("noise") { k, f -> Random(k.x).nextBytes(f.size) }
        none("the place next to it") { k, _ -> BlockFile.encode(content(BlockKey(k.layer, k.z, k.x + 1, k.y), k.holds.coerceAtMost(14))) }
        none("not map tiles") { k, _ ->
            val c = content(k, minOf(k.holds, 14))
            BlockFile.encode(BlockContent(k, c.meta, 0, c.tiles.mapValues { BlockTile("<html>".toByteArray(), it.value.schema, false, it.value.type, it.value.compression, null) }, 1))
        }
        // One level where three are asked for: kept neither.
        val (i, b) = lied { k, f -> if (k.isTrunk) f else BlockFile.encode(content(k, k.z)) }
        assertTrue(b.store.all().all { it.key.isTrunk })
        assertTrue(i.bad > 0)
    }

    @Test
    fun aTileThatUnpacksWithoutEndIsRefused() {
        assertFalse(PeerBlocks.usable(BlockLayer.MAP, gzip(ByteArray(BlockFile.MAX_TILE + 1))))
        assertFalse(PeerBlocks.usable(BlockLayer.MAP, gzip(gzip(pbf("water")))))
        assertTrue(PeerBlocks.usable(BlockLayer.MAP, gzip(pbf("water"))))
        assertTrue(PeerBlocks.usable(BlockLayer.ELEVATION, png(1)))
        assertFalse(PeerBlocks.usable(BlockLayer.ELEVATION, png(1).also { it[16] = 1 }), "a picture 16 million wide")
    }

    /** One tile of 15 MB unpacked is a small file; its index may name it for every place of the block. */
    @Test
    fun aBlockWhoseTilesUnpackToFarTooMuchTogetherIsRefused() {
        val large = gzip(VectorTile(listOf(Layer("w".repeat(15 shl 20), emptyList()))).encode())
        assertTrue(large.size < 100_000 && PeerBlocks.usable(BlockLayer.MAP, large))
        val (i, b) = lied { k, f ->
            if (k.layer != BlockLayer.MAP || k.isTrunk) f
            else content(k, 14).let { c -> BlockFile.encode(BlockContent(k, c.meta, 0, c.tiles.mapValues { sourceTile(k.layer, large, MapSchema.OUTDOORS) })) }.also { assertTrue(it.size < 200_000) }
        }
        assertEquals("tiles that unpack to more than any map's", i.lastBad?.substringAfter(": "))
        assertEquals(0, b.store.all().count { it.key.layer == BlockLayer.MAP && !it.key.isTrunk })
    }

    /** By the list the budget and the free space are asked: a phone that says a byte a block and sends megabytes gets nowhere. */
    @Test
    fun aBlockFarLargerThanTheListSaysIsRefused() {
        val shelf = shelf()
        val b = Phone()
        val i = b.intake { p ->
            val r = answer(shelf, p)
            if (!p.endsWith("/blocks?blocks=1")) return@intake r
            val m = MiniJson.parseObject(r.body.decodeToString())
            PeerReply(200, "application/json", MiniJson.encode(m + ("items" to (m["items"] as List<*>).map { l -> (l as List<*>).mapIndexed { n, v -> if (n == 6) 1L else v } })).toByteArray())
        }
        assertFalse(i.run(shelf.token(area.id)).whole)
        assertEquals(1, i.bad, "the one of 3 MB")
        assertTrue("bytes, not 1" in i.lastBad!!, i.lastBad)
        assertTrue(i.received <= PeerBlocks.CHUNK, "the rest of it was not asked for")
    }

    /** A first block that says it is of another place brings the record and is not kept: nothing lies over ground that was not offered. */
    @Test
    fun aBlockBesideTheAreaIsNotKept() {
        val shelf = shelf()
        val away = BlockKey(BlockLayer.MAP, 8, 5, 5)
        val b = Phone()
        val i = b.intake { p ->
            if (p.endsWith("/blocks?blocks=1")) {
                val l = PeerListing.parse(answer(shelf, p).body.decodeToString())
                val s = l.sources.first { it.layer == BlockLayer.MAP }
                return@intake PeerReply(200, "", MiniJson.encode(PeerListing(l.sources, listOf(PeerListing.Item(s, away, 8, 2, 100, 5, "0123456789abcdef")) + l.items).json()).toByteArray())
            }
            if ("/osm/8/5/5?" !in p) return@intake answer(shelf, p)
            val json = PeerRecord("Paradise", area).json().toByteArray()
            val file = BlockFile.encode(content(away, 8))
            PeerReply(206, "x; first=0; total=${file.size}; record=${json.size}", json + file)
        }
        val end = i.run(shelf.token(area.id))
        assertEquals(PeerIntake.Reason.DONE to true, end.reason to end.whole, "${end.why} ${i.lastBad}")
        assertEquals(emptyList(), b.store.copies(away))
        assertEquals(i.blocks, i.written)
        assertEquals(i.blocks, i.blocksDone)
        assertEquals(i.totalBytes, i.doneBytes)
    }

    /** An offer that nothing can come of leaves nothing: no record that the loop would try to fill at every start, no block. */
    @Test
    fun aBadOfferLeavesNoRecord() {
        val shelf = shelf()
        fun offered(what: String, shape: AreaOfInterest = area, change: (String, PeerReply) -> PeerReply = { _, r -> r }) {
            val b = Phone()
            val end = b.intake { p ->
                val r = answer(shelf, p)
                val n = r.number("record")?.toInt()
                val json = PeerRecord("Everywhere", shape).json().toByteArray()
                change(p, if (n == null) r else PeerReply(r.status, r.contentType.replace("record=$n", "record=${json.size}"), json + r.body.copyOfRange(n, r.body.size)))
            }.run(shelf.token(area.id))
            assertEquals(PeerIntake.Reason.REFUSED to PeerIntake.UNUSABLE, end.reason to end.why, what)
            assertNull(b.record, what)
            assertEquals(0, b.store.all().size, what)
        }
        offered("half the world", AreaOfInterest(AreaShape.Box(-170.0, -80.0, 0.0, 80.0), 8, 14))
        // Some 4,000 squares of zoom 8: a million blocks.
        offered("millions of blocks", AreaOfInterest(AreaShape.Box(-130.0, 10.0, -60.0, 60.0), 8, 14))
        offered("another place than its blocks", AreaOfInterest(AreaShape.Box(6.8, 45.8, 6.9, 45.9), 8, 14))
        offered("an endless list") { p, r -> if ("/block/" in p) r else PeerReply(200, "", ByteArray(PeerBlocks.MAX_LIST + 1)) }
        offered("no block that can be read") { p, r -> if ("/block/" !in p) r else r.also { val n = r.number("record")!!.toInt(); r.body.fill(7, n) } }
        offered("a list that does not fit in memory") { p, r -> if ("/block/" in p) r else throw OutOfMemoryError("made up") }
    }

    @Test
    fun aListNoPhoneWouldSendIsRefused() {
        fun list(items: String, sources: String = """[{"layer":"osm","source":"0123456789abcdef","version":"v1","dataMs":5,"credits":{}}]""") = """{"blocks":1,"sources":$sources,"items":[$items]}"""
        val good = """[0,11,330,720,14,5,100,5,"0123456789abcdef"]"""
        assertEquals(1, PeerListing.parse(list(good)).items.size)
        for (bad in listOf(
            list("$good,$good"), list(good.replace("[0,", "[1,")), list(good.replace("330", "3300")), list(good.replace("330", "-1")), list(good.replace(",14,", ",16,")), list(good.replace(",100,", ",-1,")), list(good.replace(",100,", ",0,")),
            list(good.replace(",100,", ",99999999999,")), list(good.replace("0123456789abcdef", "../../x")), list(good.replace("[0,11,", "[0,12,")), list("[]"), list("7"), "{}", "[]", "x",
            list(good, """[{"layer":"osm","source":"0123456789abcdef","version":"../x"}]"""), list(good, """[{"layer":"../osm","source":"0123456789abcdef"}]"""), list(good, """[{"layer":"osm","source":"http://x"}]"""),
            list(good).replace("\"blocks\":1", "\"blocks\":2"),
        )) assertFailsWith<IllegalArgumentException>(bad) { PeerListing.parse(bad) }
        for (reply in listOf("{}", list(good.replace("330", "3300")))) {
            val b = Phone()
            val end = b.intake { PeerReply(200, "application/json", reply.toByteArray()) }.run("0123456789abcdef")
            assertEquals(PeerIntake.Reason.REFUSED to PeerIntake.UNUSABLE, end.reason to end.why)
        }
        // The record: what it is called loses its control characters and its length, what it covers has bounds.
        val r = PeerRecord.parse(MiniJson.encode(mapOf("name" to "A\u0000\nb" + "c".repeat(500), "area" to area.json())))
        assertEquals("Ab" + "c".repeat(118), r.name)
        assertEquals(area.id, r.area.id)
        assertFailsWith<IllegalArgumentException> { PeerRecord.parse("""{"name":"x"}""") }
    }

    @Test
    fun blocksOfTheSameSourceKeepItsName() {
        val shelf = shelf()
        val b = Phone(key = server)
        val end = b.intake { answer(shelf, it) }.run(shelf.token(area.id))
        assertTrue(end.whole)
        val names = b.store.all().map { it.copyName }.toSet()
        assertEquals(setOf("$server/osm@v1", "$server/dem@v1"), names, "found by the hash, never by a name that was sent")
        assertNotNull(end.place)
        val clock = BlockClock(now, BlockClock.WRITTEN_MS)
        val s = PeerListing.Source(BlockLayer.MAP, PeerBlocks.sourceHash("$server/osm"), "v3", now + 90L * 86_400_000, emptyMap())
        val meta = end.place!!.names.metaOf(s, "a", clock)
        assertEquals("${end.place!!.names.phoneKey}/osm", meta.dataset, "a version no source announced yet")
        assertNull(meta.version.dataMs, "a date to come counts for nothing")
    }

    @Test
    fun aNewerCopyHereIsKept() {
        val b = Phone(key = "other")
        val key = Blocks.wanted(listOf(AreaAsk.of(area))).walk().first { it.first.layer == BlockLayer.MAP && !it.first.isTrunk }
        b.store.commit(content(key.first, key.second, "other/osm", BlockVersion("v2", 1_794_000_000_000)), emptyList()) { true }
        val shelf = shelf()
        var asked = false
        b.intake { p -> if ("/osm/${key.first.z}/${key.first.x}/${key.first.y}?" in p) asked = true; answer(shelf, p) }.run(shelf.token(area.id))
        assertFalse(asked, "a block that is newer here is not even asked for")
        assertEquals("other/osm@v2", b.store.copies(key.first).single().copyName)
    }

    /** Every block of the area as an opened file brought it: newer than any that comes, or [old]. */
    private fun ofFile(s: BlockStore, owner: String, old: Boolean = false) {
        for ((k, depth) in Blocks.wanted(listOf(keptAsk(record())!!), Blocks.ELEVATION_TOP).walk()) {
            val c = content(k, depth, fetchedAt = if (old) 1_701_000_000_000 else 1_799_000_000_000)
            s.commit(BlockContent(k, BlockMeta.of("f00d$owner", BlockVersion(null, if (old) 1_700_000_000_000 else 1_798_000_000_000), BlockOrigin.FILE, owner, emptyMap()), c.fetchedAtMs, c.tiles, c.rank.takeIf { k.layer == BlockLayer.ELEVATION }), emptyList()) { true }
        }
    }

    /** T585: an area from another phone over an opened file's: nothing of the file goes, whether another takes its place or not. */
    @Test
    fun whatAnOpenedFileBroughtOutlivesATransfer() {
        for (key in listOf(null, "other", server)) for (updating in listOf(false, true)) for (old in listOf(false, true)) {
            val what = "source $key, updating $updating, old $old"
            val shelf = shelf()
            val b = Phone(key = key)
            ofFile(b.store, "file-area", old)
            val before = b.store.all().map { it.id }.toSet()
            b.files = setOf("file-area")
            if (updating) b.updating = b.files
            val i = b.intake { answer(shelf, it) }
            val end = i.run(shelf.token(area.id))
            assertEquals(PeerIntake.Reason.DONE to true, end.reason to end.whole, what)
            val now = b.store.all()
            assertTrue(now.map { it.id }.containsAll(before), what)
            assertTrue(now.filter { it.id !in before }.all { it.meta.origin == BlockOrigin.PEER && it.meta.owner == area.id }, "$what: what came is the new area's")
            // The file's blocks do not stand in for the area's where they are to go, nor where no source could bring others.
            if (updating || old || key != server) for ((k, depth) in b.ask().walk()) assertTrue(b.store.copies(k).any { it.meta.origin == BlockOrigin.PEER && it.copy.completeTo(depth) }, "$what: $k")
        }
    }

    /** T585: where the other phone lacks some and only a file has them here. */
    @Test
    fun aFileFillsTheRestOnlyWhereASourceCouldToo() {
        for ((key, updating, whole) in listOf(Triple("other", false, true), Triple("other", true, false), Triple(null, false, false))) {
            val some = shelf(had = { it.layer == BlockLayer.MAP })
            val b = Phone(key = key)
            ofFile(b.store, "file-area")
            b.files = setOf("file-area")
            if (updating) b.updating = b.files
            assertEquals(whole, b.intake { answer(some, it) }.run(some.token(area.id)).whole, "source $key, updating $updating")
        }
    }

    /** T585: a file's area has a record that names the file, which stays here; what goes soon is not offered as part of another area. */
    @Test
    fun anOpenedFilesAreaIsNotOffered() {
        val s = store()
        ofFile(s, "file-area")
        val file = record().copy(id = "file-area", pack = "Paradise (file)")
        assertTrue(io.github.jasondorjeshort.dystopo.app.packs.FileAreas.isMount(file.pack))
        val shelf = PeerShelf({ s }, { listOf(file) })
        assertEquals(emptyList(), shelf.rows())
        assertNull(shelf.blocks(shelf.token(file.id)))
        assertEquals(1, PeerShelf({ s }, { listOf(file, record()) }).rows().size, "a downloaded area over the same ground")
        assertEquals(0, PeerShelf({ s }, { listOf(file, record()) }, givenUp = { it.owner == "file-area" }).rows().size)
    }

    /** T585: an area in a file's place is filled from the source alone ([PeerBlocksHostTest] has what a transfer into it is told). */
    @Test
    fun anAreaThatReplacesAFileTakesNothingFromAPhone() {
        val text = File("src/main/kotlin/io/github/jasondorjeshort/dystopo/app/share/PeerTransfers.kt").readText()
        val over = text.substringAfter("private fun over(")
        assertTrue(over.indexOf("if (isReplacing(id)) return") in 0 until over.indexOf("Areas.update("))
        assertTrue("j.cancel || j.area?.let(::isReplacing) == true" in text)
    }

    @Test
    fun aNewerDeliveryTakesTheOlderOnesPlace() {
        val old = shelf()
        val b = Phone()
        b.intake { answer(old, it) }.run(old.token(area.id))
        val s = store()
        for ((k, depth) in Blocks.wanted(listOf(keptAsk(record())!!), Blocks.ELEVATION_TOP).walk()) s.commit(content(k, depth, version = BlockVersion("v5", 1_796_000_000_000), fetchedAt = 1_797_000_000_000), emptyList()) { true }
        val new = PeerShelf({ s }, { listOf(record()) })
        val i = b.intake { answer(new, it) }
        assertTrue(i.run(new.token(area.id)).whole)
        assertEquals(i.blocks, i.written)
        assertEquals(b.store.all().size, b.store.all().map { it.key }.toSet().size, "one copy of each")
        assertTrue(b.store.all().all { it.meta.version.dataMs == 1_796_000_000_000 })
    }

    @Test
    fun whatTheScreensSay() {
        assertEquals("Update Dystopo on this phone to get maps from the other one", PeerServe.UPDATE_HERE)
        val row = mapOf("id" to "x", "bytes" to (420L shl 20), "detail" to 15, "dataMs" to 1_793_700_000_000, "whole" to true)
        assertEquals("Map area 2 · 420 MB · detail to zoom 15 · data from 3 Nov 2026", PeerTransfers.offerLine(2, row, ZoneOffset.UTC))
        assertEquals("Map area 1", PeerTransfers.offerLine(1, emptyMap()))
        assertEquals("Rainier: 300 of 420 MB", PeerTransfers.jobLine("running", "Rainier", false, 300L shl 20, 420L shl 20, null))
        assertEquals("Rainier: waiting for the other phone… 200 kB of 420 MB", PeerTransfers.jobLine("waiting", "Rainier", false, 200L shl 10, 420L shl 20, null))
        assertEquals("Rainier: stopped. 300 of 420 MB kept.", PeerTransfers.jobLine("stopped", "Rainier", false, 300L shl 20, 420L shl 20, null))
        assertEquals("Rainier: on this phone", PeerTransfers.jobLine("done", "Rainier", true, 1, 1, null))
        assertEquals("Pixel 6: Update Dystopo on that phone to get maps from this one", servedLine("Pixel 6", 0, 0, older = true))
        assertEquals("Pixel 6: Update Dystopo on that phone to get maps from this one (3 tiles)", servedLine("Pixel 6", 0, 3, older = true))
        assertEquals("Pixel 6: map areas, 12 MB; 1 tile", servedLine("Pixel 6", 12L shl 20, 1, older = false))
        assertEquals("A phone: connected", servedLine(null, 0, 0, older = false))
    }
}
