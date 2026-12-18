package io.github.jasondorjeshort.dystopo.app.beenthere

import io.github.jasondorjeshort.dystopo.app.BuildConfig
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.Request
import io.github.jasondorjeshort.dystopo.app.Response

/**
 * T506 summit index debug routes (debug builds only, behind the loopback token; registered from
 * [io.github.jasondorjeshort.dystopo.app.Routes]):
 * - `GET /beenthere`: `version`, `loaded`, `started` (the pass after the first frame is set up), `running`, `pending` (a pass
 *   waiting for the screen: ADR 0071), `done` and `total` (the tracks of the pass under way or the last), `runs`, `packs` (the
 *   held vector maps' signature), `line` (the Background work list's line), `lastRun` (`at`, `why`, `ms`, `tracks`, `matched`,
 *   `todo`, `rebuilt`, `stopped`, `outside`, `partial`, `summits`); `summits` (one per summit, the latest first: `key`, `name`,
 *   `kind`, `lat`, `lon`, `eleM`, `heightFrom` `tag|dem`, `first`, `last`, `count`, `trackIds`); `tracks` (`id`, `status`
 *   `matched|partial|outside`, `reaches` with the summit's fields and `atMs`, `date`, `distanceM`, `demM`, `belowM`);
 *   `thresholds` (`reachM`, `heightM`, `tagOffDemM`, `zooms`, `chunkM`); `file` (`name`, `bytes`).
 * - `POST /beenthere/run[?force=1][&async=1][&holdMs=0..30000]`: a pass now over the stored tracks whatever the screen
 *   (`force` matches every track again). Without `async` it runs on the request's thread and answers like `GET /beenthere`
 *   with `run` (the pass's `lastRun`); with `async` it starts on the index's own thread and answers at once (`started`).
 *   `holdMs` waits that long before each track, so the Background work list can be seen while the pass runs.
 */
object BeenThereRoutes {
    fun handle(app: DystopoApp, r: Request): Response? {
        if (!r.path.startsWith("/beenthere") || !BuildConfig.DEBUG_ENDPOINTS) return null
        return when (r.method to r.path) {
            "GET" to "/beenthere" -> Response.json(BeenThereStore.json())
            "POST" to "/beenthere/run" -> {
                val hold = r.query["holdMs"]?.let { it.toLongOrNull()?.takeIf { h -> h in 0..30_000 } ?: return Response.json(mapOf("error" to "holdMs must be 0 to 30000"), 400) } ?: 0L
                val force = r.query["force"] == "1"
                if (r.query["async"] == "1") {
                    BeenThereStore.runAsync(app, "route", force, hold)
                    return Response.json(BeenThereStore.json() + mapOf("started" to true))
                }
                val run = BeenThereStore.run(app, "route", force, screen = false, holdMs = hold)
                Response.json(BeenThereStore.json() + mapOf("run" to run))
            }
            else -> Response.json(mapOf("error" to "unknown beenthere route"), 404)
        }
    }
}
