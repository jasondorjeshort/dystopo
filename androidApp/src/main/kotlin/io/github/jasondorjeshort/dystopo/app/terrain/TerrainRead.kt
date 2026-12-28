package io.github.jasondorjeshort.dystopo.app.terrain

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.HeldTile
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.online.OnlineTiles
import io.github.jasondorjeshort.dystopo.dem.EdgeBlend
import io.github.jasondorjeshort.dystopo.dem.ElevationGrid
import io.github.jasondorjeshort.dystopo.dem.ElevationSource
import io.github.jasondorjeshort.dystopo.dem.MergedTerrain
import io.github.jasondorjeshort.dystopo.dem.MergedTile
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid

/**
 * T340: the one terrain read for a chosen point that the Horizon view (`Gnss.sweep`), the Panorama (`PanoramaData`) and the
 * viewshed (`ViewshedSession`) share (T430: its members the source resolver's, `Holdings.resolve` for `TERRAIN`): [MergedTerrain]'s rule
 * (what the phone holds cell by cell, the deepest first, a coarser one where it ends, then the online source; T569: in each tile
 * the copy the map draws it from goes first, [HeldFirst]) over the downloaded areas and the maps [PackSet][io.github.jasondorjeshort.dystopo.app.PackSet]
 * opens, each through a small [DemPyramid] of its own, and the online DEM's own tiles ([onlinePyramid]: the map's fetcher,
 * so the same cache and the same Mobile data and session limit rules as the map's online tiles).
 *
 * A read holds the tile service it was opened on ([DystopoApp.leaseTiles]) until [close], so a map opening or closing
 * meanwhile does not close the archives under it. [epoch] names the maps open, the areas and whether the phone has a network, so a
 * view can tell that an answer it keeps was made before either changed.
 */
class TerrainRead private constructor(private val lease: AutoCloseable, val tiles: TileService, withOnline: Boolean) : AutoCloseable {
    private val pyramids = HashMap<String, DemPyramid>()
    @Volatile var tilesRead = 0
        private set
    @Volatile var bytesRead = 0L
        private set
    val tally = MergedTerrain.Tally()

    /** The online DEM, when a source is set and the caller asks for it. */
    val online: OnlineTiles? = if (withOnline) tiles.online else null

    // ---- T368: the areas' held cells, the setting and the network's stored range (ADR 0066 decisions 1 and 2) ----

    /**
     * T368: the online source ranked by its stored depth (`MergedTerrain`'s `onlineByDepth`, T354's input), ahead of a map only
     * where it stores deeper, under "More detail from online" ([io.github.jasondorjeshort.dystopo.app.online.OnlineDetail]); its
     * depth is the stored maximum (`DirectSources.maxZoom`, a server's `demMaxZoom`), not the URL range. Off, or no fetch
     * allowed now (offline, Mobile data, the session limit): last, as before. `GET /holdings` `readZoom` follows the same rule.
     */
    val onlineByDepth: Boolean = runCatching { OnlineTiles.aheadByDepth(online?.onlineMember()) }.getOrDefault(false)

    /** A pyramid of this read's own over one source's tiles, counted in [tilesRead] and [bytesRead]. */
    private fun pyramid(key: String, minZoom: Int, maxZoom: Int, tile: (Int, Int, Int) -> ByteArray?): DemPyramid = synchronized(pyramids) {
        pyramids.getOrPut(key) {
            DemPyramid(minZoom, maxZoom, TileService.demDecoder(), cacheTiles = 48) { z, x, y -> tile(z, x, y)?.also { b -> synchronized(this) { tilesRead++; bytesRead += b.size } } }
        }
    }

    private val maps: List<HeldMap> = HeldMap.of(tiles) { pk -> pyramid("map:${pk.file.path}", pk.header.minZoom, pk.header.maxZoom, pk::tile) }

    /** T572d: the shallowest zoom of any of [areas]. */
    private var areasFrom = OnlineTiles.DEM_MAX_ZOOM

    /**
     * T368, T569: each downloaded area as a member of its own (its box, its elevation zooms), by [Holdings.Holding.id], read from
     * the tiles it holds only ([TileService.heldDem]: never the network). Drawn whole ([ElevationSource.whole]), as the map draws it.
     */
    private val areas: Map<String, ElevationSource> = LinkedHashMap<String, ElevationSource>().apply {
        // The newer first, as the lookup names one of several that share a copy.
        for (a in runCatching { tiles.heldAreas() }.getOrDefault(emptyList()).sortedWith(compareBy({ -it.dateMs }, { it.name }))) {
            val s = a.dem ?: continue
            val box = s.bounds ?: continue
            val cells = a.cells
            areasFrom = minOf(areasFrom, s.minZoom)
            put(a.id, ElevationSource("${TerrainText.AREA_PREFIX}${a.name}", s.maxZoom, box, MergedTerrain.wholeTileReach(box, s.minZoom), a.dateMs, whole = true) { w ->
                pyramid(a.id, s.minZoom, s.maxZoom) { z, x, y -> if (cells != null && !cells(Holdings.Role.DEM, z, x, y)) null else tiles.heldDem(z, x, y) }.window(w.zoom, w.x0, w.y0, w.width, w.height)
            })
        }
    }

    /** The online source; T569: by the shallowest zoom of its tiles it may answer from ([HeldFirst]'s `finer`), one each. */
    private val networks = HashMap<Int, ElevationSource>()
    private fun network(from: Int): ElevationSource? = online?.let { o ->
        synchronized(networks) {
            networks.getOrPut(from) { ElevationSource(MergedTerrain.ONLINE, tiles.networkDemStored ?: OnlineTiles.DEM_MAX_ZOOM, null) { w -> onlinePyramid(o).window(w.zoom, w.x0, w.y0, w.width, w.height, from) } }
        }
    }
    private val network: ElevationSource? = network(0)
    // end T368

    val sources: List<ElevationSource> = MergedTerrain.order(maps.map { it.source } + areas.values + listOfNotNull(network), onlineByDepth)

    private val viewedFrom = HashMap<Int, ElevationSource>()

    /** T569: what goes first in each tile: the copy the map draws it from ([HeldFirst]). */
    private val first = HeldFirst(tiles.held, maps, areas, network ?: viewed(0), onlineByDepth, ::network, ::viewed, areasFrom)

    /**
     * T569: the tiles viewed earlier alone, for a read the network is no member of: the map draws them all the same; T572d: and ahead of a
     * coarser map where nothing may be fetched ahead of it. By the shallowest zoom it may answer from, one each.
     */
    private fun viewed(from: Int): ElevationSource? = tiles.online?.let { o ->
        synchronized(viewedFrom) {
            viewedFrom.getOrPut(from) {
                ElevationSource(MergedTerrain.ONLINE, OnlineTiles.DEM_MAX_ZOOM, null) { w ->
                    pyramid("viewed", o.demMinZoom, OnlineTiles.DEM_MAX_ZOOM) { z, x, y -> o.fetcher.cachedOnly("dem", "$z/$x/$y.png") }.window(w.zoom, w.x0, w.y0, w.width, w.height, from)
                }
            }
        }
    }

    /** T569: the picks worked out for the whole app before this read (`terrain.asked` gives those since). */
    private val picksBefore = tiles.picks.made.json()

    /** T532: asked before each online tile: true ends the read with a [java.util.concurrent.CancellationException] (nobody waits for it). */
    @Volatile var left: (() -> Boolean)? = null

    @Volatile private var onlinePyramid: DemPyramid? = null
    @Volatile var onlineTiles = 0
        private set
    @Volatile var onlineBytes = 0L // T368
        private set

    /** T572d: a tile came from the network, not the phone. */
    @Volatile private var fetched = false

    /**
     * The online DEM's tiles alone, from the fetcher (its cache first: what was viewed earlier and the tiles of an offline map
     * kept as tiles, then the network under the fetcher's rules). Not [OnlineTiles.pyramid], which answers a tile a map's box
     * overlaps from that map: the merged read asks the maps itself, and those cells would read as the online source's.
     */
    private fun onlinePyramid(o: OnlineTiles): DemPyramid = onlinePyramid ?: synchronized(this) {
        onlinePyramid ?: DemPyramid(o.demMinZoom, OnlineTiles.DEM_MAX_ZOOM, TileService.demDecoder(), cacheTiles = 48) { z, x, y ->
            if (left?.invoke() == true) throw java.util.concurrent.CancellationException("the read was left")
            if (z !in o.demMinZoom..OnlineTiles.DEM_MAX_ZOOM) null
            else (o.fetcher.get("dem", "$z/$x/$y.png") as? io.github.jasondorjeshort.dystopo.app.online.Fetch.Hit)?.also { if (!it.cached) fetched = true }?.bytes?.also { b -> synchronized(this) { onlineTiles++; onlineBytes += b.size; onlineZooms[z] = (onlineZooms[z] ?: 0) + 1 } } // T368: and their bytes; T425: their zooms
        }.also { onlinePyramid = it }
    }

    /** T425: the online source's tiles that answered, by zoom (offline: the tiles viewed earlier, at the zooms the map showed). */
    val onlineZooms = java.util.TreeMap<Int, Int>()

    /** T425: the latitude of the first window read (the cells' size in [answered]). */
    @Volatile private var lat: Double? = null

    /** [w] by the rule, counted in [tally]. */
    fun read(w: MercatorWindow): ElevationGrid {
        if (lat == null) lat = WebMercator.yToLat((w.y0 + w.height / 2.0) / w.tileSize, w.zoom)
        return MergedTerrain.read(w, sources, tally, onlineByDepth, first = first) // T368: the setting; T569: the pick
    }

    /** The zoom to read the windows round ([lat], [lon]) at, at most [cap]; null when nothing answers there ([HeldFirst.viewZoom]). */
    fun pointZoom(lat: Double, lon: Double, cap: Int): Int? =
        first.viewZoom(sources, lat, lon, cap, PointRule.viewedTo(runCatching { online?.onlineMember() }.getOrNull())) // T368, T569, T572d

    /** What answered so far, in the views' words and as JSON. */
    fun answered(): Answered {
        // T425: with no network the online source's cells are the tiles viewed earlier: named so, and coarse when the finest
        // zoom that answered has cells wider than [TerrainText.COARSE_CELL_M] (in flight the map is looked at from z6 to z10).
        val zooms = synchronized(this) { java.util.TreeMap(onlineZooms) }
        val viewed = !epoch.network && tally.online
        val cellM = if (viewed && zooms.isNotEmpty()) WebMercator.metersPerPixel(lat ?: 0.0, zooms.lastKey(), 256) else null
        return Answered(
            tally.maps, tally.online, tally.complete,
            tally.json() + linkedMapOf("tiles" to tilesRead, "bytes" to bytesRead, "asked" to asked(), "onlineAsked" to (online != null), "onlineByDepth" to onlineByDepth, "onlineTiles" to onlineTiles, "onlineBytes" to onlineBytes, "epoch" to epoch.json(),
                "onlineZooms" to zooms.mapKeys { it.key.toString() }, "viewedEarlier" to viewed, "viewedCellM" to cellM?.let { Math.round(it) }),
            viewed, cellM,
        )
    }

    /** T569: what the pick cost this read: the tiles asked about, T572d: the lookups at the door for them, and the time that took, and of it the blocks' picks worked out (whoever asked meanwhile). */
    private fun asked(): Map<String, Any?> {
        val now = tiles.picks.made.json()
        fun since(k: String) = (now[k] as Number).toDouble() - (picksBefore[k] as Number).toDouble()
        return linkedMapOf("tiles" to first.asked, "lookups" to first.looked, "ms" to Math.round(first.askedNs / 1e5) / 10.0, "picks" to since("count").toLong(), "picksMs" to Math.round(since("totalMs") * 10) / 10.0)
    }

    /** The epoch the read was opened in. */
    val epoch: Epoch = Companion.epoch()

    override fun close() {
        synchronized(pyramids) { pyramids.clear() }
        lease.close()
        if (fetched) PointRead.forget() // T572d: the point's own tile may be among them, and the readout keeps what it found for a while
    }

    /**
     * What a read took its cells from: [maps] the offline maps (by name, in the order they first gave cells), [online] the
     * online source, [complete] no cell left without data. [text] is the terrain line's "from the ..." part.
     */
    class Answered(val maps: List<String>, val online: Boolean, val complete: Boolean, val counts: Map<String, Any?>, val viewedEarlier: Boolean = false, val viewedCellM: Double? = null) {
        /**
         * T396: a downloaded area (`area:<name>`, [TerrainText.AREA_PREFIX]) reads "downloaded area", not "offline map". T425:
         * offline, the online source's cells read "map viewed earlier", with their coarseness ([TerrainText.viewed]).
         */
        val text: String? get() = maps.count { it.startsWith(TerrainText.AREA_PREFIX) }.let { a -> TerrainText.from(maps.size - a, online, a, if (viewedEarlier) TerrainText.viewed(viewedCellM) else null) }
        fun json(): Map<String, Any?> = linkedMapOf<String, Any?>("text" to text, "maps" to maps, "online" to online, "complete" to complete) + counts
    }

    companion object {
        /**
         * Opens a read on the tile service now published, its members the source resolver's for [purpose] (T430, ADR 0077
         * decision 3: `TERRAIN`, the maps, the areas' held cells, the cache and the online source whenever one is set). Every
         * caller reads online: the Horizon view, the Panorama and, since the owner's T396 ruling ("Read online", 2026-11-29;
         * ADR 0066's amendment), the viewshed; before T430 this said the viewshed read the offline maps alone.
         */
        fun open(purpose: io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose = io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose.TERRAIN): TerrainRead {
            val app = DystopoApp.instance
            val lease = app.leaseTiles()
            return try {
                val online = io.github.jasondorjeshort.dystopo.packs.Holdings.resolve(purpose, runCatching { app.tiles.online?.onlineMember() }.getOrNull()).network
                TerrainRead(lease, app.tiles, online)
            } catch (e: Throwable) {
                lease.close()
                throw e
            }
        }

        /**
         * The maps open and whether the phone has a network now: a kept answer made under another epoch may be stale (a map
         * opened or closed: any answer; the network came back: an answer with cells missing, or none). Not the fetcher's
         * generation: with the phone reading the sources itself it moved on every offline read (a local answer counts as
         * the source reachable), so a "none" was read again and again with no network.
         */
        fun epoch(): Epoch {
            val app = DystopoApp.instance
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - networkAt > 1_000) { // the views ask on every composition: the binder call at most once a second
                val was = network
                network = hasNetwork(app)
                networkAt = now
                // Back: the fetcher's backoff and failure memo from the offline reads would answer the read again with
                // "unavailable" for up to a minute, and that answer, made with a network, would be kept.
                if (network && !was) runCatching { app.tiles.online?.fetcher?.retryNow() }
            }
            // T358 (T352's follow-up): the source counts as reachable only with a network. Offline the fetcher's state moved to
            // `online` on a local answer (a cached tile, an area's cell), so an incomplete answer made a moment before read as
            // stale (`!reachable && now.reachable`) and the Panorama's place went stale between two reads offline.
            val reachable = network && app.tiles.online?.fetcher?.state == "online"
            return Epoch(System.identityHashCode(app.tiles.packs), network, reachable, AreaMark.now(), app.tiles.picks.rewritten)
        }

        /** T359: the one rule ([io.github.jasondorjeshort.dystopo.app.online.OnlineUi.hasNetwork]); none to ask reads no network. */
        private fun hasNetwork(app: DystopoApp): Boolean = io.github.jasondorjeshort.dystopo.app.online.OnlineUi.hasNetwork(app, orElse = false)

        @Volatile private var network = false
        @Volatile private var networkAt = Long.MIN_VALUE / 2
    }

    /**
     * [maps] the opened map set's identity, [network] whether the phone had a network, [reachable] whether the online source
     * answered lately (the fetcher's `online`: a read made in the minute after the network came back can meet its backoff);
     * T569: [areas] the downloaded areas ([AreaMark]), null while they are not read yet; [rewritten] the count of their tiles
     * stored again in place ([io.github.jasondorjeshort.dystopo.app.HeldPicks.rewritten]), looked at once no download runs.
     */
    data class Epoch(val maps: Int, val network: Boolean, val reachable: Boolean = network, val areas: List<AreaMark>? = null, val rewritten: Long = 0) {
        /** Whether an answer made under this epoch, [complete] or not, should be read again now ([now]). */
        fun stale(now: Epoch, complete: Boolean): Boolean =
            maps != now.maps || AreaMark.changed(areas, now.areas) || (rewritten != now.rewritten && now.areas?.any { it.running } != true) || (!complete && ((!network && now.network) || (!reachable && now.reachable)))

        fun json(): Map<String, Any?> = linkedMapOf("maps" to maps, "network" to network, "reachable" to reachable, "areas" to areas?.size, "rewritten" to rewritten)
    }

    /**
     * T569: one downloaded area as [Epoch] remembers it: [of] its shape, versions and state (not its name), [running] whether a pass over it runs (a download, an Update).
     * A kept view is read again once when an area is finished, stopped, removed or changed, wherever it lies; not for each tile
     * of a running download. Cheap, for the UI thread too: no pick is asked.
     */
    data class AreaMark(val id: String, val of: Any, val running: Boolean) {
        companion object {
            /** Whether an area of [was] or [now] that is not being downloaded now is another than it was. */
            fun changed(was: List<AreaMark>?, now: List<AreaMark>?): Boolean {
                if (was == null || now == null || was == now) return false
                val old = was.associateBy { it.id }
                val new = now.associateBy { it.id }
                return (old.keys + new.keys).any { id -> new[id]?.running != true && new[id] != old[id] }
            }

            /** [r] while the area [at] is at work. */
            internal fun of(r: io.github.jasondorjeshort.dystopo.app.areas.Areas.Record, at: String? = null) =
                AreaMark(r.id, listOf(r.area.copy(name = null), r.versions, r.state), io.github.jasondorjeshort.dystopo.app.areas.changing(r, at))

            /** The marks of a list while an area was at work: a pass that begins or ends need not change the list. */
            @Volatile private var last: Triple<List<Any>, String?, List<AreaMark>>? = null

            /** The areas now; the peak names kept for a view (each read adds one) and the routing rows hold no map. */
            internal fun now(): List<AreaMark>? = runCatching {
                val areas = io.github.jasondorjeshort.dystopo.app.areas.Areas
                if (!areas.isRead) return null
                val at = io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.at
                val all = areas.list
                last?.takeIf { it.first === all && it.second == at }?.third ?: all
                    .filter { it.pack == null && it.opaque == null && !areas.peakNames(it) && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.routingOnly(it) }
                    .map { of(it, at) }.also { last = Triple(all, at, it) }
            }.getOrNull()
        }
    }
}

/**
 * T569: an offline map's elevation as a source of [MergedTerrain], for the views' read and the point read alike: [id] its
 * [Holdings.Holding.id], [minZoom] its first zoom, [pyramid] its tiles, [wholeTiles] whether those its box cuts are whole all the
 * same ([Pack.wholeElevation]).
 */
class HeldMap(val id: String, val minZoom: Int, val pyramid: DemPyramid, val source: ElevationSource, val wholeTiles: Boolean = false) {
    /** [source] as it is asked in a tile its box cuts: with [wholeTiles] the whole tile, past the box too and with no fade. */
    val inCutTile: ElevationSource = if (wholeTiles) ElevationSource(source.name, source.maxZoom, source.bounds, source.reach, source.dateMs, whole = true, read = source.read) else source

    private val wide = HashMap<Int, ElevationSource>()

    /** T572d: [inCutTile] as its whole tile of zoom [z] has it, for ground past the box that no deeper one reaches. */
    fun wide(z: Int): ElevationSource = if (!wholeTiles || z >= source.maxZoom) inCutTile else synchronized(wide) {
        wide.getOrPut(z) { ElevationSource(source.name, z, source.bounds, source.reach, source.dateMs, whole = true, read = source.read) }
    }

    companion object {
        /** The open maps with elevation, each over [pyramidOf] its archive. */
        fun of(tiles: TileService, pyramidOf: (Pack) -> DemPyramid): List<HeldMap> = tiles.packs.regions.mapNotNull { r ->
            val h = (r.dem ?: return@mapNotNull null).header
            val box = PackBounds(h.minLon, h.minLat, h.maxLon, h.maxLat)
            val p = pyramidOf(r.dem)
            HeldMap(r.holding.id, h.minZoom, p, ElevationSource(r.name, h.maxZoom, box, MergedTerrain.wholeTileReach(box, h.minZoom), r.dateMs) { w -> p.window(w.zoom, w.x0, w.y0, w.width, w.height) }, r.dem.wholeElevation)
        }
    }
}

/**
 * T569 (ADR 0089 item 5, ADR 0077): the sources [MergedTerrain.read] asks first in an elevation tile, so the sky views stand on the
 * ground the map draws: what the door ([HeldTiles.at]) has first there, as `TileService.demTile` reads it. A downloaded area's
 * tile and a browsed one ([browsed], the online source, which reads its cache first) whole; a map's, or, across a finer map's edge,
 * all the maps meeting there in [MergedTerrain.order] ([MergedTile.joins]). T572d: a map that holds its edge tiles whole
 * ([HeldMap.wholeTiles]) has a tile its box cuts as any other, for the door and so for the drawing too, whatever was browsed there. One
 * case departs from the drawing: a map whose file may be cut at its box. There the map draws one tile, the browsed one, since the map's may
 * lack part of it; the views read cell by cell, so they need not give up the map's cells ([cut]).
 *
 * Where nothing has the tile itself, whoever has the nearest wider one (T572d: a map past its box too, by its whole tile that
 * reaches there). Before that one what was browsed deeper: the online source where no map lies, as the map asks it there, and with
 * [onlineByDepth] where it stores deeper ([finer]: none shallower than the zoom it is given, so offline a coarse tile viewed
 * earlier never goes before an area's or a map's); else, where nothing may be fetched ahead of the map, the tiles on the phone
 * alone ([kept], from the zoom given). With no [areas] given (the point read) [browsed] reads their tiles too, and the merge puts
 * the held cells by their depth. [areasFrom] is the shallowest zoom the areas may hold ([lowest]).
 * The answers are kept, so a read stands on one order throughout. Not on the UI thread.
 */
class HeldFirst(
    private val held: HeldTiles, private val maps: List<HeldMap>, private val areas: Map<String, ElevationSource>, private val browsed: ElevationSource?, private val onlineByDepth: Boolean,
    private val finer: (from: Int) -> ElevationSource? = { browsed }, private val kept: (from: Int) -> ElevationSource? = { null },
    private val areasFrom: Int = 0,
) : (Int, Int, Int) -> List<ElevationSource> {
    private val answers = object : LinkedHashMap<Long, List<ElevationSource>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<ElevationSource>>?) = size > KEEP
    }

    /** Tiles worked out so far, and the time that took. */
    @Volatile var asked = 0
        private set
    @Volatile var askedNs = 0L
        private set

    /** T572d: tiles looked up at the door for them: a tile that nothing holds itself takes one more for each zoom up. */
    val looked: Int get() = looks.get()
    private val looks = java.util.concurrent.atomic.AtomicInteger()

    override fun invoke(z: Int, x: Int, y: Int): List<ElevationSource> {
        val key = tileKey(z, x, y)
        synchronized(answers) { answers[key] }?.let { return it }
        val t0 = System.nanoTime()
        val l = of(z, x, y)
        synchronized(answers) {
            answers[key] = l
            asked++
            askedNs += System.nanoTime() - t0
        }
        return l
    }

    /** T572d: the zoom a view reads its windows round ([lat], [lon]) at, at most [cap] ([Holdings.pointZoom]); [viewedTo] as [Holdings.pointDepth] has it. */
    fun viewZoom(sources: List<ElevationSource>, lat: Double, lon: Double, cap: Int, viewedTo: Int = PointRule.MAX_ZOOM): Int? =
        MergedTerrain.pointZoom(sources, lat, lon, cap, onlineByDepth, with(PointRule) { held.depthAt(lat, lon, cap, deepestOver(maps, lat, lon), viewedTo) })

    /**
     * The maps whose file may be cut at its box, that store zoom [z] and whose box cuts the tile, in [MergedTerrain.order]: their cells
     * count inside the box, whatever is browsed there, which the map draws instead (the phone's own online tile below z12 has half
     * the detail, which took 22 m off a summit); a browsed tile fills what lies past the box.
     */
    fun cut(z: Int, x: Int, y: Int): List<ElevationSource> =
        MergedTerrain.order(maps.filter { !it.wholeTiles && z in it.minZoom..it.source.maxZoom && cuts(it, z, x, y) }.map { it.source })

    private fun cuts(m: HeldMap, z: Int, x: Int, y: Int): Boolean {
        val t = MergedTile.extent(z, x, y, margin = 0.0)
        return EdgeBlend.overlaps(m.source.bounds!!, t) && !EdgeBlend.within(t, m.source.bounds!!)
    }

    /**
     * T572d: how far up a tile is looked for: to the shallowest zoom of a map whose tiles reach this one, or of an area ([areasFrom]),
     * as far as the depth at a point is ([Holdings.pointDepth]). Not `HeldTiles.MAX_UP`: a z14 window past the box of a map from z8 met
     * its wide tile six zooms up in no view but those that read at z13.
     */
    private fun lowest(z: Int, x: Int, y: Int): Int {
        val t = MergedTile.extent(z, x, y, margin = 0.0)
        val map = maps.filter { EdgeBlend.overlaps(it.source.reach ?: it.source.bounds!!, t) }.minOfOrNull { it.minZoom } ?: z
        return minOf(z, map, if (areas.isEmpty()) z else areasFrom)
    }

    private fun of(z: Int, x: Int, y: Int): List<ElevationSource> {
        val ext = MergedTile.extent(z, x, y)
        val over by lazy { MergedTerrain.order(maps.filter { z >= it.minZoom - 1 && EdgeBlend.overlaps(it.source.bounds!!, ext) }.map { it.source }) }
        val past by lazy { MergedTile.extent(z, x, y, margin = 0.0).let { t -> over.none { EdgeBlend.overlaps(it.bounds!!, t) } } } // no map's box reaches the tile
        var viewed: Int? = null // the deepest wider tile browsed
        for (d in 0..z - lowest(z, x, y)) {
            looks.incrementAndGet()
            val t = held.find(Holdings.Role.DEM, z - d, x shr d, y shr d) ?: continue
            if (t.how == HeldTile.How.BROWSED || areas.isEmpty() && !t.ofMap) {
                if (d == 0 && browsed != null) return (if (t.how == HeldTile.How.BROWSED) cut(z, x, y) else emptyList()) + browsed
                if (viewed == null) viewed = t.z
                continue
            }
            val ahead = onlineByDepth && browsed != null && browsed.maxZoom > t.z
            fun before(online: Boolean) = if (d == 0) emptyList() else listOfNotNull((if (online) finer(t.z + 1) else null) ?: viewed?.let(kept))
            if (t.ofMap) {
                val its = maps.filter { it.id in t.holders }
                if (past) {
                    if (t.clipped || its.isEmpty()) continue // its file may hold nothing here: read last, as every margin
                    return before(online = true) + its.map { it.wide(t.z) }
                }
                // Over a map the network by depth is put in by the merge itself ([MergedTerrain.putFirst]).
                val wider = if (ahead) emptyList() else before(online = false)
                return wider + if (MergedTile.joins(over.map { it.bounds!! }, ext)) over else its.map { if (!t.clipped && cuts(it, z, x, y)) it.wide(t.z) else it.source }
            }
            val area = areas.entries.firstOrNull { it.key in t.holders }?.value ?: continue // several share one copy: the same ground
            return before(online = past || ahead) + area
        }
        return emptyList()
    }

    companion object {
        /** Tiles whose answer is kept: a view of 100 km reads some 250. */
        private const val KEEP = 1024

        internal fun tileKey(z: Int, x: Int, y: Int): Long = (z.toLong() shl 58) or (x.toLong() shl 29) or y.toLong()
    }
}

/**
 * T569: the held cells of zoom [depth] as the point read's source, answering windows from zoom [lowest] on; [read] gives a window.
 * [ElevationSource.whole], so that the pick is asked in every tile: over a map that covers it, too.
 */
internal fun heldCells(depth: Int, lowest: Int, read: (MercatorWindow) -> ElevationGrid?) =
    ElevationSource(MergedTerrain.ONLINE, depth, null, whole = true) { w -> if (w.zoom < lowest) null else read(w) }

/** T569: the composed read of [PointRead.pyramidAt]: [maps] and the held cells of [depths] ([read] by depth), in each tile what the map draws first. */
internal class ComposedCells(maps: List<ElevationSource>, depths: IntRange, private val found: FoundTiles, private val byMap: HeldFirst, read: (Int, MercatorWindow) -> ElevationGrid?) {
    private val cells = depths.map { d -> heldCells(d, d - PointRule.MEAN_ZOOMS) { w -> read(d, w) } }
    private val sources = maps + cells

    private fun first(z: Int, x: Int, y: Int): List<ElevationSource> {
        val t = found[z, x, y]
        if (t == null || t.ofMap) return byMap(z, x, y)
        return (if (t.browsed) byMap.cut(z, x, y) else emptyList()) + cells.filter { it.maxZoom >= z }.sortedByDescending { it.maxZoom }
    }

    fun read(w: MercatorWindow): ElevationGrid = MergedTerrain.read(w, sources, onlineByDepth = true, first = ::first)
}

/** T569: what the door has first in a tile, kept for the point read (no bytes): [ofMap], [clipped], [browsed] and [holders] as [HeldTile] says. */
internal class FoundTiles(private val held: HeldTiles) {
    inner class Found(t: HeldTile, private val z: Int, private val x: Int, private val y: Int) {
        val ofMap = t.ofMap
        val clipped = t.clipped
        val browsed = t.how == HeldTile.How.BROWSED
        val holders = t.holders

        /** T572d: what it is to the depth at a point in it. */
        val pointTile = PointRule.pointTile(t)
        val readable: Boolean by lazy { runCatching { held.find(Holdings.Role.DEM, z, x, y)?.bytes }.getOrNull() != null }
    }

    private val kept = object : LinkedHashMap<Long, Found?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Found?>?) = size > KEEP
    }

    /** Tiles looked up at the door so far. */
    @Volatile var asked = 0
        private set

    operator fun get(z: Int, x: Int, y: Int): Found? {
        val key = HeldFirst.tileKey(z, x, y)
        synchronized(kept) { if (key in kept) return kept[key] }
        val f = runCatching { held.find(Holdings.Role.DEM, z, x, y) }.getOrNull()?.let { Found(it, z, x, y) }
        synchronized(kept) { kept[key] = f; asked++ }
        return f
    }

    private companion object {
        const val KEEP = 512
    }
}

/**
 * T572d: what of the phone's own answers at one point: [zoom] the zoom read, the depth there (null: nothing), [held] the same where an area's or a viewed
 * tile answers, [map] the map whose tile does, [cut] whether a map's box cuts the held tile and its cells count at the point.
 */
internal class HeldPoint(val zoom: Int?, val held: Int?, val map: HeldMap?, val cut: Boolean)

/** T572d: [HeldPoint] at ([lat], [lon]) of [maps] and the tiles [found], by [Holdings.pointDepth]; [byMap] what the map draws a tile from. */
internal fun heldPoint(found: FoundTiles, byMap: HeldFirst, maps: List<HeldMap>, lat: Double, lon: Double): HeldPoint {
    fun at(z: Int) = found[z, WebMercator.lonToX(lon, z).toInt(), WebMercator.latToY(lat, z).toInt()]
    // An area's or a viewed tile that the index names and whose file is gone is none.
    val zoom = Holdings.pointDepth(PointRule.MAX_ZOOM, PointRule.deepestOver(maps, lat, lon)) { z -> at(z)?.takeIf { it.ofMap || it.readable }?.pointTile } ?: return HeldPoint(null, null, null, false)
    val t = at(zoom)
    // T569: at the maps' own depth the pick says whether an area's tile or a map's is the one drawn.
    if (t == null || t.ofMap || !t.readable) return HeldPoint(zoom, null, if (t?.ofMap == true && !t.clipped) maps.firstOrNull { it.id in t.holders } else null, false)
    val cut = t.browsed && byMap.cut(zoom, WebMercator.lonToX(lon, zoom).toInt(), WebMercator.latToY(lat, zoom).toInt()).any { PointRule.inside(it.bounds!!, lat, lon) }
    return HeldPoint(zoom, zoom, null, cut)
}

/** T340: the words of the merged read (ADR 0031: built in alpha, the owner adjusts them). */
object TerrainText {
    /** T425: cells wider than this (metres) read as coarse in [viewed] (z11 and coarser at mid latitudes). */
    const val COARSE_CELL_M = 50.0

    /**
     * T425: the online source's part with no network: "map viewed earlier", and "map viewed earlier, coarse" where its finest
     * cells are wider than [COARSE_CELL_M] (`GET /horizon` `horizon.terrain.viewedCellM` gives the size).
     */
    fun viewed(cellM: Double?): String {
        if (cellM == null || cellM <= COARSE_CELL_M) return "map viewed earlier"
        return "map viewed earlier, coarse"
    }

    /** T396: the merged read's name for a downloaded area's cells (`TerrainRead`'s area members: `area:<name>`). */
    const val AREA_PREFIX = "area:"

    /**
     * The terrain line's source after "from the": "offline map", "2 offline maps", "online source", "offline map and the online
     * source". T396: [areas] the downloaded areas among the sources (not counted in [maps]): "downloaded area", "2 downloaded
     * areas", "offline map and the downloaded area", "offline map, the downloaded area and the online source".
     */
    fun from(maps: Int, online: Boolean, areas: Int = 0, viewed: String? = null): String? {
        val parts = listOfNotNull(
            when (maps) { 0 -> null; 1 -> "offline map"; else -> "$maps offline maps" },
            when (areas) { 0 -> null; 1 -> "downloaded area"; else -> "$areas downloaded areas" },
            (viewed ?: "online source").takeIf { online }, // T425: offline, [viewed]
        )
        if (parts.isEmpty()) return null
        val named = parts.mapIndexed { i, p -> if (i == 0) p else "the $p" }
        return if (named.size == 1) named[0] else named.dropLast(1).joinToString(", ") + " and " + named.last()
    }
}

// ---- T358: one point's elevation, held only or held now with the fetch behind (ADR 0066 build task 4) ----

/**
 * T358 (ADR 0066 decision 3; proposal 0066's Question (a), the owner's answer): the one read of one point's elevation that
 * every point reader takes, by the map's rule. Everything the phone holds is ranked by stored depth at the point, whatever
 * any setting says: the offline maps (deepest first, T357's blend within
 * [io.github.jasondorjeshort.dystopo.dem.EdgeBlend.BAND_M] inside a finer map's edge, as the map's edge tiles), and the held
 * cells ([TileService.heldDem]: the tile cache and the downloaded areas' cells), ranked by the zoom a cell is held at; T569:
 * between an area's tile and a map's of one zoom the pick decides ([HeldFirst]). Neither mode waits for the network:
 * - [Mode.HELD]: what the phone holds; nothing is started. The terrain-aided position estimate, the ground under each
 *   aircraft and a dropped waypoint (`Trips.elevationAt`, `Trips.elevation()`).
 * - [Mode.BEHIND]: the held answer at once, and where the network stores deeper than what answered (under "More detail from
 *   online", a fetch allowed now) or nothing is held there, the point's elevation tile at the network's stored depth is
 *   fetched behind ([PointRule.behindZoom]) through T368's queue ([OnlineTiles.fetchBehind]: one fetch per tile while it is
 *   in flight or landed, a failed one asked again by a later read), so a later read has it. The readout, the pressure card,
 *   the long-press card and the route tools.
 *
 * T572d: the zoom read is the depth at the point by the one rule, [Holdings.pointDepth]: past a map's box that of the map's tile that
 * reaches there, never the map's deepest, unless a deeper tile was viewed there; the answer names it.
 *
 * What answers at a point is worked out once per z15 tile and kept until a fetch behind lands, a view has fetched tiles, the
 * maps change, or [HERE_MS] passes. [pyramidAt] composes the same sources into a pyramid for the readers that sweep an area around a point
 * (the long-press card's sun and sight line, the way down, the route's exposure, shade and start time).
 */
object PointRead {
    enum class Mode(val code: String) { HELD("held"), BEHIND("behind") }

    /**
     * One read: [elevationM] (NaN for none), [source] the map's name, `cache` (the tile cache: fetched, viewed earlier or an
     * area's pinned version) or `area` (an area's own cell), [zoom] the zoom read at, [heldZoom] the held cell's zoom where
     * one is deeper than the maps, [behind] what was done about the network (`asked z/x/y`, or why not: `held` nothing
     * deeper, `off` the setting, `notAllowed`, `noSource`, `launch`), null in [Mode.HELD]; [ms] the read's time.
     */
    class Answer(val elevationM: Double, val source: String?, val zoom: Int?, val heldZoom: Int?, val behind: String?, val ms: Double) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "elevationM" to elevationM.takeIf { it.isFinite() }?.let { Math.round(it * 10) / 10.0 }, "source" to source, "zoom" to zoom,
            "heldZoom" to heldZoom, "behind" to behind, "ms" to Math.round(ms * 100) / 100.0,
        )
    }

    /**
     * What answers at one point: [sources] in any order, [zoom] the read's, [held] the held cells' zoom, [label]
     * theirs, [first] what the pick has first in a tile. [fast] is the one source that answers alone where no edge's blend reaches (the held cells, or the first map by
     * the rule when the point is [FAST_INSIDE_M] inside its box, [fastBox]), read as `DemElevation` reads a pyramid: the same
     * value as the merged read there, without its window (the position estimate reads thousands of points a step).
     */
    private class Here(val sources: List<ElevationSource>, val first: (Int, Int, Int) -> List<ElevationSource>, val zoom: Int?, val held: Int?, val label: String?, val fast: DemPyramid?, val fastName: String?, val fastBox: PackBounds?)

    /** One state of what the phone holds: the tile service, its maps, the fetches landed; the held pyramids and the points worked out. */
    private class Gen(val tiles: TileService, val packs: Any, val landed: Long, val at: Long) {
        val heldMaps: List<HeldMap> = HeldMap.of(tiles) { pk ->
            synchronized(mapPyramids) { mapPyramids.getOrPut(pk) { DemPyramid(pk.header.minZoom, pk.header.maxZoom, TileService.demDecoder(), cacheTiles = 16) { z, x, y -> pk.tile(z, x, y) } } }
        }
        val maps: List<ElevationSource> = heldMaps.map { it.source }

        /** T569: the door's first tiles, each looked up once a generation. */
        val found = FoundTiles(tiles.held)

        /** T569: what the map draws a tile from: the maps, else the held cells of the tile's own zoom. */
        val first = HeldFirst(tiles.held, heldMaps, emptyMap(), ElevationSource(MergedTerrain.ONLINE, PointRule.MAX_ZOOM, null) { w -> heldPyramid(this, w.zoom).window(w.zoom, w.x0, w.y0, w.width, w.height) }, onlineByDepth = false, finer = { null })
        val minZoom: Int? = tiles.packs.demPacks.minOfOrNull { it.header.minZoom }
        val held = HashMap<Int, DemPyramid>()
        val here = object : LinkedHashMap<Long, Here>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Here>?) = size > HERE_KEEP
        }
        val composed = object : LinkedHashMap<String, DemPyramid>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DemPyramid>?) = size > COMPOSED_KEEP
        }
    }

    private val mapPyramids = java.util.WeakHashMap<io.github.jasondorjeshort.dystopo.app.Pack, DemPyramid>()
    @Volatile private var gen: Gen? = null

    // Counters for `GET /readout` › `ground` and `GET /readout/ground`.
    private val reads = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicLong>()
    private val asked: MutableSet<String> = java.util.Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > ASKED_KEEP
    })
    private val askedTotal = java.util.concurrent.atomic.AtomicLong()
    private val readNs = java.util.concurrent.ConcurrentHashMap<String, LongArray>() // per mode: reads, total ns, max ns
    @Volatile private var gens = 0L
    private val fastReads = java.util.concurrent.atomic.AtomicLong()
    /** The slowest read so far and its parts (working out what answers, the fetch behind's decision, the read itself). */
    @Volatile private var slowest: Map<String, Any?>? = null

    private fun ms(ns: Long) = Math.round(ns / 1e4) / 100.0

    private fun counter(k: String): java.util.concurrent.atomic.AtomicLong = reads.getOrPut(k) { java.util.concurrent.atomic.AtomicLong() }
    private fun bump(k: String) = counter(k).incrementAndGet()

    /** Reads since the generation's age was last looked at: the clock is read once in [AGE_EVERY] reads (a clock read costs a few microseconds). */
    private var sinceAge = 0
    /** Reads counted since the last timed one: a [Mode.HELD] read is timed once in [TIME_EVERY]; a [Mode.BEHIND] read (one a fix) always. */
    private var sinceTimed = 0

    private fun current(g: Gen?, tiles: TileService, landed: Long, now: Long): Gen? =
        g?.takeIf { it.tiles === tiles && it.packs === tiles.packs && it.landed == landed && now - it.at < HERE_MS }

    private fun gen(): Gen {
        val tiles = DystopoApp.instance.tiles
        val landed = io.github.jasondorjeshort.dystopo.app.online.BehindRefresh.dem.landedTotal
        gen?.takeIf { it.tiles === tiles && it.packs === tiles.packs && it.landed == landed && ++sinceAge < AGE_EVERY }?.let { return it }
        sinceAge = 0
        val now = android.os.SystemClock.elapsedRealtime()
        current(gen, tiles, landed, now)?.let { return it }
        return synchronized(this) { current(gen, tiles, landed, now) ?: Gen(tiles, tiles.packs, landed, now).also { gen = it; gens++ } }
    }

    /** T567: the next read looks again at what the phone holds: for a reader told that it changed, whose answer is kept ([HERE_MS] is for the others). */
    fun forget() {
        gen = null
    }

    /**
     * The held cells at zoom [depth] alone: a window at a shallower zoom is the mean of the [depth] cells under it (a reader
     * sweeping at z13 or z14 reads the z15 cells the readout reads, where they are held; the maps fill the rest), a deeper one
     * overzooms them.
     */
    private fun heldPyramid(g: Gen, depth: Int): DemPyramid = synchronized(g.held) {
        g.held.getOrPut(depth) {
            DemPyramid(depth, depth, TileService.demDecoder(), cacheTiles = 16) { z, x, y -> runCatching { g.tiles.heldDem(z, x, y) }.getOrNull() }
        }
    }

    /** What answers at ([lat], [lon]) in [g]: worked out once per z15 tile. */
    private fun here(g: Gen, lat: Double, lon: Double): Here {
        val tz = PointRule.MAX_ZOOM
        val key = (WebMercator.lonToX(lon, tz).toLong() shl 32) or (WebMercator.latToY(lat, tz).toLong() and 0xffffffffL)
        synchronized(g.here) { g.here[key] }?.let { return it }
        val p = heldPoint(g.found, g.first, g.heldMaps, lat, lon)
        val zoom = p.zoom
        val depth = p.held
        val label = depth?.let { hz -> if (g.tiles.online?.fetcher?.hasCached("dem", "$hz/${WebMercator.lonToX(lon, hz).toInt()}/${WebMercator.latToY(lat, hz).toInt()}.png") == true) "cache" else "area" }
        val cells = depth?.let { heldCells(it, it) { w -> heldPyramid(g, it).window(w.zoom, w.x0, w.y0, w.width, w.height) } }
        val sources = g.maps + listOfNotNull(cells)
        val first = g.first
        val h = when {
            depth != null && !p.cut -> Here(sources, first, zoom, depth, label, heldPyramid(g, depth), label, null)
            p.map != null && p.map.source.maxZoom == zoom -> Here(sources, first, zoom, null, label, p.map.pyramid, p.map.source.name, p.map.source.bounds)
            else -> Here(sources, first, zoom, depth, label, null, null, null)
        }
        synchronized(g.here) { g.here[key] = h }
        return h
    }

    /** ([lat], [lon])'s elevation by the rule; [tag] names the reader in the counters. Never waits for the network. */
    fun at(lat: Double, lon: Double, mode: Mode, tag: String = "other"): Answer = at(lat, lon, mode, tag, counter("${mode.code}.$tag"), timeIt = true)

    private fun at(lat: Double, lon: Double, mode: Mode, tag: String, count: java.util.concurrent.atomic.AtomicLong, timeIt: Boolean = false): Answer {
        count.incrementAndGet()
        val timed = timeIt || mode == Mode.BEHIND || ++sinceTimed >= TIME_EVERY
        if (!timed) return try { read(lat, lon, mode, null) } catch (e: Exception) { Answer(Double.NaN, null, null, null, "error: ${e.javaClass.simpleName}", 0.0) }
        if (mode != Mode.BEHIND) sinceTimed = 0
        val t0 = System.nanoTime()
        val st = LongArray(3)
        val a = try {
            read(lat, lon, mode, st)
        } catch (e: Exception) {
            Answer(Double.NaN, null, null, null, "error: ${e.javaClass.simpleName}", 0.0)
        }
        val ns = System.nanoTime() - t0
        readNs.compute(mode.code) { _, v -> (v ?: LongArray(3)).also { it[0]++; it[1] += ns; if (ns > it[2]) it[2] = ns } }
        if (ns > (slowest?.get("ns") as? Long ?: 0L)) slowest = linkedMapOf("ns" to ns, "ms" to ms(ns), "mode" to mode.code, "tag" to tag, "hereMs" to ms(st[0]), "behindMs" to ms(st[1]), "readMs" to ms(st[2]), "behind" to a.behind)
        return Answer(a.elevationM, a.source, a.zoom, a.heldZoom, a.behind, ns / 1e6)
    }

    private fun read(lat: Double, lon: Double, mode: Mode, st: LongArray? = null): Answer {
        var t = if (st != null) System.nanoTime() else 0L
        val g = gen()
        val h = here(g, lat, lon)
        if (st != null) { st[0] = System.nanoTime() - t; t = System.nanoTime() }
        val behind = if (mode == Mode.BEHIND) behind(g, lat, lon, h) else null
        if (st != null) { st[1] = System.nanoTime() - t; t = System.nanoTime() }
        val z = h.zoom ?: return Answer(Double.NaN, null, null, h.held, behind, 0.0)
        val fx = WebMercator.lonToX(lon, z) * 256 - 0.5
        val fy = WebMercator.latToY(lat, z) * 256 - 0.5
        val x0 = kotlin.math.floor(fx).toInt()
        val y0 = kotlin.math.floor(fy).toInt()
        val p = h.fast
        if (p != null && (h.fastBox == null || PointRule.insideM(h.fastBox, lat, lon) >= FAST_INSIDE_M)) {
            val e = PointRule.bilinear(p.elevation(z, x0, y0), p.elevation(z, x0 + 1, y0), p.elevation(z, x0, y0 + 1), p.elevation(z, x0 + 1, y0 + 1), fx - x0, fy - y0)
            if (!e.isNaN()) {
                if (st != null) st[2] = System.nanoTime() - t
                fastReads.incrementAndGet()
                return Answer(e, h.fastName, z, h.held, behind, 0.0)
            }
        }
        val tally = MergedTerrain.Tally()
        val v = MergedTerrain.read(MercatorWindow(z, x0, y0, 2, 2), h.sources, tally, onlineByDepth = true, first = h.first).values
        val e = PointRule.bilinear(v[0], v[1], v[2], v[3], fx - x0, fy - y0)
        val top = tally.cells.maxByOrNull { it.value }?.key
        if (st != null) st[2] = System.nanoTime() - t
        return Answer(e, if (top == MergedTerrain.ONLINE) h.label ?: "area" else top, z, h.held, behind, 0.0)
    }

    /** [Mode.BEHIND]: starts the fetch behind the point's tile where [PointRule.behindZoom] says so; what was done. */
    private fun behind(g: Gen, lat: Double, lon: Double, h: Here): String {
        val o = g.tiles.online ?: return "noSource"
        val m = o.onlineMember()
        val z = PointRule.behindZoom(h.zoom, m.demMaxZoom, m.detail, m.allowed)
            ?: return when { !m.allowed -> "notAllowed"; h.zoom != null && !m.detail -> "off"; else -> "held" }
        val refresh = io.github.jasondorjeshort.dystopo.app.online.BehindRefresh
        if (!refresh.launchLoaded && !DystopoApp.instance.map.fullyLoaded) return "launch" // the next read asks again
        val x = WebMercator.lonToX(lon, z).toInt()
        val y = WebMercator.latToY(lat, z).toInt()
        val path = "$z/$x/$y"
        if (synchronized(asked) { asked.add(path) }) askedTotal.incrementAndGet()
        o.fetchBehind(z, x, y, io.github.jasondorjeshort.dystopo.packs.Holdings.Role.DEM) // once per tile while in flight or landed
        return "asked $path"
    }

    /** A sampler over [at] in [mode] ([tag] in the counters): NaN where nothing answers. */
    fun sampler(mode: Mode, tag: String): io.github.jasondorjeshort.dystopo.routing.ElevationSampler {
        val count = counter("${mode.code}.$tag")
        return io.github.jasondorjeshort.dystopo.routing.ElevationSampler { lat, lon -> at(lat, lon, mode, tag, count).elevationM }
    }

    /** Whether anything could answer a point read: a map with elevation, a source set, or a finished tile area. */
    fun anything(): Boolean {
        val t = DystopoApp.instance.tiles
        return t.packs.demPacks.isNotEmpty() || t.online != null || runCatching { t.heldAreas() }.getOrDefault(emptyList()).isNotEmpty()
    }

    /**
     * What the phone holds composed into one pyramid by the map's rule, for the readers that sweep an area around a point (a sun
     * or a sight line over kilometres): the maps with T357's blend, and the held cells as one member per depth (each answers
     * the cells whose tile it holds at that depth, ranked by it, a shallower window the mean of its cells), so every cell takes
     * the deepest held there wherever the reader stands; up to the zoom a view reads round ([lat], [lon]), null where nothing is held
     * there. [Mode.BEHIND] fetches the point's tile behind as [at] does. Its first zoom is [PointRule.composedLow] (T395):
     * at least as shallow as the readers' coarse layer, so that layer is read from the sources at its own zoom (or one
     * zoom down from it, the mean of four composed tiles), never by averaging the point's zoom over 30 km.
     */
    fun pyramidAt(lat: Double, lon: Double, mode: Mode, tag: String = "area"): DemPyramid? {
        val g = gen()
        val h = here(g, lat, lon)
        bump("${mode.code}.$tag")
        if (mode == Mode.BEHIND) runCatching { behind(g, lat, lon, h) }
        // T572d: as deep as the maps the area may reach into, as the views' windows ([Holdings.pointZoom]).
        val top = MergedTerrain.pointZoom(g.maps, lat, lon, PointRule.MAX_ZOOM, held = h.zoom) ?: return null
        return synchronized(g.composed) {
            g.composed.getOrPut("$top") {
                val low = PointRule.composedLow(top, g.minZoom)
                val deeper = PointRule.heldDepths(g.maps.map { it.maxZoom })
                // T569: from the shallowest map's own depth: at equal depth the pick says whose tile it is, an area's or the map's.
                val composed = ComposedCells(g.maps, maxOf(0, deeper.first - 1)..deeper.last, g.found, g.first) { d, w -> heldPyramid(g, d).window(w.zoom, w.x0, w.y0, w.width, w.height) }
                DemPyramid(low, top, io.github.jasondorjeshort.dystopo.dem.RawElevations, cacheTiles = 16) { z, x, y ->
                    composed.read(MercatorWindow(z, x * 256, y * 256, 256, 256)).values
                        .takeUnless { v -> v.all { it.isNaN() } }?.let(io.github.jasondorjeshort.dystopo.dem.RawElevations::encode)
                }
            }
        }
    }

    /** The source at ([lat], [lon]) as [at] names it, read held (nothing started, not counted as a reader). */
    fun sourceAt(lat: Double, lon: Double): String? = runCatching { read(lat, lon, Mode.HELD).source }.getOrNull()

    /** `GET /readout` › `ground` and `GET /readout/ground`: the counters, and [here] read held (nothing started) when given. */
    fun json(here: Pair<Double, Double>? = null): Map<String, Any?> = linkedMapOf(
        "here" to here?.let { (la, lo) -> at(la, lo, Mode.HELD, "peek").json() },
        "reads" to reads.toSortedMap().mapValues { it.value.get() },
        "readMs" to readNs.mapValues { (_, v) -> linkedMapOf("timed" to v[0], "avg" to if (v[0] > 0) Math.round(v[1] / 1e4 / v[0]) / 100.0 else null, "max" to Math.round(v[2] / 1e4) / 100.0) },
        "tilesAsked" to askedTotal.get(), "generations" to gens, "fastReads" to fastReads.get(), "slowest" to slowest?.minus("ns"),
    )

    /** How long what answers at a point is kept (a cell the cache gained since from the map's own fetches is seen after it). */
    const val HERE_MS = 30_000L

    /** How far inside the first map's box a point reads it alone: past T357's band ([io.github.jasondorjeshort.dystopo.dem.EdgeBlend.BAND_M], 300 m) and two cells. */
    const val FAST_INSIDE_M = 400.0
    private const val AGE_EVERY = 1024
    private const val TIME_EVERY = 64
    private const val HERE_KEEP = 256
    private const val COMPOSED_KEEP = 3
    private const val ASKED_KEEP = 4096
}

/** T358: the point read's pure rules (tested, `PointRuleTest`). */
object PointRule {
    /** The deepest elevation zoom a point is read at (`OnlineTiles.DEM_MAX_ZOOM`, `HeldTiles.MAX_DEM`). */
    const val MAX_ZOOM = 15

    /** How many zooms shallower than its own a held member of the composed pyramid still answers (the mean of 8 x 8 of its tiles at most). */
    const val MEAN_ZOOMS = 3

    /**
     * The depths of the composed pyramid's held members: every zoom deeper than the shallowest map's depth ([mapDepths]; z8 and
     * up without a map) to [MAX_ZOOM]. A held cell no deeper than every map at it ranks after them and fills only where they
     * have nothing.
     */
    fun heldDepths(mapDepths: List<Int>): IntRange = ((mapDepths.minOrNull() ?: 7) + 1).coerceAtMost(MAX_ZOOM)..MAX_ZOOM

    /**
     * T395 (issue #35): the composed pyramid's first zoom for a pyramid up to [top], with the maps' shallowest first zoom
     * [mapsMinZoom] (null: no map). The area readers read a fine layer at most at `ShadeTiles.POINT_ZOOM` (14) and a coarse
     * one [io.github.jasondorjeshort.dystopo.dem.Horizon.COARSE_ZOOMS] below it, so from `top - COARSE_ZOOMS` the coarse
     * layer is read from the composed sources at its own zoom (top 14: z11) or the mean of four composed tiles one zoom
     * deeper (top 15: z11 from z12, where a held z15 member still answers: it refuses below `d - MEAN_ZOOMS`). Before T395 it
     * was the maps' first zoom alone, so with no map (or a map from z15) the pyramid began at the point's zoom and the coarse
     * layer averaged a gigabyte of it. A map shallower than that keeps the pyramid starting at its first zoom, as before.
     */
    fun composedLow(top: Int, mapsMinZoom: Int?): Int =
        minOf(mapsMinZoom ?: top, top - io.github.jasondorjeshort.dystopo.dem.Horizon.COARSE_ZOOMS).coerceIn(0, top)

    /** T572d: what the door's first tile [t] is to [Holdings.pointDepth]. */
    fun pointTile(t: HeldTile): Holdings.PointTile = when {
        t.how == HeldTile.How.BROWSED -> Holdings.PointTile.VIEWED
        t.clipped -> Holdings.PointTile.CUT
        t.ofMap -> Holdings.PointTile.MAP
        else -> Holdings.PointTile.AREA
    }

    /** T572d: whether [box] holds ([lat], [lon]). */
    fun inside(box: PackBounds, lat: Double, lon: Double): Boolean = lon in box.minLon..box.maxLon && lat in box.minLat..box.maxLat

    /** T572d: the depth of the deepest of [maps] whose box holds the point; null: none does. */
    fun deepestOver(maps: List<HeldMap>, lat: Double, lon: Double): Int? = maps.filter { inside(it.source.bounds!!, lat, lon) }.maxOfOrNull { it.source.maxZoom }

    /** T572d: [Holdings.pointDepth] at ([lat], [lon]) as this door has it, nothing read. */
    fun HeldTiles.depthAt(lat: Double, lon: Double, cap: Int, inBox: Int?, viewedTo: Int): Int? =
        Holdings.pointDepth(cap, inBox, viewedTo) { z -> find(Holdings.Role.DEM, z, WebMercator.lonToX(lon, z).toInt(), WebMercator.latToY(lat, z).toInt())?.let(::pointTile) }

    /** T572d: the deepest zoom a viewed tile counts at for a view's windows: what [online] stores while it may be asked. */
    fun viewedTo(online: Holdings.Online?): Int = online?.takeIf { it.allowed }?.demMaxZoom ?: MAX_ZOOM

    /**
     * The zoom of the point's tile to fetch behind a read that answered at [heldZoom] (null: nothing held there), or null:
     * none when no fetch may run now ([allowed]) or the source stores nothing ([networkStored]); where nothing is held, the
     * network's tile, as the map's tiles ask the network there whatever the setting; where something is, only under the
     * setting ([detail]) and where the network stores deeper (T368's `NetworkAhead`).
     */
    fun behindZoom(heldZoom: Int?, networkStored: Int?, detail: Boolean, allowed: Boolean): Int? {
        if (!allowed || networkStored == null) return null
        val z = minOf(networkStored, MAX_ZOOM)
        if (heldZoom == null) return z
        return z.takeIf { detail && it > heldZoom }
    }

    /** How far ([lat], [lon]) lies inside [box], in metres (negative outside); a rough measure, for the band's margin. */
    fun insideM(box: PackBounds, lat: Double, lon: Double): Double {
        val m = 111_320.0
        val dLat = minOf(lat - box.minLat, box.maxLat - lat) * m
        val dLon = minOf(lon - box.minLon, box.maxLon - lon) * m * kotlin.math.cos(Math.toRadians(lat))
        return minOf(dLat, dLon)
    }

    /** `DemElevation`'s bilinear sample of four cells ([tx], [ty] the fractions), the nearest one where any is missing. */
    fun bilinear(a: Float, b: Float, c: Float, d: Float, tx: Double, ty: Double): Double {
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) {
            return when {
                tx < 0.5 && ty < 0.5 -> a
                tx >= 0.5 && ty < 0.5 -> b
                tx < 0.5 -> c
                else -> d
            }.toDouble()
        }
        return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty
    }
}
// end T358
