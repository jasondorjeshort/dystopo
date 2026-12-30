package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.app.packs.PacksUi
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import kotlin.math.floor

/**
 * Debug routes for packs, the files behind the offline maps (registered with one line in [Routes]):
 * - T354 `GET /holdings[?z=&lat=&lon=]` (default: the camera's zoom and centre): ADR 0066's lookup ([Holdings]) at the
 *   point, for the vector tile at the zoom and the elevation tile one zoom deeper (`vector`, `dem`): `serves`, `servesKind`
 *   and `depth` (the holding that answers now and its stored maximum), `members` (every holding that answers the tile,
 *   T565b: the pick's order: `name`, `kind` map, area, cache or overview, `depth`, `holds` stores, synthesises or edge, `serves`,
 *   `chosen`, vector `profile`), `off` (the maps switched off that would), `network` (`storedMaxZoom`, `adds`: the deeper
 *   zoom the network would add, `ahead`: it would go ahead under More detail from online, not yet used by a tile path;
 *   `allowed`, `onlineDetail`, `notAllowedBecause`), `tilePathServes` (what the tile paths answer: the maps and the
 *   overview, or T356's area or cached tile that answers in their place), `pick` (T565b, ADR 0089 item 5: which copy of the
 *   tile's `block` every reader uses: `copy`, `step` `only`, `complete`, `deeper`, `rank`, `newer` or `key`, the step that put it
 *   over the next, `wantedDepth` the saved areas ask for there, `copies`, best first, each with its `holders`, `depth` complete
 *   by the tiles it holds, `tiles`, `rank`, `date` and whether it `holdsTile`, `id` and `generation`: when the answer last
 *   changed); `picks` (the generation of everything held, the picks kept, made with their times, the tiles drawn again; T620 `whole`: `WholeBlocks.json`); `overviewRule` (T341's answer for the vector tile, `GET /why`'s `online.vector`); `readZoom`
 *   (the zoom the sky views read the point at; T368: the network's stored zoom where it goes ahead under More detail from
 *   online with a fetch allowed, as `TerrainRead` reads; T572d: no coarser than what the phone holds at the point,
 *   `Holdings.pointDepth`), `mapReadZoom` (T368: the maps' own); `holdings` (every input: `name`, `kind`, `vector` and `dem` zooms and box,
 *   `profile`, `chosen`, `off`); `online` (the online member: `vectorMaxZoom`, `demMaxZoom` stored, `allowed`,
 *   `onlineDetail`, `notAllowedBecause`; null with no source set). `GET /why`'s `maps` and `online.vector` read the same answer.
 * - `GET /packs`: every pack on the device (name, bounds, zooms, bytes, attribution, per-archive
 *   header facts) and which one is active. T352: `notOpened`, each archive the last open left closed (`pack`, `archive`
 *   `dem` or `osm`, `file`, `reason`: the exception or `short: <bytes> of <expected> bytes`, `dropped`: the whole pack left
 *   out), also one logcat line `PackSet.open: ...` under the tag `Dystopo` at each open.
 *   T342: each pack's `off` ("Use on this phone" off: left closed, never in `notOpened`; `POST /areas/rows/off`).
 * - `POST /packs/activate?name=`: switch packs; the camera moves to the pack's bounds.
 * - `POST /packs/download?url=[&name=][&activate=true]`: start (or resume) downloading a pack pair from
 *   a static host; `url` names `<name>-dem.pmtiles`, `<name>-outdoors.pmtiles` or the `<name>` prefix.
 * - `GET /packs/download`: download progress (bytes, percent, rate, resume offsets, HTTP responses); T222: `freeBytes` (usable now, or the figure below; the check itself also counts cached files the system would clear), and per job
 *   what its row says: `word` (`waiting`, `downloading`, `paused`, `stopped`), `sentence`, `actions` (their labels), `failure`
 *   (`connection`, `server`, `notFound`, `damaged`, `refused`, `build`, `space`, `other`), `shortBytes`, `resumedAtLaunch`; `error` stays the raw text.
 * - `POST /packs/download/retry?name=` (T222): Retry and Resume now: a stopped or paused job runs again from its part files.
 * - `POST /packs/region/retry` (T222): the same for the region job, which builds again when it stopped before its download.
 * - `POST /packs/download/free?bytes=` (T222): a figure for the free space, for the free-space check; without `bytes`, the phone's own again.
 * - `DELETE /packs/{name}` (or `POST /packs/delete?name=`): delete a pack, cancelling its download.
 * - `POST /packs/ui?show=true|false[&catalog=1|0][&fold=1|0][&full=1][&detail=]`: open or close the Offline maps list (T235,
 *   ADR 0056 B1b: the one list, the same as `POST /areas/ui`; for screenshots); `catalog=1` opens the fold "More ways to add a
 *   map" and its "From server" section (the list at its lower height, catalog outlines on the map, camera fitted to them);
 *   `fold=1|0` opens or closes the fold alone; `full=1` is the "Full list" action (the full height, the catalog closed). T222:
 *   `detail=cat:<id>` opens a catalog row's detail and `pack:<name>` (or `job:<name>`) or `area:<id>` a row of the list, as a tap
 *   on it does (empty: none). Answers `visible`, `detail`, `rowDetail` (the list's open rows), `catalogOpen`, `foldOpen` (null:
 *   open while the list is empty), `height` (`full` or `lower`), `firstVisibleItem` and `localRows` (every row of the list).
 *
 * T53, the server's pack catalog (`GET /catalog` on the server set in `/settings?server=`):
 * - `GET /packs/catalog[?refresh=1][&server=]`: the catalog with each pack's status on this device
 *   (`available`, `checking` while the installed files are hashed, `installed`, `update`, `downloading`),
 *   installed hashes, download progress, and the map overlay state (`overlay.outlines`).
 * - `POST /packs/catalog/download?id=[&activate=true]`: download a catalog pack; every archive's SHA-256 is
 *   checked against the catalog before the pack is used (a mismatch fails the job with `hash mismatch`).
 * - `POST /packs/catalog/refresh[?server=]` (T57): fetch the catalog again now (the open "From server" section
 *   reloads too); JSON as `GET /packs/catalog`.
 * - `GET /packs/update`: installed packs whose catalog content hash differs (fresh catalog).
 * - `POST /packs/update?name=`: update one: only the changed archives are downloaded and verified, then
 *   swapped in while the pack is closed.
 */
object PacksRoutes {
    private val packPath = Regex("^/packs/([^/]+)$")

    // ---- T354: GET /holdings, ADR 0066's lookup at a point ----

    /**
     * T354: the lookup's answer at ([lat], [lon]) and [zoom], which `GET /holdings` and `GET /why` both report (one answer,
     * two routes): the vector tile at the map's zoom and the elevation tile one zoom deeper (`GET /why`'s two tiles), each
     * over every holding ([vector], [dem]) and over the holdings the tile paths read today, the maps and the world overview
     * ([vectorNow], [demNow]: what `PackSet.osmFor` and `demFor` answer; T356 moves the tile paths onto the whole lookup);
     * [overviewRule] T341's rule for the vector tile ([Holdings.vectorTile], the tile path's at the overview's zooms) read
     * from the same answer; [readZoom] the zoom the sky views read the point's terrain at ([Holdings.readZoom], capped at
     * `ShadeTiles.POINT_ZOOM` as the Horizon view caps it; T368: with More detail from online on and a fetch allowed, the
     * online source's stored maximum counts beside the maps' and the deeper wins, as `TerrainRead` reads; T572d: no coarser than
     * the depth of what is held at the point; [mapReadZoom] the maps' alone).
     */
    class HoldingsHere(
        val zoom: Double, val lat: Double, val lon: Double, val holdings: List<Holdings.Holding>, val online: Holdings.Online?,
        val vector: Holdings.Here, val dem: Holdings.Here, val vectorNow: Holdings.Here, val demNow: Holdings.Here,
        val overviewRule: Holdings.Answer, val readZoom: Int?,
        /** T356: what the tile paths serve, the held cells deeper than the maps included (`TileService.held`); null: [vectorNow]'s and [demNow]'s. */
        val vectorPath: String? = null, val demPath: String? = null,
        /** T368: the zoom the maps alone would be read at (the map's own depth beside [readZoom], which counts the network ahead). */
        val mapReadZoom: Int? = readZoom,
        /** T565b: the pick of the block over each of the two tiles, as `GET /holdings` shows it. */
        val vectorPick: Map<String, Any?>? = null, val demPick: Map<String, Any?>? = null, val picks: Map<String, Any?>? = null,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "zoom" to zoom, "lat" to lat, "lon" to lon,
            "vector" to vector.json() + ("tilePathServes" to (vectorPath ?: vectorNow.serving?.holding?.name)) + ("pick" to vectorPick),
            "dem" to dem.json() + ("tilePathServes" to (demPath ?: demNow.serving?.holding?.name)) + ("pick" to demPick),
            "overviewRule" to overviewRule.json(), "readZoom" to readZoom, "mapReadZoom" to mapReadZoom,
            "holdings" to holdings.map { it.json() }, "online" to online?.json(), "picks" to picks,
        )
    }

    /** T565b: the pick of the block over tile [h], with the step named for the depth the saved areas want there. */
    private fun pickJson(app: DystopoApp, h: Holdings.Here): Map<String, Any?> {
        val picks = app.tiles.picks
        val key = HeldBlock.keyOver(h.role.layer, h.z, h.x, h.y)
        val areas = io.github.jasondorjeshort.dystopo.app.areas.Areas
        val asks = areas.list.filter { it.pack == null && it.opaque == null && it.pinned && !areas.peakNames(it) }.map { AreaAsk.of(it.area) }
        val wanted = if (asks.isEmpty()) null else Blocks.wanted(asks).depth(key)
        val b = picks.block(key)
        val step = HeldBlock.of(key, b.parts, wanted).step
        return linkedMapOf(
            "block" to key.toString(), "copy" to b.pick?.copy?.id, "step" to step?.key, "wantedDepth" to wanted,
            "copies" to b.parts.map { p ->
                linkedMapOf(
                    "copy" to p.copy.id, "holders" to p.holders.map { id -> picks.holdings.firstOrNull { it.id == id }?.name ?: id }, "depth" to p.copy.depth, "tiles" to p.tiles.count,
                    "rank" to p.copy.rank, "date" to java.time.Instant.ofEpochMilli(p.copy.dateMs).toString(), "holdsTile" to (h.z <= key.holds && p.tiles.has(BlockTiles.index(key, h.z, h.x, h.y))),
                )
            },
            "id" to "%08x".format(java.util.zip.CRC32().apply { update(b.id.toByteArray()) }.value), "generation" to picks.generationOf(key),
        )
    }

    /**
     * T354: everything the phone holds, as the lookup's inputs: the open maps and the world overview ([PackSet.holdings]), the
     * maps that are off and the finished tile areas (`Areas.lookupHoldings`), and the online tile cache (`cache`: a tile is
     * held where the fetcher's cache has it, `TileCache.contains` through [io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher.hasCached];
     * its depth the online source's stored maximum; absent with no source set, when nothing reads it); with the online member.
     */
    fun holdings(app: DystopoApp): Pair<List<Holdings.Holding>, Holdings.Online?> {
        val t = app.tiles
        val o = t.online
        val member = o?.onlineMember()
        val areas = runCatching { io.github.jasondorjeshort.dystopo.app.areas.Areas.lookupHoldings() }.getOrDefault(emptyList())
        val cache = if (o == null || member == null) null else Holdings.Holding(
            "cache", Holdings.Kind.CACHE, Holdings.Stored(0, member.storedMaxZoom), Holdings.Stored(0, member.demMaxZoom ?: OnlineTiles.DEM_MAX_ZOOM),
            VectorProfile.OPENMAPTILES,
            cells = { role, z, x, y -> if (role == Holdings.Role.VECTOR) o.fetcher.hasCached("osm", "$z/$x/$y.pbf") && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.covers(z, x, y) else o.fetcher.hasCached("dem", "$z/$x/$y.png") }, // T434
        )
        return (t.packs.holdings() + areas + listOfNotNull(cache)) to member
    }

    /** T354: [HoldingsHere] at ([lat], [lon]) and [zoom]. */
    fun holdingsHere(app: DystopoApp, zoom: Double, lat: Double, lon: Double): HoldingsHere {
        val (all, member) = holdings(app)
        val vz = floor(zoom).toInt().coerceAtLeast(0)
        val dz = (floor(zoom).toInt() + 1).coerceIn(0, OnlineTiles.DEM_MAX_ZOOM)
        val now = all.filter { !it.off && (it.kind == Holdings.Kind.MAP || it.kind == Holdings.Kind.OVERVIEW) }
        val picks = app.tiles.picks
        val vector = Holdings.point(Holdings.Role.VECTOR, lat, lon, vz, all, member, picks::block)
        val dem = Holdings.point(Holdings.Role.DEM, lat, lon, dz, all, member, picks::block)
        val vectorNow = Holdings.point(Holdings.Role.VECTOR, lat, lon, vz, now, member)
        val overview = all.firstOrNull { it.kind == Holdings.Kind.OVERVIEW }?.vector?.let { Holdings.Overview(it.minZoom, it.maxZoom) }
        val rule = Holdings.vectorTile(vz, vectorNow.serving?.holding?.kind == Holdings.Kind.MAP, overview, member, vector.members.any { it.holding.kind == Holdings.Kind.CACHE })
        return HoldingsHere(
            zoom, lat, lon, all, member, vector, dem, vectorNow,
            Holdings.point(Holdings.Role.DEM, lat, lon, dz, now, member), rule, Holdings.readZoom(all, member, lat, lon, ShadeTiles.POINT_ZOOM, onlineByDepth = io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.aheadByDepth(member), held = { inBox -> with(io.github.jasondorjeshort.dystopo.app.terrain.PointRule) { app.tiles.held.depthAt(lat, lon, ShadeTiles.POINT_ZOOM, inBox, viewedTo(member)) } }), // T368: TerrainRead's rule; T572d
            vector.let { h -> app.tiles.held.aheadDrawn(h.z, h.x, h.y)?.takeIf { it.bytes != null }?.let(app.tiles.held::nameOf) ?: "cache".takeIf { rule.serves == Holdings.Source.CACHE } }, // T356: and T341's kept tile at the overview's zooms
            dem.let { h -> app.tiles.held.ahead(Holdings.Role.DEM, h.z, h.x, h.y)?.takeIf { it.bytes != null }?.let(app.tiles.held::nameOf) }, // T356
            mapReadZoom = Holdings.readZoom(all, member, lat, lon, ShadeTiles.POINT_ZOOM), // T368: the maps' own
            vectorPick = pickJson(app, vector), demPick = pickJson(app, dem), picks = app.tiles.picksJson(),
        )
    }

    /** `GET /holdings[?z=&lat=&lon=]` (default: the camera's zoom and centre). */
    private fun holdingsRoute(app: DystopoApp, r: Request): Response {
        val cam = runCatching { app.map.onMain(5_000) { app.map.map?.cameraPosition } }.getOrNull()
        val z = r.query["z"]?.toDoubleOrNull() ?: cam?.zoom ?: return bad("no camera; give z, lat and lon")
        val lat = r.query["lat"]?.toDoubleOrNull() ?: cam?.target?.latitude ?: return bad("no camera; give lat")
        val lon = r.query["lon"]?.toDoubleOrNull() ?: cam?.target?.longitude ?: return bad("no camera; give lon")
        return Response.json(holdingsHere(app, z, lat, lon).json() + footprintsKey()) // T446b: `footprints`
    }
    // end T354

    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.method == "GET" && r.path == "/holdings") return holdingsRoute(app, r) // T354
        if (r.path != "/packs" && !r.path.startsWith("/packs/")) return null
        val m = PackManager.get(app)
        return try {
            when {
                r.method == "GET" && r.path == "/packs" -> Response.json(m.json() + ("notOpened" to app.tiles.packs.notOpened.map { it.json() })) // T352
                r.method == "POST" && r.path == "/packs/activate" -> Response.json(m.activate(r.query["name"] ?: return bad("name required")))
                r.method == "POST" && r.path == "/packs/download" -> {
                    val url = r.query["url"] ?: r.bodyText.trim().takeIf { it.startsWith("http") } ?: return bad("url required")
                    val job = m.downloads.start(url, r.query["name"], activate = r.query["activate"] == "true")
                    Response.json(job.json())
                }
                r.method == "GET" && r.path == "/packs/download" -> Response.json(m.downloads.json())
                r.method == "POST" && r.path == "/packs/download/retry" -> Response.json(m.downloads.retry(r.query["name"] ?: return bad("name required")).json()) // T222
                r.method == "POST" && r.path == "/packs/region/retry" -> Response.json(io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).region.retry()) // T222
                r.method == "POST" && r.path == "/packs/download/free" -> { // T222
                    m.downloads.freeOverride = r.query["bytes"]?.toLongOrNull()
                    Response.json(m.downloads.json())
                }
                r.method == "POST" && r.path == "/packs/delete" -> Response.json(m.delete(r.query["name"] ?: return bad("name required")))
                r.method == "POST" && r.path == "/packs/ui" -> {
                    val show = r.query["show"] != "false"
                    fun flag(k: String) = r.query[k]?.let { it == "1" || it == "true" }
                    val catalog = flag("catalog")
                    val fold = flag("fold")
                    val answer = app.map.onMain {
                        PacksUi.visible = show
                        if (catalog != null) PacksUi.catalogOpen = catalog
                        if (catalog == true) PacksUi.fitRequest++
                        if (fold != null) { PacksUi.foldOpen = fold; if (!fold) PacksUi.catalogOpen = false } // T235
                        if (flag("full") == true) { PacksUi.catalogOpen = false; PacksUi.lowered = false } // T235: "Full list"
                        r.query["detail"]?.let { d -> // T222; T235: a row of the one list opens as its tap does
                            val row = d.replace(Regex("^job:"), io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.PACK)
                            when {
                                d.isEmpty() -> { PacksUi.detail = null; io.github.jasondorjeshort.dystopo.app.areas.Areas.detailOpen = emptySet() }
                                d.startsWith("cat:") -> PacksUi.detail = d
                                row.startsWith(io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.AREA) -> io.github.jasondorjeshort.dystopo.app.areas.Areas.detailOpen += row.removePrefix(io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList.AREA)
                                else -> io.github.jasondorjeshort.dystopo.app.areas.Areas.detailOpen += row
                            }
                        }
                        linkedMapOf(
                            "visible" to show, "detail" to PacksUi.detail, "rowDetail" to io.github.jasondorjeshort.dystopo.app.areas.Areas.detailOpen.toList(),
                            "catalogOpen" to PacksUi.catalogOpen, "foldOpen" to PacksUi.foldOpen, "height" to (if (PacksUi.catalogOpen || PacksUi.lowered) "lower" else "full"),
                        )
                    }
                    Response.json(answer + mapOf("firstVisibleItem" to PacksUi.firstVisibleItem, "localRows" to PacksUi.localRows)) // T57
                }
                // T53: the server's catalog
                r.method == "GET" && r.path == "/packs/catalog" -> {
                    val c = m.catalogClient
                    val server = r.query["server"]
                    val error = runCatching {
                        if (r.query["refresh"] == "1" || server != null || c.catalog == null) c.refresh(server) else c.current()
                    }.exceptionOrNull()
                    val body = c.json()
                    Response.json(if (error != null) body + mapOf("error" to (error.message ?: error.javaClass.simpleName)) else body, if (error != null && c.catalog == null) 502 else 200)
                }
                r.method == "POST" && r.path == "/packs/catalog/refresh" -> { // T57
                    val c = m.catalogClient
                    val error = runCatching { c.refresh(r.query["server"]) }.exceptionOrNull()
                    app.map.onMain { PacksUi.catalogRefresh++ }
                    val body = c.json() + mapOf("refreshed" to (error == null), "fetchedAt" to c.fetchedAt)
                    Response.json(if (error != null) body + mapOf("error" to (error.message ?: error.javaClass.simpleName)) else body, if (error != null) 502 else 200)
                }
                r.method == "POST" && r.path == "/packs/catalog/download" -> {
                    val id = r.query["id"] ?: r.query["name"] ?: return bad("id required")
                    Response.json(m.catalogClient.download(id, activate = r.query["activate"] == "true").json())
                }
                r.method == "GET" && r.path == "/packs/update" -> {
                    val rows = m.catalogClient.updates()
                    Response.json(mapOf("count" to rows.size, "updates" to rows.map { it.json() }))
                }
                r.method == "POST" && r.path == "/packs/update" -> Response.json(m.catalogClient.update(r.query["name"] ?: return bad("name required")).json())
                r.method == "DELETE" -> packPath.matchEntire(r.path)?.let { Response.json(m.delete(it.groupValues[1])) } ?: Response.notFound()
                else -> Response.notFound()
            }
        } catch (e: NoSuchElementException) {
            Response.json(mapOf("error" to e.message), 404)
        } catch (e: IllegalArgumentException) {
            bad(e.message ?: "bad request")
        } catch (e: java.io.IOException) {
            Response.json(mapOf("error" to (e.message ?: e.javaClass.simpleName)), 502) // T53: the catalog server
        }
    }

    private fun bad(message: String) = Response.json(mapOf("error" to message), 400)

    // ---- T446b ----

    /**
     * T446b (ADR 0079 item 10): `GET /holdings`' `footprints`, each shipped footprint mask's date (the day of the catalogue
     * read it was built from) by mask id, so a holding can be told from the masks the gate reads; the gate's state and
     * skips are `GET /online/footprint-gate`'s.
     */
    private fun footprintsKey(): Map<String, Any?> =
        mapOf("footprints" to io.github.jasondorjeshort.dystopo.sources.elevation.SourceRank.footprintDates())
    // end T446b
}
