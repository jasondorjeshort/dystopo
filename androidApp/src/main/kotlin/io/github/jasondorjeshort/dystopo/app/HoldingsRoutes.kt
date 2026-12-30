package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.areas.AreaAsk
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.packs.HeldBlock
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.VectorProfile
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import kotlin.math.floor

/**
 * T354: what the phone holds at a point, for `GET /why`, the status chip and the debug route here (registered with one line in [Routes]):
 * - `GET /holdings[?z=&lat=&lon=]` (default: the camera's zoom and centre): ADR 0066's lookup ([Holdings]) at the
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
 */
object HoldingsRoutes {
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

    fun handle(app: DystopoApp, r: Request): Response? = if (r.method == "GET" && r.path == "/holdings") holdingsRoute(app, r) else null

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
