package io.github.jasondorjeshort.dystopo.app.share

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.settled
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.areas.CellSchemas
import io.github.jasondorjeshort.dystopo.areas.MapSchema
import io.github.jasondorjeshort.dystopo.packs.PackCatalog
import io.github.jasondorjeshort.dystopo.packs.PackCoverage
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.packs.PackRole
import io.github.jasondorjeshort.dystopo.packs.PackRoleZooms
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * T78, the sharing side of peer sources: while the Share screen is open this phone is a map source for the phones that
 * have its share code. Every route arrives inside the T72 sealed link ([ShareGate], `serve`), so whoever lacks the code
 * sees nothing (and gets 426 for the plain paths). Routes (inner paths):
 * - T586 (ADR 0089): `GET /peer/areas`, `/peer/areas/<token>/blocks` and `/peer/areas/<token>/block/...`: this phone's finished areas, by their
 *   blocks ([PeerBlocks]). Neither a name nor a shape is in the list; they come with the first block.
 * - For an older app, which asks without `blocks=1`: `/peer/areas` is one row, the sentence [UPDATE_HERE]; `/peer/areas/<id>` is 404 and
 *   `/peer/catalog` an empty catalog. Archives are no longer sent between phones.
 * - `GET /dem/{z}/{x}/{y}.png`, `GET /osm/{z}/{x}/{y}.pbf`: the tile as stored in this phone's packs, else from its online
 *   tile cache (corridors it downloaded); 404 otherwise. Nothing is fetched or generated for a peer. T564: a map tile whose
 *   schema this phone knows says it in the content type (`application/x-protobuf; schema=outdoors`; the sealed link carries no
 *   other header, and an older phone passes over it).
 * - `GET /peer/contours/{z}/{x}/{y}.pbf?key=<derived key>`: a contour tile, only when [derivedKey] here equals `key`
 *   (same contour version, units, tile size, interval and DEM content by SHA-256), else 409. Used by the derived-tile
 *   measurement (`POST /share/peers/bench`), not by the map: see docs/PLANNING.md › Sync, peer sources.
 * - `GET /live/info`: a tiny answer for the fetcher's reachability probe; `GET /version` is 404 (unversioned keys).
 * - `POST /peer/hello` (JSON `{"device", "name"}`): who is fetching, for the counters.
 * Every request names its sender with `by=<device id prefix>`; [json] counts requests, bytes, blocks and tiles per sender,
 * which the Share screen shows ("who is fetching and how much").
 */
class PeerServe(private val app: DystopoApp, private val publisher: () -> Map<String, Any?>) {
    class Fetcher(val id: String) {
        @Volatile var name: String? = null
        val requests = AtomicLong()
        val bytes = AtomicLong()
        val tiles = AtomicLong()
        /** T586: the blocks begun, and the bytes of blocks sent. */
        val blocks = AtomicLong()
        val blockBytes = AtomicLong()

        /** T586: its app is from before the blocks: it cannot get maps from this phone; null while it has not asked. */
        @Volatile var older: Boolean? = null
        @Volatile var firstAt = System.currentTimeMillis()
        @Volatile var lastAt = 0L
        @Volatile var lastWhat: String? = null

        fun json(): Map<String, Any?> = linkedMapOf(
            "id" to id, "name" to name, "requests" to requests.get(), "bytes" to bytes.get(), "tiles" to tiles.get(),
            "blocks" to blocks.get(), "blockBytes" to blockBytes.get(), "older" to older, "firstAt" to firstAt, "lastAt" to lastAt, "lastWhat" to lastWhat,
        )
    }

    private val fetchers = ConcurrentHashMap<String, Fetcher>()
    val requests = AtomicLong()
    val bytesOut = AtomicLong()

    /** T586: the areas as they are shared. */
    private val shelf = PeerShelf({ OnlineService.get(app).blocks }, Areas::all, givenUp = { MapFiles.files.isGivenUp(it) })

    fun handle(r: Request): Response? {
        requests.incrementAndGet()
        val by = r.query["by"]?.takeIf { ID.matches(it) } ?: "unknown"
        val f = fetchers.getOrPut(by) { Fetcher(by) }
        f.requests.incrementAndGet()
        f.lastAt = System.currentTimeMillis()
        val reply = try {
            route(r, f)
        } catch (e: Exception) {
            Log.w(TAG, "peer ${r.path} failed", e)
            Response.json(mapOf("error" to "${e.javaClass.simpleName}: ${e.message}"), 500)
        } ?: return null
        f.bytes.addAndGet(reply.body.size.toLong())
        bytesOut.addAndGet(reply.body.size.toLong())
        return reply
    }

    private fun route(r: Request, f: Fetcher): Response? {
        val p = r.path
        return when {
            r.method == "POST" && p == "/peer/hello" -> {
                val m = runCatching { MiniJson.parseObject(r.body.decodeToString()) }.getOrNull().orEmpty()
                f.name = (m["name"] as? String)?.take(60)
                Response.json(publisher() + mapOf("ok" to true))
            }
            p == "/peer/catalog" -> { // T586: only an older app asks; without this answer it would not use this phone's tiles either
                f.older = true
                Response.json(PackCatalog(PackCatalog.VERSION, java.time.Instant.now().toString(), emptyList(), publisher()).json())
            }
            p == "/peer/areas" || p.startsWith("/peer/areas/") -> areas(p, r.query, f)
            p.startsWith("/peer/contours/") -> contour(p.removePrefix("/peer/contours/"), r.query["key"], f)
            p == "/live/info" -> Response.json(mapOf("peer" to true) + publisher())
            p.startsWith("/dem/") || p.startsWith("/osm/") -> tile(p, f)
            else -> null
        }
    }

    /**
     * T586: `/peer/areas...`: this phone's areas and their blocks for an app that takes blocks. One that does not say so is older: it gets one row that is
     * the sentence, whose Get is refused with the sentence again, and an empty catalog; tiles for its map go on as before.
     */
    private fun areas(p: String, q: Map<String, String>, f: Fetcher): Response {
        if (q["blocks"] == null) {
            f.older = true
            if (p == "/peer/areas") return Response.json(mapOf("publisher" to publisher(), "areas" to listOf(mapOf("id" to UPDATE_HERE, "name" to UPDATE_HERE, "kind" to "box"))))
            return Response.json(mapOf("error" to UPDATE_HERE), 404)
        }
        f.older = false
        if (p == "/peer/areas") return Response.json(mapOf("publisher" to publisher(), "blocks" to PeerBlocks.VERSION, "areas" to shelf.rows()))
        val parts = p.removePrefix("/peer/areas/").split('/')
        return when {
            parts.size == 2 && parts[1] == "blocks" -> {
                f.lastWhat = "a map area"
                shelf.blocks(parts[0])?.let { Response.json(it) } ?: Response.json(mapOf("error" to "no such area"), 404)
            }
            parts.size == 6 && parts[1] == "block" -> shelf.block(parts[0], parts[2], parts.drop(3).map { it.toIntOrNull() }, q) { n ->
                f.blockBytes.addAndGet(n.toLong())
                if ((q["from"]?.toLongOrNull() ?: 0L) == 0L) f.blocks.incrementAndGet()
                f.lastWhat = "a map area"
            }
            else -> Response.json(mapOf("error" to "not a part of an area"), 404)
        }
    }

    private fun tile(path: String, f: Fetcher): Response {
        val parts = path.trim('/').split('/')
        if (parts.size != 4) return Response.json(mapOf("error" to "not a tile"), 404)
        val route = parts[0]
        val z = parts[1].toIntOrNull()
        val x = parts[2].toIntOrNull()
        val y = parts[3].substringBefore('.').toIntOrNull()
        if (z == null || x == null || y == null || z !in 0..20) return Response.json(mapOf("error" to "not a tile"), 404)
        val packs = app.tiles.packs
        var schema = MapSchema.UNKNOWN // T564
        val bytes = when (route) {
            "dem" -> packs.demCandidates(z, x, y).firstNotNullOfOrNull { it.tile(z, x, y) }
            else -> packs.osmCandidates(z, x, y).firstNotNullOfOrNull { p ->
                p.tile(z, x, y)?.also { schema = schemaOfPack(packs.regions.firstOrNull { r -> r.osm === p }?.osmCoverage, z, x, y) }
            }
        } ?: run {
            val online = OnlineService.get(app)
            val ext = if (route == "dem") "png" else "pbf"
            val copies = Areas.keyPrefixes(route) + BothStores.any(route)
            online.heldReader.settled { copies.firstNotNullOfOrNull { c ->
                online.heldReader.read(c, z, x, y, ext)?.also { schema = online.heldReader.schema(c, z, x, y, ext) ?: MapSchema.UNKNOWN }
            } }
        } ?: return Response.json(mapOf("error" to "not on this phone"), 404)
        f.tiles.incrementAndGet()
        f.lastWhat = "$route tiles"
        return Response(200, if (route == "dem") "image/png" else tileType(schema), bytes)
    }

    private fun contour(zxy: String, key: String?, f: Fetcher): Response {
        val parts = zxy.substringBefore('.').split('/').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return Response.json(mapOf("error" to "not a tile"), 404)
        val (z, x, y) = parts
        val mine = derivedKey(app, z, x, y) ?: return Response.json(mapOf("error" to "no DEM pack here"), 404)
        if (key != mine) return Response.json(mapOf("error" to "derived key differs", "key" to mine), 409)
        val t0 = System.nanoTime()
        val tile = app.tiles.contourTile(z, x, y)
        val us = (System.nanoTime() - t0) / 1000
        f.tiles.incrementAndGet()
        f.lastWhat = "contour tiles"
        return Response(tile.status, "application/x-protobuf; us=$us", tile.body)
    }

    fun json(): Map<String, Any?> = linkedMapOf(
        "requests" to requests.get(), "bytesOut" to bytesOut.get(), "fetchers" to fetchers.values.sortedByDescending { it.lastAt }.map { it.json() },
    )

    companion object {
        const val TAG = "DystopoPeer"

        /** T586: what an older app shows of this phone, as a row of its list and in the refusal of that row's Get. */
        const val UPDATE_HERE = "Update Dystopo on this phone to get maps from the other one"

        /** The largest file range one sealed reply carries (the reply is sealed and opened in memory). */
        const val MAX_CHUNK = 4 shl 20

        private val ID = Regex("[0-9a-zA-Z_-]{1,40}")

        // T564
        private const val SCHEMA_PARAM = "schema="

        /** The content type of a map tile of [schema]. */
        internal fun tileType(schema: MapSchema): String = "application/x-protobuf" + if (schema == MapSchema.UNKNOWN) "" else "; $SCHEMA_PARAM${schema.key}"

        /** The schema a peer's [contentType] names ([tileType]), or null. */
        internal fun schemaIn(contentType: String): String? =
            contentType.split(';').drop(1).map { it.trim() }.firstOrNull { it.startsWith(SCHEMA_PARAM) }?.removePrefix(SCHEMA_PARAM)

        /** The schema of map tile z/x/y as the archive of [c] holds it: its profile's; unknown for a tile cut at its edge, and with no archive (the overview). */
        internal fun schemaOfPack(c: PackCoverage?, z: Int, x: Int, y: Int): MapSchema =
            if (c == null || !PackPrecedence.contains(c, z, x, y, PackRoleZooms.VECTOR)) MapSchema.UNKNOWN else CellSchemas.ofProfile(c.profile)
        // end T564

        /**
         * The full key of contour tile z/x/y on this phone: the contour cache directory (version, units, tile size,
         * interval) with the DEM archive named by its SHA-256 instead of the local file identity (which includes the
         * file's mtime, so it differs between two phones holding the same bytes). Null without a DEM pack there.
         */
        fun derivedKey(app: DystopoApp, z: Int, x: Int, y: Int): String? {
            val pack = app.tiles.packs.demFor(z, x, y, io.github.jasondorjeshort.dystopo.packs.PackRoleZooms.CONTOUR) ?: return null
            val manager = PackManager.get(app)
            val files = manager.catalog().firstOrNull { it.dem?.absolutePath == pack.file.absolutePath } ?: return null
            val sha = manager.catalogClient.installedNow(files).sha256[PackRole.DEM] ?: return null
            return app.tiles.contourDir(pack).substringBeforeLast('-') + "-sha" + sha.take(16)
        }
    }
}
