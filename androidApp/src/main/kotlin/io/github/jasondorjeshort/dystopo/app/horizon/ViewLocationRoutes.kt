package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.horizon.Height
import io.github.jasondorjeshort.dystopo.horizon.ViewEvent
import io.github.jasondorjeshort.dystopo.horizon.ViewLocationSource
import io.github.jasondorjeshort.dystopo.horizon.ViewVia

/**
 * T531 (ADR 0085 rule 9), debug builds: the view location the sky views stand at, registered with one line in `Routes.kt`.
 *
 * - `GET /viewlocation`: [ViewLocationHolder.json]: `source` (`kind` `here|at`, `via`, `name`), `height` (`mode`
 *   `ground|agl|msl|source`, `set` (false: the source's default), `valueM`, `inEffectM` (the eye's height above sea level
 *   in effect; null while unknown), `clamped`, `waits`), `fix` (the resolved `ViewFix`: `lat`, `lon`, `altM` (null: on the
 *   ground at eye height), `groundM` (null where no ground is held), `eyeM` (the sky layers' eye), `aloft`, `atFix`,
 *   `summitRule`, `heightUnknown`, `asOfMs`), `layersOff` (`{layer: reason}`: Satellites at a chosen point or looking down),
 *   `flights` (`centre` `{lat, lon, radiusNm}` the poll's, `answered`, `answeredAtMs` the last answered poll at that
 *   centre, `owners`), `placeLine` (the line a sky view shows now), `marker` (`lat`, `lon`, `atFix`), `lastChange`, `changes`.
 * - `POST /viewlocation?source=here|at&lat=&lon=&height=ground|agl:<m>|msl:<m>[&radius=<m>]`: `here` lets a kept place go
 *   (as "Back to here"); with a `height` it stands the views at the fix at that height (ADR 0085 rule 4: a height set at
 *   `Here` makes it an `At` at the fix). `at` stands the views at `lat`, `lon` (on a named feature within `radius` metres,
 *   default 100, as "Sky from here" finds it; `radius=0` the point itself) `via` `debug`; `height` alone keeps the place and
 *   sets its height. `agl` reads the ground at the place (the held elevation); with none held the height waits
 *   (`height.waits`, the place line "Height unknown"). Answers `GET /viewlocation`. The views do not open: `POST
 *   /horizon/switch` does.
 */
object ViewLocationRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (r.path != "/viewlocation") return null
        return when (r.method) {
            "GET" -> Response.json(app.map.onMain { ViewLocationHolder.json() })
            "POST" -> post(app, r)
            else -> Response.json(mapOf("error" to "GET or POST"), 405)
        }
    }

    private fun bad(why: String) = Response.json(mapOf("error" to why), 400)

    private fun post(app: DystopoApp, r: Request): Response {
        val q = r.query
        val height = q["height"]?.let { Height.parse(it) ?: return bad("height must be ground, agl:<m> or msl:<m>") }
        when (q["source"]?.trim()?.lowercase()) {
            null -> if (height == null) return bad("give source=here|at or height=")
            "here" -> app.map.onMain { ViewLocationHolder.release(ViewEvent.BACK_TO_HERE) }
            "at" -> {
                val lat = q["lat"]?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return bad("at needs lat and lon")
                val lon = q["lon"]?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return bad("at needs lat and lon")
                val radius = q["radius"]?.let { it.toDoubleOrNull()?.takeIf { v -> v >= 0 } ?: return bad("radius must be metres") } ?: HorizonData.FEATURE_PRESS_M
                val p = if (radius > 0) HorizonData.pointFor(lat, lon, radius) else io.github.jasondorjeshort.dystopo.horizon.HorizonPoint(lat, lon)
                app.map.onMain { ViewLocationHolder.set(p, ViewVia.DEBUG) }
            }
            else -> return bad("source must be here or at")
        }
        if (height != null) {
            val place = app.map.onMain { (ViewLocationHolder.source as? ViewLocationSource.At)?.point }
                ?: io.github.jasondorjeshort.dystopo.app.gnss.Gnss.position()?.let { io.github.jasondorjeshort.dystopo.horizon.HorizonPoint(it.latitude, it.longitude) }
                ?: return bad("no place: no fix to stand a height at")
            // The ground at the place for an above-ground height (the held elevation, no download); kept for the resolver.
            val ground = if (height is Height.AboveGround) io.github.jasondorjeshort.dystopo.app.trips.Trips.elevationAt(place.lat, place.lon) else null
            ground?.let { ViewLocationHolder.noteGround(place.lat, place.lon, it) }
            val altM = when (height) {
                Height.Ground, Height.FromSource -> null
                is Height.AboveSea -> height.m
                is Height.AboveGround -> ground?.let { it + maxOf(height.m, io.github.jasondorjeshort.dystopo.dem.Horizon.EYE_HEIGHT_M) }
            }
            app.map.onMain { ViewLocationHolder.setHeight(height, altM) }
        }
        Thread.sleep(300) // the views' composition following the change
        return Response.json(app.map.onMain { ViewLocationHolder.json() })
    }
}
