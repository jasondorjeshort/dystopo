package io.github.jasondorjeshort.dystopo.app.horizon

import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response
import io.github.jasondorjeshort.dystopo.horizon.Height
import io.github.jasondorjeshort.dystopo.horizon.HeightEntry
import io.github.jasondorjeshort.dystopo.horizon.TypedHeight
import io.github.jasondorjeshort.dystopo.horizon.ViewHeightParser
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
 * - T533: `POST /viewlocation?typed=<text>[&entry=agl|msl|air]` (default `msl`) is the height control's field: the text parsed
 *   by `ViewHeightParser` in the unit setting, set as `height=` is, or 400 with `refused`, the line the control shows. `height`
 *   adds `entry` (`ground|agl|msl|air`, the control's lit entry), `flightLevel` (a typed `FL<nnn>`'s number) and `line` (under the control).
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
        // T533: the control's field, `typed=` under `entry=`.
        val typed = q["typed"]?.let { t ->
            val entry = HeightEntry.byKey(q["entry"] ?: HeightEntry.ABOVE_SEA.key)?.takeIf { it != HeightEntry.GROUND } ?: return bad("entry must be agl, msl or air")
            when (val p = ViewHeightParser.parse(t, entry, io.github.jasondorjeshort.dystopo.app.AppSettings.units)) {
                is TypedHeight.Ok -> p
                is TypedHeight.Refused -> return Response.json(mapOf("error" to "not a height", "refused" to p.line), 400)
            }
        }
        val height = typed?.height ?: q["height"]?.let { Height.parse(it) ?: return bad("height must be ground, agl:<m> or msl:<m>") }
        when (q["source"]?.trim()?.lowercase()) {
            null -> if (height == null) return bad("give source=here|at, height= or typed=")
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
            // The ground at the place for an above-ground height (the held elevation, no download); T533: the control's own rule.
            val altM = ViewLocationHolder.altitudeOf(height, place.lat, place.lon)
            app.map.onMain { ViewLocationHolder.setHeight(height, altM, typed?.flightLevel) }
        }
        Thread.sleep(300) // the views' composition following the change
        return Response.json(app.map.onMain { ViewLocationHolder.json() })
    }
}
