package io.github.jasondorjeshort.dystopo.app.about

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.MapViewport
import io.github.jasondorjeshort.dystopo.app.Pack
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.app.PackSet
import io.github.jasondorjeshort.dystopo.attribution.CreditedSource
import io.github.jasondorjeshort.dystopo.attribution.Credits
import io.github.jasondorjeshort.dystopo.attribution.PackAttribution
import io.github.jasondorjeshort.dystopo.attribution.PackMetadata
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.readout.STATION_SOURCE_ID
import io.github.jasondorjeshort.dystopo.sources.SourceRegistry

/** The app's credits for the packs it has open: what the map line, the About screen and `GET /attribution` show. */
object AppCredits {
    /**
     * T141: registry ids of the data the app itself ships, credited whenever it runs (as used by [BUNDLED_USE]):
     * `natural-earth` for the bundled country set ([Countries]) and the Norway border mask.
     */
    val BUNDLED_SOURCE_IDS: List<String> = listOf(Countries.REGISTRY_ID)

    /**
     * [view] (T49): only the packs whose box overlaps it are credited (the map line); null credits every
     * pack (the About screen). When no pack overlaps the view and nothing comes from the server, every
     * pack is credited, as before. [bundled]: registry ids of the bundled resources ([BUNDLED_SOURCE_IDS]).
     */
    fun compose(
        packs: PackSet,
        online: List<PackMetadata> = emptyList(),
        view: PackBounds? = null,
        bundled: List<String> = BUNDLED_SOURCE_IDS,
    ): Credits {
        fun inView(p: Pack): Boolean {
            val h = p.header
            return view == null || MapViewport.overlaps(PackBounds(h.minLon, h.minLat, h.maxLon, h.maxLat), view)
        }
        var osm = packs.osmPacks.filter(::inView)
        var dem = packs.demPacks.filter(::inView)
        // T264: the world overview covers every view, so it alone does not count as a pack in view.
        if (osm.none { it !== packs.world } && dem.isEmpty() && online.isEmpty()) {
            osm = packs.osmPacks
            dem = packs.demPacks
        }
        val credits = PackAttribution.compose(
            // T41: every pack on the map, then what the map shows from the server (online mode, T38).
            osm.map { PackMetadata("osm", it.file.name, it.metadata) } +
                dem.map { PackMetadata("dem", it.file.name, it.metadata) } + online,
            // Labels are drawn with the Noto Sans glyphs only when they are installed next to the packs.
            appSourceIds = (if (packs.glyphDir != null) listOf(PackAttribution.GLYPH_FONT_ID) else emptyList()) + bundled,
        )
        // The composer credits every app source as used by `app` (the label font); a bundled resource is [BUNDLED_USE].
        return credits.copy(
            sources = credits.sources.map { c ->
                if (c.source.id in bundled && c.source.id != PackAttribution.GLYPH_FONT_ID) c.copy(usedBy = c.usedBy.map { if (it == "app") BUNDLED_USE else it }) else c
            },
        )
    }

    /** `usedBy` of a source credited for a resource the app ships ([BUNDLED_SOURCE_IDS]). */
    const val BUNDLED_USE = "bundled"

    /** [zoom] (T567): [view] is a printed sheet's box at this zoom, not the map's view, so the copies there are looked up now (not on the UI thread). */
    fun compose(app: DystopoApp = DystopoApp.instance, view: PackBounds? = null, zoom: Double? = null): Credits =
        withAircraft(withReadout(compose(app.tiles.packs, runCatching { io.github.jasondorjeshort.dystopo.app.online.OnlineService.get(app).let { o -> if (view != null && zoom != null) o.credits(sheet = o.copiesIn(view, zoom)) else o.credits(all = view == null) } }.getOrDefault(emptyList()), mapsIn(view, zoom, MapViewport.atRest)), io.github.jasondorjeshort.dystopo.app.readout.PressureSource.credited), // T80: the About screen lists every source the phone reads
            io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.drawing && io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.replay == null) // T311

    /**
     * T567 (pure): the box whose offline maps are credited for [view]: itself for a printed sheet ([zoom] given) and for the map at
     * rest; while the map moves ([atRest] null) every map may come into view, so none is left out (null).
     */
    fun mapsIn(view: PackBounds?, zoom: Double?, atRest: PackBounds?): PackBounds? = if (zoom == null && atRest == null) null else view

    // T311
    /** `usedBy` of the Flights layer's sources (the live feed, the route table, the airports). */
    const val FLIGHTS_USE = "flights"

    /**
     * T311: while the Flights layer draws the live feed ([drawing]), [credits] plus its three registry entries as used by
     * `flights`, and the feed's notice (ODbL) on the map's line: "Flights: ADSB.lol contributors (ODbL)".
     */
    fun withAircraft(credits: Credits, drawing: Boolean): Credits {
        if (!drawing) return credits
        val ids = listOf(io.github.jasondorjeshort.dystopo.aircraft.AdsbLolSource.REGISTRY_ID, "vrs-standing-data", "ourairports")
        val add = ids.mapNotNull { SourceRegistry.builtIn[it] }.filter { s -> credits.sources.none { it.source.id == s.id } }.map { CreditedSource(it, listOf(FLIGHTS_USE)) }
        val feed = SourceRegistry.builtIn[ids[0]]?.attribution
        val compact = if (feed == null || feed in credits.compact) credits.compact else listOf(credits.compact, feed).filter { it.isNotEmpty() }.joinToString(" | ")
        return credits.copy(sources = credits.sources + add, compact = compact)
    }
    // end T311

    /** `usedBy` of the weather station pressure the live readout used (T173). */
    const val READOUT_USE = "readout"

    /** T173: [credits] plus the weather station source ([STATION_SOURCE_ID]) as used by the readout, once it [used] one. */
    fun withReadout(credits: Credits, used: Boolean): Credits {
        val s = SourceRegistry.builtIn[STATION_SOURCE_ID]
        if (!used || s == null || credits.sources.any { it.source.id == s.id }) return credits
        return credits.copy(sources = credits.sources + CreditedSource(s, listOf(READOUT_USE)))
    }

    /** T49: the map's credit line, for the packs in the current view ([MapViewport]). */
    fun mapLine(app: DystopoApp = DystopoApp.instance): Credits = compose(app, MapViewport.current) // T162: read off the main thread (`GET /attribution`)

    /** First `href` in a registry HTML credit: the source's home page, for a link on the About screen. */
    fun homePage(attributionHtml: String): String? = Regex("href=\"([^\"]+)\"").find(attributionHtml)?.groupValues?.get(1)
}
