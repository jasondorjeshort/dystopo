package io.github.jasondorjeshort.dystopo.app.launch

import android.os.Process
import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.BuildConfig
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.askedRecord
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.blocks.BlockRoutes
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.blocks.sourceTile
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.storage.ReplaceFile
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.areas.BlockContent
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockMeta
import io.github.jasondorjeshort.dystopo.areas.BlockTile
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import java.io.File
import java.util.zip.CRC32

/**
 * T612, a cold start over a full store (debug routes; `tools/android-cold-start.py` drives them):
 * - `GET /debug/launch/cold`, all times in ms since the process started: `build` (the build type), `classes` ([LaunchClasses]:
 *   `loaded`, `startMs`, `endMs`, `failure`), `listing` of the block store (`startMs`, `endMs`, `ms`, `files`; no end: under way),
 *   `waits` (each question to the store that came before the listing was made: `thread`, `atMs`, `ms`), `firstRead` and `firstTile`
 *   (the first read of a tile, and the first that gave one: `tile`, `thread`, `atMs`, `ms`, `found`), `planted` (the note, or null).
 * - `POST /debug/launch/plant?blocks=N&areas=M[&tileBytes=500]` (N to 6000, M 1 to 400): M finished areas side by side from the
 *   Bonneville salt flats on, of about N files together (blocks and the single tiles above them), in the store and the list the app itself uses, made-up tiles under the
 *   names of the source in use. Answers what it `found` (`files`, `areas`, each with a checksum of the ids), what it planted
 *   (`files`, `blocks`, `areas`, `bytes`, `ms`) and `edge` (the paths of tiles at the planted ground's corner). 409 where something is
 *   planted already, a block there is held, an area there is on the list, or no source is set; nothing is changed then.
 * - `DELETE /debug/launch/plant`: the planted areas and files go: `removed`, `left` (as `found`) and `asFound`. What was planted is
 *   written down first (`no_backup/launch-plant.json`) and every planted file says so itself, so a killed run is cleared too.
 *
 * Never in the app users have: its id is refused, beside the debug routes being off there.
 */
internal object ColdStartRoutes {
    private const val NOTE = "launch-plant.json"
    private val busy = Any()

    fun handle(app: DystopoApp, r: Request): Response? = when (r.method to r.path) {
        "GET" to "/debug/launch/cold" -> Response.json(json(app))
        "POST" to "/debug/launch/plant" -> synchronized(busy) { plant(app, r) }
        "DELETE" to "/debug/launch/plant" -> synchronized(busy) { clear(app) }
        else -> null
    }

    private fun noteFile(app: DystopoApp) = File(app.noBackupFilesDir, NOTE)
    private fun store(app: DystopoApp): BlockStore = OnlineService.get(app).blocks
    private fun refuse(why: String, code: Int = 409) = Response.json(mapOf("error" to why), code)

    private fun json(app: DystopoApp): Map<String, Any?> {
        val origin = Process.getStartElapsedRealtime() * 1_000_000L + (System.nanoTime() - SystemClock.elapsedRealtimeNanos())
        fun at(ns: Long): Double? = if (ns == 0L) null else (ns - origin) / 1e6
        fun read(r: BothStores.Read?) = r?.let { linkedMapOf("tile" to it.tile, "thread" to it.thread, "atMs" to at(it.from), "ms" to it.ns / 1e6, "found" to it.found) }
        val service = OnlineService.get(app)
        val s = service.blocks
        val to = s.listingTo
        return linkedMapOf(
            "build" to BuildConfig.BUILD_TYPE,
            "classes" to linkedMapOf("loaded" to LaunchClasses.loaded, "startMs" to at(LaunchClasses.from), "endMs" to at(LaunchClasses.to), "failure" to LaunchClasses.failure),
            "listing" to linkedMapOf(
                "startMs" to at(s.listingFrom), "endMs" to at(to), "ms" to if (to == 0L) null else (to - s.listingFrom) / 1e6,
                "files" to if (to == 0L) null else s.all().size,
            ),
            "waits" to s.waits.map { linkedMapOf("thread" to it.thread, "atMs" to at(it.from), "ms" to it.ns / 1e6) },
            "firstRead" to read(service.heldReader.firstRead), "firstTile" to read(service.heldReader.firstTile),
            "planted" to PlantNote.read(noteFile(app))?.json(),
        )
    }

    private fun found(s: BlockStore): Map<String, Any?> = linkedMapOf(
        "files" to Plant.sum(s.all().filterNot(Plant::isPlanted).map { it.id }), "areas" to Plant.sum(Areas.all().map { it.id }),
    )

    private fun plant(app: DystopoApp, r: Request): Response {
        val n = r.query["blocks"]?.toIntOrNull()?.takeIf { it in 1..Plant.MAX_BLOCKS } ?: return refuse("blocks must be 1 to ${Plant.MAX_BLOCKS}", 400)
        val m = (r.query["areas"] ?: "1").toIntOrNull()?.takeIf { it in 1..Plant.MAX_AREAS } ?: return refuse("areas must be 1 to ${Plant.MAX_AREAS}", 400)
        val tileBytes = (r.query["tileBytes"] ?: "500").toIntOrNull()?.takeIf { it in 100..100_000 } ?: return refuse("tileBytes must be 100 to 100000", 400)
        if (!Plant.mayPlantIn(BuildConfig.APPLICATION_ID)) return refuse("only a test app is planted in", 403)
        if (noteFile(app).exists()) return refuse("something is planted already: DELETE it first")
        val source = OnlineService.get(app).fetcher?.sourceList?.firstOrNull() ?: return refuse("no source is set")
        val s = store(app)
        val now = System.currentTimeMillis()
        val areas = Plant.areas(n, m)
        if (areas.any { a -> Areas.of(a) != null }) return refuse("an area there is on the list")
        val records = areas.map { askedRecord(null, it, it.name.orEmpty(), source.url, now).copy(state = "done", versions = mapOf(source.key to source.versions.toMap()), blocksOnly = true) }
        val wanted = LinkedHashMap<BlockKey, Int>()
        for (a in records) for ((key, depth) in Areas.wantedBlocks.of(a).walk()) wanted.merge(key, depth) { x, y -> maxOf(x, y) }
        if (wanted.keys.any { s.files(it).isNotEmpty() }) return refuse("a block there is held")
        val before = found(s)
        ReplaceFile.write(noteFile(app), PlantNote(records.map { it.id }, before).text())
        val t0 = System.nanoTime()
        val tiles = BlockLayer.entries.associateWith { sourceTile(it, BlockRoutes.loose(it, 14, 3008, 6136, tileBytes), MapSchema.OUTDOORS) }
        val files = Plant.write(s, wanted, now, { BlockGather.metaOf(source.prefix(it.route)) }) { tiles.getValue(it) }
        for (a in records) Areas.put(a)
        return Response.json(linkedMapOf(
            "found" to before,
            "planted" to linkedMapOf(
                "files" to files.size, "blocks" to files.count { !it.key.isTrunk }, "areas" to records.size, "bytes" to files.sumOf { it.bytes },
                "ms" to (System.nanoTime() - t0) / 1e6, "where" to "made-up areas from the Bonneville salt flats on",
            ),
            "edge" to Plant.edge(wanted.keys),
        ))
    }

    private fun clear(app: DystopoApp): Response {
        val s = store(app)
        val note = PlantNote.read(noteFile(app))
        val had = Areas.all().mapTo(HashSet()) { it.id }
        val areas = note?.areas.orEmpty().filter { it in had }
        for (id in areas) Areas.loopBook.remove(id) // the areas first: nobody fetches for one that is gone
        val planted = s.all().filter(Plant::isPlanted)
        val gone = s.delete(planted.map { it.id })
        val left = found(s)
        val clean = gone.size == planted.size
        if (clean) noteFile(app).delete()
        return Response.json(linkedMapOf(
            "removed" to linkedMapOf("areas" to areas.size, "files" to gone.size), "stillThere" to planted.size - gone.size,
            "found" to note?.found, "left" to left, "asFound" to if (note == null) null else clean && note.found == left,
        ))
    }
}

/** T612: what a planting wrote down before it began: its areas' ids, and what was there ([Plant.sum]). */
internal class PlantNote(val areas: List<String>, val found: Map<String, Any?>) {
    fun json(): Map<String, Any?> = linkedMapOf("areas" to areas.size, "found" to found)
    fun text(): String = io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.encode(linkedMapOf("areas" to areas, "found" to found))

    companion object {
        /** Null where there is none; one that cannot be read names no area, and the planted files still go by what they say themselves. */
        fun read(f: File): PlantNote? {
            if (!f.isFile) return null
            val m = runCatching { io.github.jasondorjeshort.dystopo.pmtiles.MiniJson.parseObject(f.readText()) }.getOrNull().orEmpty()
            @Suppress("UNCHECKED_CAST")
            return PlantNote((m["areas"] as? List<*>).orEmpty().filterIsInstance<String>(), (m["found"] as? Map<String, Any?>).orEmpty())
        }
    }
}

/** T612: the planted areas and blocks, apart from the app. */
internal object Plant {
    const val MAX_BLOCKS = 6000
    const val MAX_AREAS = 400

    /** What a planted file's record says; no source writes it. */
    private const val MARK = "plantedForAMeasurement"

    /** The z11 square the areas begin at: the Bonneville salt flats, a public place (`areas.json`). */
    private const val X = 376
    private const val Y = 768

    /** The debug and the measuring app, never the one users have. */
    fun mayPlantIn(applicationId: String): Boolean = applicationId.endsWith(".debug") || applicationId.endsWith(".measure")

    /** The files of one z11 square: a map block, 16 blocks of elevation, and about 6 single tiles of the zooms above. */
    private const val PER_SQUARE = 23.0

    /** How far inside its squares a box ends: more than the margin of a z15 tile an area is saved with (`Blocks.reach`), or it would want the next ones too. */
    private const val INSET = 0.1

    /** [areas] boxes in rows, a z11 square apart, of about [blocks] files together; each has at least one square. */
    fun areas(blocks: Int, areas: Int): List<AreaOfInterest> {
        val side = maxOf(1, Math.round(Math.sqrt(blocks / PER_SQUARE / areas)).toInt())
        val columns = Math.ceil(Math.sqrt(areas.toDouble())).toInt()
        return (0 until areas).map { i ->
            val x = X + i % columns * (side + 1)
            val y = Y + i / columns * (side + 1)
            val box = AreaShape.Box(WebMercator.xToLon(x + INSET, 11), WebMercator.yToLat(y + side - INSET, 11), WebMercator.xToLon(x + side - INSET, 11), WebMercator.yToLat(y + INSET, 11))
            AreaOfInterest(box, 8, 14, "Planted ${i + 1}")
        }
    }

    fun isPlanted(h: BlockStore.Held): Boolean = h.meta.record[MARK] == true

    /** Writes [wanted] (each block's depth) whole into [s], every file marked. */
    fun write(s: BlockStore, wanted: Map<BlockKey, Int>, now: Long, metaOf: (BlockLayer) -> BlockMeta, tile: (BlockLayer) -> BlockTile): List<BlockStore.Held> {
        val metas = BlockLayer.entries.associateWith { l -> metaOf(l).let { BlockMeta.of(it.dataset, it.version, record = mapOf(MARK to true)) } }
        return wanted.map { (key, depth) ->
            val t = tile(key.layer)
            val tiles = HashMap<Int, BlockTile>()
            BlockTiles.forEach(key, depth) { z, x, y -> tiles[BlockTiles.index(key, z, x, y)] = t }
            s.commit(BlockContent(key, metas.getValue(key.layer), now, tiles))
        }
    }

    /** How many, and a checksum of the ids in order: the same before and after is the same list. */
    fun sum(ids: Collection<String>): String = "${ids.size}:%08x".format(CRC32().apply { ids.sorted().forEach { update("$it\n".toByteArray()) } }.value)

    /** The tiles at the outer corner of the planted ground at z14, by the routes the map asks: what they are made from lies partly on no block. */
    fun edge(keys: Collection<BlockKey>): Map<String, String> {
        val first = keys.filter { it.layer == BlockLayer.MAP && !it.isTrunk }.minWithOrNull(compareBy({ it.y }, { it.x })) ?: return emptyMap()
        val at = "14/${first.x shl (14 - first.z)}/${first.y shl (14 - first.z)}"
        return linkedMapOf("osm" to "/osm/$at.pbf", "dem" to "/dem/$at.png", "contours" to "/contours/$at.pbf")
    }
}
