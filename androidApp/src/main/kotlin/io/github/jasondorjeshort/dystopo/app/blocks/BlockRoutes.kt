package io.github.jasondorjeshort.dystopo.app.blocks

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.options.FastPng
import io.github.jasondorjeshort.dystopo.app.storage.FileTrees
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.CellKey
import io.github.jasondorjeshort.dystopo.areas.CellRecord
import io.github.jasondorjeshort.dystopo.areas.Cells
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.areas.UnpackAccount
import io.github.jasondorjeshort.dystopo.areas.UnpackPlan
import io.github.jasondorjeshort.dystopo.areas.UnpackRefusedException
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.pmtiles.TileType
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * T570, debug builds: the block store ([BlockStore], ADR 0089 item 4), registered with one line in [Routes][io.github.jasondorjeshort.dystopo.app.Routes].
 * Downloads write it and every reader asks it (T572a). The routes use the process's one store of
 * each folder ([BlockStore.of]). `store=fixture` means a second store,
 * `no_backup/blocks-fixture`, which holds made-up tiles and no map ever reads.
 *
 * `GET /blocks[?store=fixture][&key=osm/11/331/722]`:
 * - `root`, `scanMs` (the listing), `openFiles`, `maxOpen`; per layer (`osm`, `dem`): `blocks`, `trunkTiles`, `trunkFiles`,
 *   `bytes`, `byDepth` (blocks by the zoom they are complete to, `none` for none); `staged` (`files`, `bytes`);
 * - `sets`: each delivery's `layer`, `staged`, `id` (its folder), `dataset`, `version`, `dataMs`, `origin`, `owner`, `files`;
 * - `aside` (the files whose head was not what was written, with why), `suspect` (such files not moved yet), `damagedTiles`
 *   (single tiles that cannot be read, of files that stay), `newer` (files of a newer format, left alone),
 *   `foreign` (other files in the folders), `readErrors`, `folderSyncErrors`;
 * - `key=`: `copies` and `staged` of that block or trunk tile: `id`, `dataset`, `depth`, `rank`, `fetchedAtMs`, `origin`, `bytes`.
 * - `staged` has `files` and `bytes` by layer too;
 * - T572a, `area=<id>`: what the area wants of blocks and what is there of it, by layer (`osm`, `dem`): `blocks` and `trunkTiles`, of
 *   them `whole` (saved with all of it, at one version), `staged` (short of it, with tiles kept aside), `none`; `tiles` wanted, `inBlocks` and `aside` of them;
 *   `loose` (tiles of it that lie loose), `versions` (tiles in blocks by copy); and `blocksOnly` and `madeInBlocks` (T576), the record's marks;
 * - T572a, `tiles=1`: every tile in a block or staged, as `<copy>/<z>/<x>/<y>.<ext>` with its bytes (0: the source has none);
 * - T572b, `move`, the loose tiles of the areas on their way into blocks ([BlockMoveDriver]; null before the first screen): `state` (`waiting`,
 *   `looking`, `moving`, `counting`, `done`, `ended`, `off`, `failed`) and `why`; `done` of `of` blocks in this walk, `passes` (walks begun); `movedTiles`,
 *   `left` (tiles that stay loose, by reason), `saved` and `staged` (blocks written; a staged one lacks a tile), `largestBytes`;
 *   `counted` (areas whose size was counted again after a walk, T615) and `toCount` (those still to count); `lookMs`
 *   (finding what is loose), `blocks`, `p50Ms`, `p95Ms`, `maxMs`, `sumMs` (the blocks' times); `notified`, `refused`, `offScreenMs` (today's work
 *   off the screen, an hour at most); `held` (it stands still, below).
 *
 * `POST /blocks/move?[on=0|1][&holdAfter=K][&plant=N[&tileBytes=8000]]` (T572b) answers with `move`:
 * - `on=0` stops it after the block in hand; `on=1` lets it go on, or look again after it ended;
 * - `holdAfter=K`: it stands still in the middle of a block after K more loose tiles went, for a `kill -9`;
 * - `plant=N` (to 5,000) switches it off and makes a finished area over the Bonneville salt flats of about N blocks and trunk tiles, all
 *   its tiles loose and made up, as an app before the blocks left them: `planted` (`id`, `tiles`, `bytes`, `ms`). It needs a source.
 *
 * `GET /blocks?store=fixture&reads=N[&seed=S]`: every file closed and the listing made again, then one tile of the
 * deepest level read from each of N different blocks: `scanMs`, `reads`, `p50Ms`, `p95Ms`, `maxMs`, `wrong` (tiles that are
 * not what the fixture wrote). A read opens the file, reads its head and the tile, and checks both. They are cold for the
 * phone when the page cache was dropped before (`adb root`, then `echo 3 > /proc/sys/vm/drop_caches`): no block is read twice in a call.
 *
 * `POST /blocks/fixture?blocks=N[&tileBytes=10000][&layer=osm|dem]` (N to 5,000): empties the fixture store and writes N
 * whole blocks of made-up tiles around Rainier: `blocks`, `tiles`, `bytes`, `commitMs` (the commits: encoded, written, synced,
 * renamed, folder synced), `wallMs` (with the making of the tiles), `p50Ms`, `p95Ms` a commit, `folderSyncErrors`. `blocks=0` only empties it.
 *
 * T584, a pack's archive turned into blocks ([Unpacker]) in a third store, `no_backup/blocks-unpack` (`store=unpack` in `GET
 * /blocks`), which no map reads. The archive is one of the packs' files by its name and is only read:
 * `POST /blocks/unpack?file=rainier-dem.pmtiles&owner=ID[&do=plan|unpack|account][&fresh=1]`, one at a time (409):
 * - `owner` is the id of the area the files are kept for; any word does here, and the same one goes on with what it wrote;
 * - `fresh=1` empties that store first; without it an unpacking that was stopped goes on;
 * - `plan`: what is still to be written, told before anything is: `tiles` (addressed), `blocks`, `trunkTiles`, `files`,
 *   `bytes` (their lengths), `diskBytes`, `needBytes` (what must be free, and 64 MB with it), `freeBytes`; `do=plan` stops here;
 * - `writtenBlocks`, `keptBlocks` (there already), `wroteTrunk`, `ms`; `usedBytes` (the files' lengths now less those before)
 *   and `usedDiskBytes` (the fall of the free space, which other writers move too);
 * - `account`, read back from the store: `complete`, `headerTiles`, `addressed`, `entries`, `stored`, `clipped`, `missing` (the
 *   tiles by reason), `named` (the first stretches missing: `first`, `tiles`, `why`), `headerKept`, `metadataKept`;
 *   `do=account` makes it alone, for a second look at a later start;
 * - 507 with `needBytes` and `freeBytes` when there is not enough space, 422 for an archive it takes nothing from, 500 when a
 *   write failed: what was written stays.
 */
object BlockRoutes {
    private const val FIXTURE = "blocks-fixture"
    private const val UNPACK = "blocks-unpack"
    private val busy = Any()
    private val unpacking = AtomicBoolean()

    private fun store(app: DystopoApp, fixture: Boolean) = store(app, if (fixture) "fixture" else null)

    private fun store(app: DystopoApp, name: String?) = BlockStore.of(File(app.noBackupFilesDir, mapOf("fixture" to FIXTURE, "unpack" to UNPACK)[name] ?: BlockStore.DIR))

    fun handle(app: DystopoApp, r: Request): Response? = when (r.method to r.path) {
        "GET" to "/blocks" -> synchronized(busy) {
            store(app, r.query["store"]).let { s ->
                val reads = r.query["reads"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..5000 } ?: return bad("reads must be 1 to 5000") }
                if (reads != null) return if (r.query["store"] != "fixture") bad("reads needs store=fixture") else Response.json(read(s, reads, r.query["seed"]?.toIntOrNull() ?: 1))
                val key = r.query["key"]?.let { key(it) ?: return bad("key must be osm/z/x/y or dem/z/x/y") }
                val area = r.query["area"]?.let { io.github.jasondorjeshort.dystopo.app.areas.Areas.get(it) ?: return Response.json(mapOf("error" to "no area '$it'"), 404) }
                val more = LinkedHashMap<String, Any?>()
                if (area != null) more["area"] = ofArea(app, area, s)
                if (r.query["tiles"] == "1") more["tiles"] = tiles(s)
                more["move"] = BlockMigration.driver?.json()
                Response.json(status(s) + more + if (key == null) emptyMap() else mapOf("copies" to s.copies(key).map(::row), "staged" to s.staged(key).map(::row)))
            }
        }
        "POST" to "/blocks/fixture" -> synchronized(busy) {
            val n = r.query["blocks"]?.toIntOrNull()?.takeIf { it in 0..5000 } ?: return bad("blocks must be 0 to 5000")
            val tileBytes = (r.query["tileBytes"] ?: "10000").toIntOrNull()?.takeIf { it in 16..1_000_000 } ?: return bad("tileBytes must be 16 to 1000000")
            val layer = BlockLayer.entries.firstOrNull { it.route == (r.query["layer"] ?: "osm") } ?: return bad("layer must be osm or dem")
            Response.json(write(app, n, tileBytes, layer))
        }
        "POST" to "/blocks/move" -> move(app, r)
        "POST" to "/blocks/unpack" -> if (!unpacking.compareAndSet(false, true)) Response.json(mapOf("error" to "one is under way"), 409) else try {
            unpack(app, r)
        } finally {
            unpacking.set(false)
        }
        else -> null
    }

    private fun move(app: DystopoApp, r: Request): Response {
        val d = BlockMigration.driver ?: return Response.json(mapOf("error" to "there is no mover before the first screen"), 409)
        val hold = r.query["holdAfter"]?.let { it.toIntOrNull()?.takeIf { n -> n > 0 } ?: return bad("holdAfter must be 1 or more") }
        val plant = r.query["plant"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..5000 } ?: return bad("plant must be 1 to 5000") }
        val tileBytes = (r.query["tileBytes"] ?: "8000").toIntOrNull()?.takeIf { it in 100..1_000_000 } ?: return bad("tileBytes must be 100 to 1000000")
        val on = r.query["on"]?.let { mapOf("0" to false, "1" to true)[it] ?: return bad("on must be 0 or 1") }
        if (hold != null) d.holdAfter = hold
        if (on == false || plant != null) d.on = false
        val planted = plant?.let { plant(app, it, tileBytes) ?: return Response.json(mapOf("error" to "no source is set"), 409) }
        if (on == true) {
            d.on = true
            d.start()
        }
        return Response.json(mapOf("move" to d.json()) + if (planted == null) emptyMap() else mapOf("planted" to planted))
    }

    /** A finished area of about [n] blocks and trunk tiles, all loose, under the source's names and versions of now, so nothing refreshes it. */
    private fun plant(app: DystopoApp, n: Int, tileBytes: Int): Map<String, Any?>? {
        val t0 = System.nanoTime()
        val service = OnlineService.get(app)
        val source = service.fetcher?.sourceList?.firstOrNull() ?: return null
        // A z11 square is one map block and 16 of elevation; whole cells reach a little past the box.
        val side = maxOf(1, Math.sqrt(n / 17.0).toInt())
        val shape = AreaShape.Box(WebMercator.xToLon(376.01, 11), WebMercator.yToLat(767.99 + side - 1, 11), WebMercator.xToLon(376.99 + side - 1, 11), WebMercator.yToLat(767.01, 11))
        val a = AreaOfInterest(shape, 8, 14, "Planted")
        val now = System.currentTimeMillis()
        Areas.put(Areas.Record(a.id, "Planted", a, now, state = "done", source = source.url, versions = mapOf(source.key to source.versions.toMap())))
        var tiles = 0
        var bytes = 0L
        val cells = HashSet<CellKey>()
        for ((z, set) in Areas.pinCover(a)) if (z in 8..14) for (layer in BlockLayer.entries) set.forEachRow { y, x0, x1 ->
            for (x in x0..x1) {
                val b = loose(layer, z, x, y, tileBytes)
                val key = "${source.prefix(layer.route)}/$z/$x/$y.${layer.ext}"
                service.cache.put(key, b)
                if (layer == BlockLayer.MAP) service.cells.mark(key, MapSchema.OUTDOORS)
                cells += Cells.keyOf(source.key, layer.route, z, x, y)
                tiles++
                bytes += b.size
            }
        }
        for (c in cells) service.cells.append(CellRecord(c, source.versions[c.route].orEmpty(), now))
        return linkedMapOf("id" to a.id, "tiles" to tiles, "bytes" to bytes, "ms" to ms(t0))
    }

    /** A made-up tile the map can draw: flat ground at 1,285 m whose last digits are noise, or a map tile of one layer without a feature. */
    internal fun loose(layer: BlockLayer, z: Int, x: Int, y: Int, n: Int): ByteArray {
        val random = Random((z * 31 + x) * 31 + y)
        if (layer == BlockLayer.ELEVATION) {
            val step = maxOf(1, 2 * 256 * 256 / n)
            return FastPng.encode(IntArray(256 * 256) { i -> (0xff shl 24) or (133 shl 16) or (5 shl 8) or if (i % step == 0) random.nextInt(256) else 0 }, 256, 256)
        }
        fun field(tag: Int, body: ByteArray): ByteArray {
            val size = generateSequence(body.size) { it ushr 7 }.takeWhile { it > 0 }.toList()
            return byteArrayOf(tag.toByte()) + ByteArray(size.size) { i -> ((size[i] and 0x7f) or if (i < size.size - 1) 0x80 else 0).toByte() } + body
        }
        val text = ByteArray(n) { (32 + random.nextInt(95)).toByte() }
        return field(0x1a, field(0x0a, "made-up".toByteArray()) + field(0x22, field(0x0a, text)) + byteArrayOf(0x78, 2))
    }

    private fun unpack(app: DystopoApp, r: Request): Response {
        val what = r.query["do"] ?: "unpack"
        if (what !in setOf("plan", "unpack", "account")) return bad("do must be plan, unpack or account")
        val file = PackSet.catalog(app.packRoots()).flatMap { it.files }.firstOrNull { it.name == r.query["file"] } ?: return bad("file must be the name of a pack's file")
        val owner = r.query["owner"]?.ifBlank { null } ?: return bad("owner must be the id of an area")
        val s = store(app, "unpack")
        if (r.query["fresh"] == "1") {
            s.close()
            FileTrees.deleteTree(s.root)
            s.reload()
        }
        s.root.mkdirs()
        val u = Unpacker(s)
        val t0 = System.nanoTime()
        return try {
            if (what == "account") return Response.json(mapOf("account" to account(u.account(file, owner)), "ms" to ms(t0)))
            val free = s.root.usableSpace
            if (what == "plan") return Response.json(mapOf("plan" to plan(u.plan(file, owner)) + ("freeBytes" to free), "ms" to ms(t0)))
            val before = s.all().sumOf { it.bytes }
            val done = u.unpack(file, owner)
            Response.json(
                linkedMapOf(
                    "set" to done.meta.id, "plan" to plan(done.plan) + ("freeBytes" to free), "writtenBlocks" to done.writtenBlocks, "keptBlocks" to done.keptBlocks,
                    "wroteTrunk" to done.wroteTrunk, "ms" to ms(t0), "usedBytes" to s.all().sumOf { it.bytes } - before, "usedDiskBytes" to free - s.root.usableSpace,
                    "account" to account(done.account),
                ),
            )
        } catch (e: NotEnoughSpaceException) {
            Response.json(mapOf("error" to e.message, "needBytes" to e.needBytes, "freeBytes" to e.freeBytes), 507)
        } catch (e: UnpackBusyException) {
            Response.json(mapOf("error" to e.message), 409)
        } catch (e: UnpackRefusedException) {
            Response.json(mapOf("error" to e.message), 422)
        } catch (e: IOException) {
            Response.json(mapOf("error" to generateSequence<Throwable>(e) { it.cause }.joinToString(": ") { it.message ?: it.toString() }, "ms" to ms(t0)), 500)
        }
    }

    private fun plan(p: UnpackPlan): Map<String, Any?> = linkedMapOf(
        "tiles" to p.tiles, "blocks" to p.blocks, "trunkTiles" to p.trunkTiles, "files" to p.files, "bytes" to p.bytes, "diskBytes" to p.diskBytes, "needBytes" to p.needBytes,
    )

    private fun account(a: UnpackAccount): Map<String, Any?> = linkedMapOf(
        "complete" to a.complete, "headerTiles" to a.headerTiles, "addressed" to a.addressed, "entries" to a.entries, "stored" to a.stored, "clipped" to a.clipped,
        "missing" to a.missing.mapKeys { it.key.key }, "named" to a.named.map { mapOf("first" to it.first?.let { t -> "${t.z}/${t.x}/${t.y}" }, "tiles" to it.tiles, "why" to it.why.key) },
        "headerKept" to a.headerKept, "metadataKept" to a.metadataKept,
    )

    private fun bad(why: String) = Response.json(mapOf("error" to why), 400)

    private fun key(text: String): BlockKey? {
        val p = text.split('/')
        val layer = BlockLayer.entries.firstOrNull { it.route == p[0] } ?: return null
        val (z, x, y) = p.drop(1).map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 } ?: return null
        return runCatching { BlockKey(layer, z, x, y) }.getOrNull()
    }

    private fun row(h: BlockStore.Held) = h.copy.let {
        linkedMapOf("id" to it.id, "dataset" to it.dataset, "depth" to it.depth, "rank" to it.rank, "fetchedAtMs" to it.fetchedAtMs, "origin" to it.origin.name.lowercase(), "bytes" to h.bytes)
    }

    private fun status(s: BlockStore): Map<String, Any?> {
        val all = s.all()
        val (staged, held) = all.partition { it.staged }
        val out = linkedMapOf<String, Any?>("root" to s.root.name, "scanMs" to s.scanMs, "openFiles" to s.openFiles, "maxOpen" to BlockStore.MAX_OPEN)
        for (layer in BlockLayer.entries) {
            val (files, units) = held.filter { it.layer == layer }.partition { it.isTrunkFile }
            val (trunk, blocks) = units.partition { it.key.isTrunk }
            out[layer.route] = linkedMapOf(
                "blocks" to blocks.size, "trunkTiles" to trunk.size, "trunkFiles" to files.size, "bytes" to (units + files).sumOf { it.bytes },
                "byDepth" to blocks.groupingBy { it.copy.depth?.toString() ?: "none" }.eachCount().toSortedMap(),
            )
        }
        out["staged"] = mapOf("files" to staged.size, "bytes" to staged.sumOf { it.bytes }) +
            BlockLayer.entries.associate { l -> l.route to staged.filter { it.layer == l }.let { f -> mapOf("files" to f.size, "bytes" to f.sumOf { it.bytes }) } }
        out["sets"] = all.groupBy { Triple(it.layer, it.staged, it.meta) }.map { (k, files) ->
            val (layer, isStaged, m) = k
            linkedMapOf(
                "layer" to layer.route, "staged" to isStaged, "id" to m.id, "dataset" to m.dataset, "version" to m.version.name, "dataMs" to m.version.dataMs,
                "origin" to m.origin.name.lowercase(), "owner" to m.owner, "files" to files.size,
            )
        }
        val t = s.trouble()
        return out + mapOf("aside" to t.aside, "suspect" to t.suspect, "damagedTiles" to t.damagedTiles, "newer" to t.newer, "foreign" to t.foreign, "readErrors" to t.readErrors, "folderSyncErrors" to t.folderSyncErrors)
    }

    /** Every tile a block or staged file holds, by the key it would have loose. */
    private fun tiles(s: BlockStore): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (h in s.all()) if (!h.isTrunkFile) {
            val has = s.tilesOf(h)
            BlockTiles.forEach(h.key, h.key.holds) { z, x, y ->
                if (has.has(BlockTiles.index(h.key, z, x, y))) out["${h.copyName}/$z/$x/$y.${h.layer.ext}"] = s.info(h, z, x, y)?.bytes?.toInt() ?: 0
            }
        }
        return out
    }

    private fun ofArea(app: DystopoApp, r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record, s: BlockStore): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>("id" to r.id, "blocksOnly" to r.blocksOnly, "madeInBlocks" to r.madeInBlocks)
        val loose = io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).heldReader.loose
        val wanted = io.github.jasondorjeshort.dystopo.app.areas.Areas.wantedBlocks.of(r)
        for (layer in BlockLayer.entries) {
            var whole = 0
            var aside = 0
            var none = 0
            var inBlocks = 0L
            var kept = 0L
            var looseTiles = 0L
            val versions = sortedMapOf<String, Int>()
            val copies = io.github.jasondorjeshort.dystopo.app.areas.Areas.copiesOf(r, layer.route)
            for ((key, depth) in wanted.walk()) if (key.layer == layer) {
                val want = BlockTiles.whole(key, depth)
                val by = s.files(key).filter { !it.isTrunkFile }.groupBy { it.staged }.mapValues { (_, f) -> f.associateWith { s.tilesOf(it) } }
                val saved = by[false].orEmpty()
                val staged = by[true].orEmpty()
                for ((h, t) in saved) versions.merge(h.copyName, t.count) { a, b -> a + b }
                fun of(files: Collection<BlockTiles>) = want - (want - files.fold(BlockTiles()) { a, t -> a + t })
                inBlocks += of(saved.values).count
                kept += of(staged.values).count
                if (saved.values.any { (want - it).count == 0 }) whole++ else if (staged.isNotEmpty()) aside++ else if (saved.isEmpty()) none++
                val at = ArrayList<Triple<Int, Int, Int>>()
                BlockTiles.forEach(key, depth) { z, x, y -> at += Triple(z, x, y) }
                for (copy in copies) looseTiles += loose.hasEach(copy, at, layer.ext).count { it }
            }
            out[layer.route] = linkedMapOf(
                "blocks" to wanted.blocks(layer), "trunkTiles" to wanted.trunkTiles(layer), "whole" to whole, "staged" to aside, "none" to none,
                "tiles" to wanted.tiles(layer), "inBlocks" to inBlocks, "aside" to kept, "loose" to looseTiles, "versions" to versions,
            )
        }
        return out
    }

    /** The bytes of a made-up tile: its place and size give them, so a read can be checked. */
    private fun bytes(z: Int, x: Int, y: Int, n: Int) = Random((z * 31 + x) * 31 + y).nextBytes(n)

    private fun write(app: DystopoApp, n: Int, tileBytes: Int, layer: BlockLayer): Map<String, Any?> {
        val t0 = System.nanoTime()
        val s = store(app, fixture = true)
        s.close()
        FileTrees.deleteTree(s.root)
        s.reload()
        val meta = BlockMeta.of("fixture", BlockVersion("made-up", 0L), record = mapOf("name" to "Made-up tiles", "tileBytes" to tileBytes))
        val type = if (layer == BlockLayer.MAP) TileType.MVT else TileType.PNG
        // Rainier's square and the ones around it.
        val (cx, cy) = if (layer == BlockLayer.MAP) 331 to 722 else 1326 to 2889
        val side = generateSequence(1) { it + 1 }.first { it * it >= n }
        var bytes = 0L
        var tiles = 0
        val times = (0 until n).map { i ->
            val key = BlockKey(layer, layer.root, cx - side / 2 + i % side, cy - side / 2 + i / side)
            val content = HashMap<Int, BlockTile>()
            BlockTiles.forEach(key) { z, x, y -> content[BlockTiles.index(key, z, x, y)] = BlockTile(bytes(z, x, y, tileBytes), MapSchema.OUTDOORS, type = type) }
            tiles += content.size
            val t = System.nanoTime()
            bytes += s.commit(BlockContent(key, meta, System.currentTimeMillis(), content)).bytes
            ms(t)
        }
        return linkedMapOf("blocks" to n, "tiles" to tiles, "bytes" to bytes, "commitMs" to times.sum(), "wallMs" to ms(t0)) + spread(times) +
            mapOf("folderSyncErrors" to s.trouble().folderSyncErrors)
    }

    private fun read(s: BlockStore, n: Int, seed: Int): Map<String, Any?> {
        s.reload()
        val random = Random(seed)
        val blocks = s.all().filter { !it.staged && !it.isTrunkFile }.shuffled(random).take(n)
        var wrong = 0
        val times = blocks.map { h ->
            val z = h.key.deepest
            val d = z - h.key.z
            val x = (h.key.x shl d) + random.nextInt(1 shl d)
            val y = (h.key.y shl d) + random.nextInt(1 shl d)
            val t = System.nanoTime()
            val tile = (s.tile(h, z, x, y) as? TileAnswer.Here)?.tile
            val took = ms(t)
            if (tile?.bytes?.let { it.contentEquals(bytes(z, x, y, it.size)) } != true) wrong++
            took
        }
        return linkedMapOf<String, Any?>("scanMs" to s.scanMs, "reads" to times.size, "wrong" to wrong, "openFiles" to s.openFiles) + spread(times) + mapOf("firstMs" to times.firstOrNull())
    }

    private fun ms(from: Long) = (System.nanoTime() - from) / 1e6

    private fun spread(times: List<Double>): Map<String, Any?> = times.sorted().let { t ->
        fun at(q: Double) = if (t.isEmpty()) null else t[(q * (t.size - 1)).toInt()]
        mapOf("p50Ms" to at(0.5), "p95Ms" to at(0.95), "maxMs" to t.lastOrNull())
    }
}
