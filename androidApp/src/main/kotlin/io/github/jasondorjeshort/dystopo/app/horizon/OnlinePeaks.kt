package io.github.jasondorjeshort.dystopo.app.horizon

import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.firstrun.Screens
import io.github.jasondorjeshort.dystopo.app.online.DirectSources
import io.github.jasondorjeshort.dystopo.app.online.Fetch
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.areas.AreaLimit
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaPins
import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.areas.TilesItem
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * T403 (the owner, 2026-11-29: "Get them from openfreemap or osm, but cache for offline download"; ADR 0060's line "Peak names
 * for a view"): the peak names of a sky view read from the online map's vector tiles (its `mountain_peak` layer) where no offline
 * map and no downloaded area answers, as an **offline download the press starts**, kept like one.
 *
 * [HorizonData.readPeaksAt] reads the phone's own sources first (the open maps, the areas kept as tiles) and hands over the tiles
 * none of them answered ([read]'s `wanted`: [io.github.jasondorjeshort.dystopo.dem.Viewshed.readPeaks]' bands, z12 near and a
 * coarser zoom to the range: about 110 tiles at 30 km, 240 at 100 km). Here:
 * 1. Tiles the phone already holds in the online cache are taken without a request ([OnlineFetcher.cachedOnly]).
 * 2. Before any request, a read is refused with a sentence ([Refusal]) when no online source is in use, mobile data is off for
 *    it, the session's online data limit is reached (the read is counted in that limit: it does not run exempt as an area
 *    download does), the phone has no network, the public map source's cap per download (3,000 tiles) would be passed, or the
 *    space for downloads (Settings › Storage) is full. A refused read fetches and records nothing.
 * 3. The rest goes through the online fetcher as an area download's tiles do, inside [DirectSources.download] (so with no server
 *    set the public vector source's download permits apply: at most [PARALLEL] requests at once, the app's User-Agent), on
 *    [PARALLEL] threads; with no server set it stops at the source's 50 MB a download ([AreaLimit.directBytesReached]).
 * 4. Everything obtained is kept as an area kept as tiles ([Areas.Record], state `done`, pinned): its outline the disc of the
 *    range ([areaFor]: zooms from the coarsest band to z12, elevation capped at z0, so it claims no elevation tiles), its
 *    manifest the vector tiles it holds. It is listed in Offline maps and removed as any area is; the next press there finds its
 *    tiles through [HorizonData.inDoorOrder] and reads nothing, also offline. A second read at the same place and range adds its
 *    tiles to the same record (the area's id is its outline's).
 *
 * Only a press starts a read (the viewshed's, the Horizon view's while it shows); nothing here runs in the background or on a
 * timer. One read at a time ([read] is synchronized), so the views asking at once share the tiles the first one kept.
 *
 * T421 (ADR 0075, "Every holding listed"): the kept read's row sits under "Downloaded by the app" in Offline maps, named by the view
 * whose press kept it ([View], [nameFor]: "Seen from the Horizon view, 30 km around Liberty Cap"; a record named before T421, "Peak
 * names, ...", is shown by [titleOf]), its line saying what it holds ([holdsLine]), never "elevation to z0". The Panorama and the
 * Horizon view looking down reads no online names (it reads what the phone holds), so it keeps no read. T430 (ADR 0077): the
 * Panorama on the ground reads online names as the Horizon view does ([View.PANORAMA], "Seen from the Panorama, 100 km around ...").
 */
object OnlinePeaks {
    /** The public vector source's parallel requests for one download (its terms; [DirectSources.OFM_DOWNLOAD_PARALLEL]). */
    const val PARALLEL = DirectSources.OFM_DOWNLOAD_PARALLEL

    /** The finest zoom the peak read asks for ([io.github.jasondorjeshort.dystopo.dem.Viewshed.readPeaks]' near band). */
    const val MAX_ZOOM = 12

    /**
     * T403's fix round (a peak names row is no map): the cache route the kept tiles sit under (`<source>/peaks/z/x/y.pbf`), apart
     * from the map's `osm` tiles, so the map's lookup, its cache member and the chip's "viewed earlier" never see them; the
     * record's manifest names this route, so its pins, coverage and Remove find them.
     */
    const val ROUTE = "peaks"

    /** [HorizonData.PeakRead.kinds]' word for the names a kept online read gave. */
    const val KIND = "online"

    /** One vector tile the read wants. */
    data class Tile(val z: Int, val x: Int, val y: Int) {
        val path: String get() = "$z/$x/$y.pbf"
    }

    /** Why a read fetched nothing: [key] for the JSON and the tests, [clause] the sentence's reason (after "No peak names: "). */
    enum class Refusal(val key: String) {
        NO_SOURCE("noSource"), MOBILE_OFF("mobileDataOff"), LIMIT("limit"), OFFLINE("offline"), CAP("cap"), BUDGET("budget"), NO_ANSWER("noAnswer");

        fun clause(limitMb: Long = 0): String = when (this) {
            NO_SOURCE -> "no online map is in use. Set a server or let the phone read the sources in ${Screens.SETTINGS} › ${Screens.SOURCES}, or download an area here."
            MOBILE_OFF -> "mobile data is turned off for the online map in ${Screens.SETTINGS} › ${Screens.SOURCES}."
            LIMIT -> "the online data limit for this session${if (limitMb > 0) " ($limitMb MB)" else ""} is reached. Raise it in ${Screens.SETTINGS} › ${Screens.SOURCES}, or download an area here."
            OFFLINE -> "the phone is offline. Connect once and the names are kept on this phone for offline use, or download an area here."
            CAP -> "this view needs more map tiles than the public map source allows a download. Choose a shorter view range."
            BUDGET -> "the space for downloads is full. Remove a download or raise the space in ${Screens.SETTINGS} › Storage."
            NO_ANSWER -> "the online map did not answer. Try again in a minute."
        }
    }

    /**
     * Pure: the refusal before any request, in this order, or null when the read may go on. [direct] no server set (the public
     * sources, whose cap and limits apply); [sessionBytes] and [capBytes] the session's online data and its limit (direct only).
     */
    fun refusalOf(hasFetcher: Boolean, direct: Boolean, mobileOff: Boolean, sessionBytes: Long, capBytes: Long, hasNetwork: Boolean, tiles: Int, overBudget: Boolean): Refusal? = when {
        !hasFetcher -> Refusal.NO_SOURCE
        direct && mobileOff -> Refusal.MOBILE_OFF
        direct && sessionBytes >= capBytes -> Refusal.LIMIT
        !hasNetwork -> Refusal.OFFLINE
        direct && AreaLimit.overDirectCap(tiles.toLong()) -> Refusal.CAP
        overBudget -> Refusal.BUDGET
        else -> null
    }

    /**
     * What one read did: [wanted] the tiles no offline source answered, [fromCache] those the online cache held, [fetched] those
     * fetched now ([bytes]; [missing] the source has none), [failed] not fetched, [maxInFlight] the most requests at once (never
     * over [PARALLEL]), [stoppedAtCap] stopped at the public source's 50 MB, [refusal] why nothing was read, [area] and [name] the
     * record that keeps the tiles, [userAgent] the requests' (no server set), [direct] no server set.
     */
    class Result(
        val wanted: Int, val fromCache: Int, val fetched: Int, val missing: Int, val failed: Int, val bytes: Long, val maxInFlight: Int,
        val ms: Long, val refusal: Refusal?, val limitMb: Long, val area: String?, val name: String?, val keptTiles: Int, val userAgent: String?,
        val direct: Boolean, val stoppedAtCap: Boolean = false, val lastError: String? = null,
    ) {
        /** The sentence's reason ([Refusal.clause]), or null when the read was not refused. */
        val reason: String? get() = refusal?.clause(limitMb)

        fun json(): Map<String, Any?> = linkedMapOf(
            "wanted" to wanted, "fromCache" to fromCache, "fetched" to fetched, "missing" to missing, "failed" to failed, "bytes" to bytes,
            "maxInFlight" to maxInFlight, "parallel" to PARALLEL, "ms" to ms, "refusal" to refusal?.key, "reason" to reason,
            "area" to area, "name" to name, "keptTiles" to keptTiles, "userAgent" to userAgent, "direct" to direct,
            "stoppedAtCap" to stoppedAtCap, "lastError" to lastError,
        )
    }

    /** The last read (any view), for `GET /horizon` and the tests' reports. */
    @Volatile var last: Result? = null
        private set

    /** Reads since launch that asked the network (a refused or a cache-only read is not counted). */
    val networkReads = AtomicLong()

    /** Pure: the record's outline for a read at [lat], [lon] to [rangeM] from zoom [minZoom]: the disc, to z12, no elevation. */
    fun areaFor(lat: Double, lon: Double, rangeM: Double, minZoom: Int): AreaOfInterest {
        val lo = minZoom.coerceIn(0, MAX_ZOOM)
        return AreaOfInterest.around(AreaPoint(lat, lon), rangeM, lo, MAX_ZOOM).withZooms(lo, MAX_ZOOM, 0)
    }

    /** Pure: whether [a] is a kept peak read's outline ([areaFor]: to z12 with the elevation capped at z0, which no other path writes). */
    fun isPeakArea(a: AreaOfInterest): Boolean = a.maxZoom == MAX_ZOOM && a.demMaxZoom == 0

    /** Whether [r] keeps a peak read's tiles. */
    fun isPeakRecord(r: Areas.Record): Boolean = r.pack == null && r.opaque == null && isPeakArea(r.area)

    /**
     * T421 (ADR 0031: the owner adjusts the words): the sky view whose press keeps a read, by the start of its row's name. The
     * viewshed ("What can I see from here") is the kind ADR 0075 does not name; it reads online as the Horizon view does.
     */
    enum class View(val title: String) {
        HORIZON("Seen from the Horizon view"),
        VIEWSHED("What can I see from here"),
        /** T430 (ADR 0077): the Panorama reads online names as the Horizon view does. */
        PANORAMA("Seen from the Panorama"),
    }

    /** The start of a kept read's name before T421 (T403's), which [titleOf] shows in the new words. */
    const val OLD_PREFIX = "Peak names, "

    /** T421: how a read named before T421 is shown: which view kept it was not recorded. */
    const val OLD_TITLE = "Seen from the sky views"

    /**
     * Pure: the record's name as its Offline maps row shows it: "Seen from the Horizon view, 30 km around Liberty Cap" ([view]'s
     * words, T421; "Peak names, ..." before), or around the point's coordinates when it has no name ([range] the view's reach in the
     * user's units).
     */
    fun nameFor(view: View, label: String?, range: String, lat: Double, lon: Double): String =
        "${view.title}, $range around " + (label?.takeIf { it.isNotBlank() } ?: String.format(Locale.US, "%.4f, %.4f", lat, lon))

    /** Pure, T421: a kept read's row title: a name from before T421 ("Peak names, 30 km around ...") in the new words, else as kept. */
    fun titleOf(name: String): String = if (name.startsWith(OLD_PREFIX)) "$OLD_TITLE, " + name.removePrefix(OLD_PREFIX) else name

    /**
     * Pure, T421 (ADR 0075: "naming what they hold"): the row's line for a read kept from zoom [minZoom] to [MAX_ZOOM]: the names
     * of peaks with their heights and of towns, and no terrain (its elevation cap of z0 claims no elevation tiles).
     */
    fun holdsLine(minZoom: Int): String = "Peak names and heights, and town names, zooms $minZoom to $MAX_ZOOM; no terrain"

    /** T421: the row's line saying why the app keeps it. */
    const val KEPT_LINE = "Kept so the view names the peaks offline."

    /** Pure: [tiles] as rows per zoom (a manifest's [TilesItem] sets), added to [into] (a kept record's earlier tiles). */
    fun setsOf(tiles: Collection<Tile>, into: Map<Int, TileSet> = emptyMap()): Map<Int, TileSet> {
        val out = HashMap<Int, TileSet>()
        for ((z, s) in into) out.getOrPut(z) { TileSet(z) }.also { t -> s.forEachRow { y, x0, x1 -> t.addRow(y, x0, x1) } }
        for (t in tiles) out.getOrPut(t.z) { TileSet(t.z) }.add(t.x, t.y)
        return out
    }

    /**
     * T569, pure: [sets]' tiles kept under the copies [from] stored under [to] too, where it lacks them; the answer: each tile of
     * [from] that [to] now has, by copy (what may go: [unread]).
     */
    internal fun bringAlong(sets: Map<Int, TileSet>, from: List<String>, to: String, read: (String, Tile) -> ByteArray?, has: (String) -> Boolean, put: (String, ByteArray) -> Unit): List<Pair<String, Tile>> {
        val old = from.filter { it != to }
        val left = ArrayList<Pair<String, Tile>>()
        if (old.isNotEmpty()) for ((z, s) in sets) s.forEachRow { y, x0, x1 ->
            for (x in x0..x1) {
                val t = Tile(z, x, y)
                val key = "$to/${t.path}"
                if (!has(key)) old.firstNotNullOfOrNull { read(it, t) }?.let { put(key, it) }
                if (has(key)) for (c in old) if (has("$c/${t.path}")) left += c to t
            }
        }
        return left
    }

    /** T573c: the kept reads but [id]: the copies each is read from, and its tiles; of one whose manifest is gone every tile that its disc pins. */
    internal fun readsBut(id: String): List<Pair<Set<String>, Map<Int, TileSet>>> = readsOf(Areas.list.filter { it.id != id && isPeakRecord(it) })

    private fun readsOf(views: List<Areas.Record>): List<Pair<Set<String>, Map<Int, TileSet>>> = views
        .map { r -> Areas.copiesOf(r, ROUTE).toSet() to (Areas.manifest(r.id)?.tiles(ROUTE)?.tiles ?: AreaPins.cover(r.area)) }

    /** T573c: the copy and the tiles of the read under way, which finds some of them here and lists them only at its end. */
    @Volatile private var reading: Pair<Set<String>, Map<Int, TileSet>>? = null

    /** T573c: what stays of the names when the kept read [gone] goes: what the others hold ([viewsWithout]) and what one under way asks for. */
    internal fun heldWithout(gone: Areas.Record): List<Pair<Set<String>, Map<Int, TileSet>>> {
        val now = reading // before the list: a read that ends in between is then in one of them
        return readsOf(io.github.jasondorjeshort.dystopo.app.areas.viewsWithout(gone, Areas.list)) + listOfNotNull(now)
    }

    /** T569, pure: the keys of [left] that none of [others] (the other kept reads: their copies and their tiles) reads; none unless the row was [saved]: after a restart the old one would read them. */
    internal fun unread(left: List<Pair<String, Tile>>, others: List<Pair<Set<String>, Map<Int, TileSet>>>, saved: Boolean = true): List<String> =
        if (!saved) emptyList() else left.filter { (copy, t) -> others.none { (copies, tiles) -> copy in copies && tiles[t.z]?.contains(t.x, t.y) == true } }.map { (copy, t) -> "$copy/${t.path}" }

    private val app: DystopoApp get() = DystopoApp.instance

    /** The cache key prefix the kept tiles are written under: the fetcher's first source's, for [ROUTE]. */
    private fun keyPrefix(fetcher: OnlineFetcher): String = fetcher.sourceList.first().prefix(ROUTE)

    /** The view's reach as the viewshed's sheet says it ("30 km", "19 mi"), for the record's name. */
    private fun rangeText(rangeM: Double): String =
        io.github.jasondorjeshort.dystopo.app.viewshed.ViewshedText.range(Math.round(rangeM / 1000).toInt(), AppSettings.units)

    /**
     * The named feature (a peak, a saddle: T197's classes) within [HorizonData.FEATURE_PRESS_M] of the point in the z12 tile the
     * read just kept there, for the record's name when the press had none (no offline source knew the feature before the read).
     */
    private fun featureNear(fetcher: OnlineFetcher, lat: Double, lon: Double): String? = runCatching {
        val z = MAX_ZOOM
        val x = Math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.lonToX(lon, z)).toInt()
        val y = Math.floor(io.github.jasondorjeshort.dystopo.geo.WebMercator.latToY(lat, z)).toInt()
        val bytes = OnlineService.get(app).heldReader.read(keyPrefix(fetcher), z, x, y, "pbf") ?: return@runCatching null
        io.github.jasondorjeshort.dystopo.dem.Viewshed.readPeaks(
            { tz, tx, ty -> if (tz == z && tx == x && ty == y) bytes else null }, lat, lon, HorizonData.FEATURE_PRESS_M, z,
            io.github.jasondorjeshort.dystopo.dem.Viewshed.KNOWN_HEIGHT_CLASSES,
        ).minByOrNull { io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, it.lat, it.lon) }?.name
    }.getOrNull()

    /**
     * Reads [wanted] (the tiles no offline source answered for a view at [lat], [lon] to [rangeM]) as described in the class
     * comment and keeps what it obtained; [label] names the record (the point's name). Any thread but the UI one.
     */
    @Synchronized
    fun read(lat: Double, lon: Double, rangeM: Double, wanted: List<Tile>, label: String?, view: View = View.HORIZON): Result = try {
        readNow(lat, lon, rangeM, wanted, label, view)
    } finally {
        reading = null
    }

    private fun readNow(lat: Double, lon: Double, rangeM: Double, wanted: List<Tile>, label: String?, view: View): Result {
        val t0 = SystemClock.elapsedRealtime()
        val service = OnlineService.get(app)
        val fetcher = service.fetcher
        val direct = fetcher?.server == DirectSources.SERVER
        val ds = if (direct) service.direct else null
        val limitMb = ds?.sessionCapBytes?.shr(20) ?: 0L
        val ua = ds?.http?.userAgent
        fun done(r: Result): Result = r.also { last = it }
        if (wanted.isEmpty()) return done(Result(0, 0, 0, 0, 0, 0, 0, SystemClock.elapsedRealtime() - t0, null, limitMb, null, null, 0, ua, direct))
        if (fetcher == null) return done(Result(wanted.size, 0, 0, 0, 0, 0, 0, SystemClock.elapsedRealtime() - t0, Refusal.NO_SOURCE, limitMb, null, null, 0, ua, direct))

        reading = setOf(keyPrefix(fetcher)) to setsOf(wanted)
        // 1. What the phone holds already (no request): a kept read's tile, else the map's cached one (copied, left in place).
        val cache = service.cache
        val keyOf = { t: Tile -> "${keyPrefix(fetcher)}/${t.path}" }
        val kept = ArrayList<Tile>()
        var keptBytes = 0L
        val toFetch = ArrayList<Tile>()
        for (t in wanted) {
            val b = runCatching { service.heldReader.read(keyPrefix(fetcher), t.path) ?: fetcher.cachedOnly(AreaManifest.ROUTE_OSM, t.path)?.let(OnlineFetcher::gunzipIfNeeded)?.also { cache.put(keyOf(t), it) } }.getOrNull()
            if (b != null) { kept += t; keptBytes += b.size } else toFetch += t
        }
        val fromCache = kept.size

        // 2. Refused before any request.
        val area = areaFor(lat, lon, rangeM, wanted.minOf { it.z })
        val old = Areas.of(area)?.takeIf { isPeakRecord(it) }
        val id = old?.id ?: area.id // T573c: an earlier release's read may have another
        if (toFetch.isNotEmpty()) {
            val estimate = toFetch.sumOf { AreaManifest.estimate(AreaManifest.ROUTE_OSM, it.z) }
            val overBudget = runCatching {
                io.github.jasondorjeshort.dystopo.app.areas.budgetError(Areas.budgetBytes(), estimate, 0L, AppSettings.pinnedCacheMb) != null // T421: the budget in use
            }.getOrDefault(false)
            val network = ds?.hasNetwork() ?: io.github.jasondorjeshort.dystopo.app.online.OnlineUi.hasNetwork(app, orElse = true)
            refusalOf(true, direct, ds?.blockedOnMobile() == true, ds?.http?.sessionBytes ?: 0L, ds?.sessionCapBytes ?: Long.MAX_VALUE, network, wanted.size, overBudget)?.let { why ->
                return done(Result(wanted.size, fromCache, 0, 0, 0, 0, 0, SystemClock.elapsedRealtime() - t0, why, limitMb, old?.id, old?.name, 0, ua, direct))
            }
        }

        // 3. The rest through the online fetcher, as a download's tiles ([DirectSources.download]: the download permits, the User-Agent).
        val fetched = java.util.Collections.synchronizedList(ArrayList<Tile>())
        val bytes = AtomicLong()
        val largest = AtomicLong()
        val missing = AtomicInteger()
        val failed = AtomicInteger()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val limitHit = AtomicInteger()
        val capStopped = java.util.concurrent.atomic.AtomicBoolean()
        val lastError = java.util.concurrent.atomic.AtomicReference<String?>()
        if (toFetch.isNotEmpty()) {
            networkReads.incrementAndGet()
            val pool = Executors.newFixedThreadPool(PARALLEL) { r -> Thread(r, "peak-names").apply { isDaemon = true } }
            try {
                for (t in toFetch) pool.execute {
                    if (capStopped.get()) { failed.incrementAndGet(); return@execute }
                    maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                    try {
                        when (val f = DirectSources.download { fetcher.get(AreaManifest.ROUTE_OSM, t.path, OnlineFetcher::gunzipIfNeeded) }) {
                            is Fetch.Hit -> {
                                cache.put(keyOf(t), f.bytes)
                                // Fetched for the names, not viewed: out of the map's own keys (a tile the map had stays).
                                if (!f.cached) fetcher.sourceList.forEach { s -> cache.remove("${s.prefix(AreaManifest.ROUTE_OSM)}/${t.path}") }
                                fetched += t
                                if (!f.cached) {
                                    val n = f.bytes.size.toLong()
                                    if (direct && AreaLimit.directBytesReached(bytes.addAndGet(n), largest.accumulateAndGet(n, ::maxOf), PARALLEL)) capStopped.set(true)
                                }
                            }
                            Fetch.Missing -> missing.incrementAndGet()
                            is Fetch.Unavailable -> {
                                failed.incrementAndGet()
                                lastError.set(f.reason)
                                if (f.reason.contains("data limit", ignoreCase = true)) limitHit.incrementAndGet()
                            }
                        }
                    } catch (e: Exception) {
                        failed.incrementAndGet()
                        lastError.set(e.message ?: e.javaClass.simpleName)
                        if (e is io.github.jasondorjeshort.dystopo.app.online.SourceCapReached) limitHit.incrementAndGet()
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
            } finally {
                pool.shutdown()
                pool.awaitTermination(5, TimeUnit.MINUTES)
            }
        }
        kept += fetched
        keptBytes += bytes.get()
        val ms = SystemClock.elapsedRealtime() - t0
        if (kept.isEmpty()) {
            val why = if (limitHit.get() > 0) Refusal.LIMIT else if (failed.get() > 0) Refusal.NO_ANSWER else null
            return done(Result(wanted.size, fromCache, 0, missing.get(), failed.get(), bytes.get(), maxInFlight.get(), ms, why, limitMb, old?.id, old?.name, 0, ua, direct, capStopped.get(), lastError.get()))
        }

        // 4. Kept as an area kept as tiles: pinned, listed, removable; the next press reads it.
        val name = old?.name ?: nameFor(view, label ?: featureNear(fetcher, lat, lon), rangeText(rangeM), lat, lon) // T421: by the view
        val sets = setsOf(kept, old?.let { r -> Areas.manifest(r.id)?.tiles(ROUTE)?.tiles }.orEmpty())
        // T569: the row now names the source in use: its tiles read under another server come along, else no view would find them.
        val was = old?.let { o -> o.source?.takeIf { it != fetcher.server }?.let { s -> Areas.copiesOf(o, ROUTE).filter { it.startsWith("${OnlineFetcher.keyFor(s)}/") } } }.orEmpty()
        val left = bringAlong(sets, was, keyPrefix(fetcher), { copy, t -> service.heldReader.read(copy, t.z, t.x, t.y, "pbf") }, cache::contains, cache::put)
        val total = sets.values.sumOf { it.size }
        val allBytes = (old?.bytes ?: 0L) + keptBytes
        val item = TilesItem(
            ROUTE, "pbf", "/osm/{z}/{x}/{y}.pbf", sets,
            sets.entries.sumOf { (z, s) -> s.size * AreaManifest.estimate(AreaManifest.ROUTE_OSM, z) }, fetchedBytes = allBytes,
        )
        val named = area.withName(name)
        val manifest = AreaManifest(
            id, name, named, AreaManifest.STATUS_READY, listOf(item), source = if (direct) "phone (public sources)" else "phone",
            generatedAt = java.time.Instant.now().toString(),
        )
        val saved = synchronized(Areas) {
            Areas.saveManifest(manifest) // T573c: with its row, for a Remove of the same view may be under way
            Areas.put(Areas.Record(
                id = id, name = name, area = named, createdAt = old?.createdAt ?: System.currentTimeMillis(), pinned = true, state = "done",
                source = fetcher.server, bytes = allBytes, estimateBytes = allBytes, tiles = total, downloadMs = (old?.downloadMs ?: 0L) + ms,
                versions = old?.versions?.takeIf { it.isNotEmpty() } ?: fetcher.currentVersions(),
            ))
            Areas.saved
        }
        // T569: only now that the row reads the new ones; one another kept read still reads there stays.
        if (left.isNotEmpty()) {
            for (key in unread(left, readsBut(id), saved)) cache.remove(key)
        }
        return done(Result(wanted.size, fromCache, fetched.size, missing.get(), failed.get(), bytes.get(), maxInFlight.get(), ms, null, limitMb, id, name, total, ua, direct, capStopped.get(), lastError.get()))
    }
}
