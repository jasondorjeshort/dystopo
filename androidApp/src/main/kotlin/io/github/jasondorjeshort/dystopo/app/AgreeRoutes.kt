package io.github.jasondorjeshort.dystopo.app

import android.os.SystemClock
import io.github.jasondorjeshort.dystopo.app.gnss.Gnss
import io.github.jasondorjeshort.dystopo.app.gnss.GnssUi
import io.github.jasondorjeshort.dystopo.app.horizon.HorizonData
import io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi
import io.github.jasondorjeshort.dystopo.app.panorama.PanoramaFollow
import io.github.jasondorjeshort.dystopo.app.panorama.PanoramaUi
import io.github.jasondorjeshort.dystopo.app.readout.LiveReadout
import io.github.jasondorjeshort.dystopo.app.terrain.PointRead
import io.github.jasondorjeshort.dystopo.app.terrain.TerrainRead
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.MercatorWindow
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.horizon.LookDown
import io.github.jasondorjeshort.dystopo.packs.Holdings
import io.github.jasondorjeshort.dystopo.packs.Holdings.Purpose
import io.github.jasondorjeshort.dystopo.packs.Holdings.Reading
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import kotlin.math.floor

/**
 * T430 (ADR 0077 decision 4), debug builds: the cross-check of what the views read at one point, registered with one line in
 * [Routes].
 *
 * `GET /agree[?lat=&lon=][&altM=][&names=0]` (default: the one position; `altM` metres above sea level stands the point in
 * the air as the Horizon view does at the fix while Flying, default the fix's altitude while Flying or looking down, else none)
 * asks each view's own reader at the point and lists every disagreement ([Holdings.agree]) with its documented reason or "no
 * reason":
 * - `position`: `lat,lon,provider` from the one position ([Position.now]), `Gnss.position` (the Horizon view, Panorama, List,
 *   GNSS screen), `MapController.positionNow` and the readout's ([LiveReadout.position]).
 * - per view (`horizon`, `panorama`, `viewshed`, `readout`, `search`): `terrainRangeM` (how far the terrain is read and swept),
 *   `namesRangeM`, `namesZoom`, `namesMembers` (the source resolver's members for the view's names purpose), `namesNetwork`
 *   (an online names read is a member), `terrainMembers`, `elevationZoom` (the zoom the sky view reads the point's elevation
 *   at) and `elevationM` there (the sky views by `TerrainRead`, the readout by [PointRead] `held`; within [ELEVATION_TOL_M];
 *   the readout's zoom is in `unchecked`: a cached tile kept past the source's stored depth reads as its own zoom). T453: the
 *   readout's `elevationM` read at another zoom than the Horizon view's carries [POINT_RECORD] (the point rule reads the
 *   deepest held cell to z15, the sky views their observer's ground at most at z14: on a steep slope the two cells differ by
 *   more than the tolerance, 3.6 m seen at rainier with no pack); at the same zoom it is compared within [ELEVATION_TOL_M].
 *   A reading that departs on purpose carries its record: the Horizon view aloft (T408's look-down: 200 km of terrain, names to
 *   120 km at their own zoom), a names purpose's (`NAMES_ALOFT`: ADR 0060's limits; `SEARCH`: T439, maps, areas and the map viewed earlier (`cache`), no network nor overview), and the
 *   Panorama's and the viewshed's elevation on the viewshed's plan ([PLAN_RECORD]).
 * - `names` (unless `names=0`): each sky view's peak names read at the point by its own rule from what the phone holds (the
 *   network left out: the cross-check starts no download), `count`, `tiles`, `sources` and the first ten names; the counts are
 *   compared (`namesCount`).
 * - `disagreements`: `field`, `values` (per view), `reason`, `documented`; `undocumented` their count, `ok` none.
 * - `resolver`: [Holdings.resolve] for every purpose now (members, network policy, record), `online` the online member.
 * - `unchecked`: readings reported and not compared: the readout's zoom (`readoutZoom`, `readoutHeldZoom`); T439 `searchIndexes`,
 *   search's indexes now (`name`, `source` `map`, `area` or `cache`, `status`, `entries`; started only by a use of search); the heading each view reads (the Horizon view `GnssUi.headingDeg`, the
 *   compass held flat; the Panorama the attitude sensor's lens bearing while it follows the phone, `PanoramaUi.aim`): finding
 *   2026-12-02-the-views-read-different-positions-and-names item 10, unresolved.
 * - `ms`: the time taken.
 * - T531 (ADR 0085 rule 9): `viewlocation` and per sky view (`horizon`, `panorama`, `list`) `viewPlace`, `viewHeightM` (T532: the
 *   Panorama's and the List's aloft from the place they swept, when one is kept there) and, for the showing view while it asks for flights,
 *   `flightsCentre` (the poll's rounded centre) against the resolved view location's.
 * - T548: per sky view `waterOn` (the `skyWater` setting through `SkyWater.on`), `waterZoom` and `waterMembers` (the water's
 *   tiles are the names read's: its purpose's members less the network, at the names' zoom; the Horizon view aloft with T408's
 *   record). end T548
 */
object AgreeRoutes {
    /** Two elevations of one point agree within this many metres (a z13 cell against a z14 one on a steep slope differs more: their zooms carry the record). */
    const val ELEVATION_TOL_M = 3.0

    /** The record for the Panorama's and the viewshed's elevation zoom: they sample the viewshed's plan, not the deepest map. */
    const val PLAN_RECORD = "T182, T326: the Panorama and the viewshed read the viewshed's plan (15, 60 and 240 m cells; android-panorama-view.md, Terrain)"

    /**
     * T453: the record for the readout's elevation read at another zoom than the Horizon view's: the point rule (ADR 0066
     * decision 3, T358's [PointRead]) reads the deepest cell the phone holds, to z15; the sky views read their observer's ground
     * at most at z14 (`ShadeTiles.POINT_ZOOM`, [TerrainRead.pointZoom]).
     */
    const val POINT_RECORD = "ADR 0066 decision 3, T358: the readout reads the point's deepest held cell (to z15), the sky views their ground at most at z14 (android-debug-routes.md, The cross-check)"

    /** The record for the sky views aloft: the look-down's ranges (T408; T532: the Panorama and the List too). */
    const val ALOFT_RECORD = "T408, T532: the sky views aloft (200 km of terrain, names to 120 km; android-horizon-view.md, The observer aloft)"

    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.method != "GET" || r.path != "/agree") return null
        val here = Position.now()
        val lat = r.query["lat"]?.toDoubleOrNull() ?: here?.latitude ?: return Response.json(mapOf("error" to "no position; give lat and lon"), 400)
        val lon = r.query["lon"]?.toDoubleOrNull() ?: here?.longitude ?: return Response.json(mapOf("error" to "no position; give lat and lon"), 400)
        val altM = r.query["altM"]?.toDoubleOrNull() ?: runCatching { HorizonUi.altitudeFor(null, Gnss.position(), HorizonUi.lookingDown()) }.getOrNull()
        return Response.json(agree(lat, lon, altM, r.query["names"] != "0"))
    }

    private fun r6(v: Double) = Math.round(v * 1e6) / 1e6

    private fun where(l: android.location.Location?): String? = l?.let { "${r6(it.latitude)},${r6(it.longitude)},${Position.provider(it)}" }

    /** The elevation at [lat], [lon] read by [r] at [zoom] (a small window, bilinear), or NaN. */
    private fun elevationAt(r: TerrainRead, lat: Double, lon: Double, zoom: Int): Double {
        val gx = floor(WebMercator.lonToX(lon, zoom) * 256).toInt()
        val gy = floor(WebMercator.latToY(lat, zoom) * 256).toInt()
        val w = MercatorWindow(zoom, gx - 2, gy - 2, 5, 5, 256)
        return Terrain.read(listOf(w to Double.POSITIVE_INFINITY)) { r.read(it) }.elevationAt(lat, lon)
    }

    private fun round1(v: Double): Double? = if (v.isNaN()) null else Math.round(v * 10) / 10.0

    /**
     * T531: the view location's readings ([io.github.jasondorjeshort.dystopo.app.horizon.ViewLocationHolder.resolve]) beside
     * each sky view's own: `viewPlace` (`lat,lon` to 6 places), `viewHeightM` (whole metres above sea level the view's eye
     * stands at; T532: one height in all of them, ADR 0085 stage 2) and `flightsCentre` (the poll's rounded centre,
     * only for the showing sky view while its Flights layer asks).
     */
    private fun viewLocation(add: (String, String, Any?, String?) -> Unit) {
        val vh = io.github.jasondorjeshort.dystopo.app.horizon.ViewLocationHolder
        val fix = Gnss.position()
        val down = runCatching { HorizonUi.lookingDown() }.getOrDefault(false)
        val vf = runCatching { vh.resolve(fix, down) }.getOrNull() ?: return
        val eye = io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M
        add("viewlocation", "viewPlace", "${r6(vf.lat)},${r6(vf.lon)}", null)
        add("viewlocation", "viewHeightM", vf.inEffectM?.let { Math.round(it).toDouble() }, null)
        val point = runCatching { HorizonUi.point }.getOrNull()
        val src = io.github.jasondorjeshort.dystopo.horizon.HorizonPlace.source(point, fix?.latitude, fix?.longitude)?.let { "${r6(it.first)},${r6(it.second)}" }
        for (v in listOf("horizon", "panorama", "list")) add(v, "viewPlace", src, null)
        val hAlt = runCatching { HorizonUi.altitudeFor(point, fix, down) }.getOrNull()
        val onGround = vf.groundM?.let { Math.round(it + eye).toDouble() }
        add("horizon", "viewHeightM", if (vf.waits) null else (hAlt?.let { a -> Math.round(if (vf.groundM != null) maxOf(a, vf.groundM!! + eye) else a).toDouble() } ?: onGround), null)
        // T532: the Panorama's and the List's: aloft the eye of the place they swept at the altitude asked for (its ground and
        // height above it), else (none swept yet, or on the ground) by the same rule as the Horizon view.
        val swept = if (vf.aloft && hAlt != null) runCatching {
            io.github.jasondorjeshort.dystopo.app.panorama.PanoramaData.kept.firstOrNull { it.aloft && it.altM == hAlt && io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(it.lat, it.lon, vf.lat, vf.lon) < 1.0 }
                ?.state?.profile?.let { Math.round(it.groundM + it.observerHeightM).toDouble() }
        }.getOrNull() else null
        for (v in listOf("panorama", "list")) add(v, "viewHeightM", if (vf.waits) null else (swept ?: hAlt?.let { a -> Math.round(if (vf.groundM != null) maxOf(a, vf.groundM!! + eye) else a).toDouble() } ?: onGround), null)
        val showing = runCatching { if (HorizonUi.open) HorizonUi.view.key else null }.getOrNull()
        val ask = io.github.jasondorjeshort.dystopo.app.aircraft.AircraftPoller.askOf(HorizonData.FLIGHTS_OWNER)
        if (showing != null && ask != null) {
            val c = vh.centre(fix)
            add("viewlocation", "flightsCentre", c?.let { "${io.github.jasondorjeshort.dystopo.aircraft.AircraftQuery.round(it.first)},${io.github.jasondorjeshort.dystopo.aircraft.AircraftQuery.round(((it.second + 540.0) % 360.0) - 180.0)}" }, null)
            add(showing, "flightsCentre", "${ask.lat},${ask.lon}", null)
        }
    }

    fun agree(lat: Double, lon: Double, altM: Double?, readNames: Boolean): Map<String, Any?> {
        val t0 = SystemClock.elapsedRealtime()
        val readings = ArrayList<Reading>()
        fun add(view: String, field: String, value: Any?, record: String? = null) { readings += Reading(view, field, value, record) }

        // Position: every reader of "where am I" (ADR 0077 decision 2, T429's holder).
        add("position", "position", where(Position.now()))
        add("gnss", "position", where(Gnss.position()))
        add("map", "position", where(runCatching { DystopoApp.instance.map.positionNow() }.getOrNull()))
        add("readout", "position", LiveReadout.position()?.let { "${r6(it.lat)},${r6(it.lon)},${it.provider}" })

        // Elevation at the point, the zooms each view reads it at, and whether it stands aloft (the Horizon view's test).
        val terrain = linkedMapOf<String, Any?>()
        var ground = Double.NaN
        var hZoom: Int? = null
        var hEle = Double.NaN
        var pEle = Double.NaN
        val view = HorizonData.viewRangeM()
        val planZoom = Viewshed.plan(lat, lon, view).levels[0].window.zoom
        runCatching {
            TerrainRead.open().use { tr ->
                hZoom = tr.pointZoom(lat, lon, ShadeTiles.POINT_ZOOM)
                hZoom?.let { z -> hEle = elevationAt(tr, lat, lon, z) }
                pEle = elevationAt(tr, lat, lon, planZoom)
                ground = if (!hEle.isNaN()) hEle else pEle
                terrain["answered"] = tr.answered().json()
            }
        }.onFailure { terrain["error"] = "${it.javaClass.simpleName}: ${it.message}" }
        val aloft = altM != null && !ground.isNaN() && LookDown.aloft(LookDown.heightAboveGround(altM, ground))
        val readout = runCatching { PointRead.at(lat, lon, PointRead.Mode.HELD, "agree") }.getOrNull()

        // The sky views' ranges, names rule and zooms (T430: one range, one zoom; the Horizon view aloft departs with T408's record).
        val hNames = if (aloft) LookDown.NAMES_M else view
        val aRec = if (aloft) ALOFT_RECORD else null
        add("horizon", "terrainRangeM", Math.round(if (aloft) LookDown.RANGE_M else Gnss.groundRangeM()).toDouble(), aRec)
        add("panorama", "terrainRangeM", Math.round(if (aloft) LookDown.RANGE_M else view).toDouble(), aRec) // T532: aloft the Horizon view's reach
        add("viewshed", "terrainRangeM", Math.round(view).toDouble())
        add("horizon", "namesRangeM", Math.round(hNames).toDouble(), aRec)
        add("panorama", "namesRangeM", Math.round(hNames).toDouble(), aRec) // T532
        add("viewshed", "namesRangeM", Math.round(view).toDouble())
        add("horizon", "namesZoom", HorizonData.namesZoom(lat, hNames), aRec)
        add("panorama", "namesZoom", HorizonData.namesZoom(lat, hNames), aRec) // T532
        add("viewshed", "namesZoom", Viewshed.peakZoom(lat, view)) // ViewshedSession's own call

        // The resolver's members per view's purpose: the sky views by the aloft test, the viewshed on the ground, search apart.
        val purposes = linkedMapOf("horizon" to Purpose.names(aloft), "panorama" to Purpose.names(aloft), "viewshed" to Purpose.NAMES, "search" to Purpose.SEARCH)
        for ((v, p) in purposes) {
            val res = HorizonData.resolve(p)
            // T439: search's members are the ones its own reader asks (PlaceSearch.members, the resolver's SEARCH), not a copy here.
            val members = if (v == "search") io.github.jasondorjeshort.dystopo.app.search.PlaceSearch.members() else res.members
            add(v, "namesMembers", members.filter { it != Holdings.From.NETWORK }.map { it.word }, p.record)
            add(v, "namesNetwork", Holdings.From.NETWORK in members, p.record)
        }
        for (v in listOf("horizon", "panorama", "viewshed", "readout")) add(v, "terrainMembers", HorizonData.resolve(Purpose.TERRAIN).members.map { it.word })
        add("horizon", "elevationZoom", hZoom)
        add("panorama", "elevationZoom", if (aloft) hZoom else planZoom, if (aloft) null else PLAN_RECORD) // T532: aloft on the look-down's windows
        add("viewshed", "elevationZoom", planZoom, PLAN_RECORD)
        add("horizon", "elevationM", round1(hEle))
        add("panorama", "elevationM", round1(if (aloft) hEle else pEle), if (!aloft && planZoom != hZoom) PLAN_RECORD else null)
        add("readout", "elevationM", readout?.elevationM?.let(::round1), if (readout != null && readout.zoom != hZoom) POINT_RECORD else null) // T453

        // The names each sky view reads here by its own rule, from what the phone holds (no download from a cross-check).
        val names = linkedMapOf<String, Any?>()
        if (readNames) {
            fun read(v: String, range: Double, zoom: Int, purpose: Purpose, record: String?) {
                val heldOnly = if (purpose == Purpose.NAMES) Purpose.NAMES_ALOFT else purpose // the same members, less the network
                val pr = runCatching { HorizonData.readPeaksAt(lat, lon, range, zoom, heldOnly) }.getOrNull()
                names[v] = pr?.let { linkedMapOf("count" to it.found.size, "tiles" to it.tiles, "sources" to it.maps, "kinds" to it.kinds, "first" to it.found.sortedBy { p -> io.github.jasondorjeshort.dystopo.gpx.TrackStats.distanceM(lat, lon, p.lat, p.lon) }.take(10).map { p -> p.name }) }
                add(v, "namesCount", pr?.found?.size, record)
            }
            read("horizon", hNames, HorizonData.namesZoom(lat, hNames), Purpose.names(aloft), aRec)
            read("panorama", hNames, HorizonData.namesZoom(lat, hNames), Purpose.names(aloft), aRec) // T532
        }

        // T548 (ADR 0087 items 6 and 7): the water line per sky view: the layer on (`skyWater` through `SkyWater.on`), and the
        // water's tiles, which are the names read's by construction (its purpose's members, the network left out: no new
        // online read; its zoom to the names' range). The Horizon view aloft departs with T408's record, as its names do.
        for ((v, range) in listOf("horizon" to hNames, "panorama" to hNames)) { // T532: the Panorama's as the Horizon view's
            val rec = aRec
            add(v, "waterOn", io.github.jasondorjeshort.dystopo.app.horizon.SkyWater.on)
            add(v, "waterZoom", HorizonData.namesZoom(lat, range), rec)
            add(v, "waterMembers", HorizonData.resolve(Purpose.names(aloft)).members.filter { it != Holdings.From.NETWORK }.map { it.word }, Purpose.names(aloft).record)
        }
        // end T548
        // T531 (ADR 0085 rule 9: a new reader joins /agree): the view location the sky views stand at, against the place each
        // view reads, the height in effect each sweeps at, and the flights' centre the showing view asks.
        viewLocation(::add)
        val found = Holdings.agree(readings, mapOf("elevationM" to ELEVATION_TOL_M))
        val online = HorizonData.onlineMember()
        val panoramaAim = PanoramaUi.aim
        return linkedMapOf(
            "lat" to lat, "lon" to lon, "altM" to altM, "aloft" to aloft, "groundM" to round1(ground), "viewRangeKm" to AppSettings.viewRangeKm,
            "flying" to runCatching { HorizonUi.flying() }.getOrDefault(false), "lookingDown" to runCatching { HorizonUi.lookingDown() }.getOrDefault(false),
            "ok" to found.none { !it.documented }, "undocumented" to found.count { !it.documented },
            "disagreements" to found.map { it.json() },
            "readings" to readings.groupBy { it.view }.mapValues { (_, rs) -> rs.associate { it.field to it.value } },
            "names" to (if (readNames) names else null),
            "terrain" to terrain,
            "readout" to readout?.json(),
            "resolver" to Purpose.entries.map { Holdings.resolve(it, online).json() },
            "online" to online?.json(),
            "unchecked" to linkedMapOf(
                // The point read's zoom is the tile it read: a cached tile kept at a zoom past the source's stored depth (the map
                // asks the online DEM to z15) reads as that zoom with the stored depth's values; its elevation is compared.
                "readoutZoom" to readout?.zoom, "readoutHeldZoom" to readout?.heldZoom,
                // T439: the indexes search holds now, by source (`map`, `area`, `cache`) and state: what its members gave
                "searchIndexes" to io.github.jasondorjeshort.dystopo.app.search.PlaceSearch.states.map { linkedMapOf("name" to it.pack, "source" to it.source, "status" to it.status, "entries" to it.index?.entries?.size) },
                "headingDeg" to linkedMapOf(
                    "horizon" to GnssUi.headingDeg()?.let(::round1),
                    "panorama" to (if (PanoramaFollow.following) panoramaAim?.bearingDeg?.let(::round1) else null),
                    "panoramaFollowing" to PanoramaFollow.following,
                    "why" to "the Horizon view reads the flat compass, the Panorama the attitude sensor's lens bearing: finding 2026-12-02 item 10, not resolved by T430",
                ),
            ),
            "ms" to SystemClock.elapsedRealtime() - t0,
        )
    }
}
