package io.github.jasondorjeshort.dystopo.app.routing

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import java.util.concurrent.ConcurrentHashMap

/**
 * T559: one route network's build as the notified stage watches it ([io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker]):
 * an area's ([AreaRouting.AreaState]) or a pack's ([RoutePlanner.State], its id [GraphBuilds.packId]).
 */
interface GraphBuild {
    val buildId: String
    val buildName: String
    val status: String
    /** Partitions built of an area, tiles read of a pack or of an area built in one pass. */
    val done: Int
    val total: Int
    val busy: Boolean
}

/**
 * T559 (issue #39; ADR 0071 rules 1 and 3): the route networks owed on this phone, the packs' and the areas', for the one build
 * stage that runs under the "Building routes" notification. Packs first: a route's end takes a pack before an area, and a pack's
 * graph is the shorter build. A pack's graph is owed when its file is there but not current (its format, or the pack changed), or
 * when a use this process made it build; a pack never routed on has no graph and owes none at an opening (T149: built on first use).
 *
 * T578b: first of all come the pieces one route lacks ([RouteAsk], its id [RouteAsk.ID]).
 *
 * [whenEnded] holds the routes waiting for a network.
 */
object GraphBuilds {
    private const val PACK = "pack:"

    /** The id of pack [name]'s network among the builds (an area's is its record's id). */
    fun packId(name: String): String = PACK + name

    /** The pack's name in [id], null for an area's. */
    fun packOf(id: String): String? = if (id.startsWith(PACK)) id.removePrefix(PACK) else null

    private const val DOWNLOAD = "download:"

    /** T578b: the id a route waits by for the download over area [id] to end, however it does ([RoutePieces.loading]). */
    fun downloadId(id: String): String = DOWNLOAD + id
    fun isDownload(id: String): Boolean = id.startsWith(DOWNLOAD)

    /** Pure (`GraphBuildsTest`): whether the download [id] names has ended, by the area one is [running] in now. */
    fun downloadEnd(id: String, running: String?): End? = if (running != null && id == downloadId(running)) null else End.READY

    /** A network owed: [why] (`missing`, `stale`, `format`, or `requested`), its state [now] and what starts (or adopts) its build. */
    class Owing(val id: String, val name: String, val why: String, val now: () -> GraphBuild?, val start: () -> GraphBuild)

    fun owed(app: DystopoApp): List<Owing> =
        listOfNotNull(RouteAsk.now?.plan?.takeIf { it.busy }?.let { p -> Owing(RouteAsk.ID, ROUTE_ASK_NAME, "route", { RouteAsk.now?.plan }, { p }) }) + // one build a plan, however often it asks
        RoutePlanner.owed(app) + AreaRouting.owed(app).map { (r, why) -> Owing(r.id, r.name, why, { AreaRouting.stateOf(r) }, { AreaRouting.ensure(app, r) }) }

    /** The user's Cancel of [id]'s build (the notification's); true when one was running. */
    fun cancel(app: DystopoApp, id: String): Boolean = if (id == RouteAsk.ID) RouteAsk.cancel() else packOf(id)?.let { RoutePlanner.cancelBuild(app, it) } ?: AreaRouting.cancelBuild(app, id)

    /** T473: the last build started this process (past the check that its file is current), for `GET /route/status` `build`. */
    @Volatile var last: GraphBuild? = null

    /** The network the notified stage takes up now, so its own load does not ask the work a second time ([askUnlessWatched]). */
    @Volatile var watched: String? = null

    /**
     * [id]'s load found its graph not current: on screen the build-only work is asked, so the build that follows runs under its
     * notification; not when the stage itself started the load (one more run would only find nothing owed).
     */
    fun askUnlessWatched(id: String, why: String) {
        if (watched == id || !io.github.jasondorjeshort.dystopo.app.Foreground.started) return
        runCatching { io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker.askBuild(why) }
    }

    /**
     * Pure (`GraphBuildsTest`): why a pack's graph is owed, or null. [file]: what is on storage (`missing`, `stale`, `format`, or
     * null for a current one); [status]: the pack's state this process, null without one; [building]: that state is past its check
     * of the file, so it builds; [held]: a Cancel or a refusal marks the pack at these archives.
     */
    fun packOwes(file: String?, status: String?, busy: Boolean, building: Boolean, held: Boolean): String? = when {
        status != null && busy -> file ?: if (building) "requested" else null
        status != null || held || file == "missing" -> null
        else -> file
    }

    // ---- Routes waiting for a network ----

    /** How a network's build ended: open now; no longer on the phone or in use; refused by the heap guard; cancelled by the user; failed. */
    enum class End { READY, GONE, REFUSED, CANCELLED, FAILED }

    /** Pure: how a build in [status] ended (null status: there is none any more), or null while it goes on. */
    fun endOf(status: String?): End? = when (status) {
        null -> End.GONE
        "ready" -> End.READY
        "refused" -> End.REFUSED
        "cancelled" -> End.CANCELLED
        "error" -> End.FAILED
        else -> null
    }

    /** T578a, pure: the status a build's end is told by: a network that lacks only the blocks of a [failure] whose tiles could not be read is ready for the route that waits. */
    internal fun ending(status: String, failure: RoutePieces.Failure?, net: PieceNet?): String = if (status == "error" && failure?.stopped == false && net != null) "ready" else status

    /** How [id]'s build has ended, or null while it goes on. */
    fun endNow(id: String): End? = if (isDownload(id)) downloadEnd(id, io.github.jasondorjeshort.dystopo.app.areas.AreaDownload.job?.takeIf { it.running }?.id) else if (id == RouteAsk.ID) endOf(RouteAsk.now?.status) else endOf(packOf(id)?.let { RoutePlanner.statusOf(it) } ?: if (packOf(id) == null) AreaRouting.statusOf(id) else null)

    /**
     * T559 (2): what runs once when a network's build ends, however it ends: the route the card answered without it is planned
     * again, or its line stops saying the build goes on ([RouteSession]). One per network (the latest route's); run on the build's
     * thread, so the callback only hands its work on.
     */
    private val waiters = ConcurrentHashMap<String, (End) -> Unit>()
    @Volatile private var lastEnd: Map<String, Any?>? = null

    /** Runs [then] once when [id]'s build ends, at once when [now] says it already has. */
    fun whenEnded(id: String, now: () -> End? = { endNow(id) }, then: (End) -> Unit) {
        waiters[id] = then
        now()?.let { ended(id, it) }
    }

    fun ended(id: String, how: End) {
        val cb = waiters.remove(id) ?: return
        lastEnd = linkedMapOf("area" to id, "at" to System.currentTimeMillis(), "end" to how.name.lowercase())
        runCatching { Log.i(RoutePlanner.TAG, "route network $id: its build ended (${how.name.lowercase()}), a route waits for it") }
        runCatching { cb(how) }.onFailure { Log.w(RoutePlanner.TAG, "the route waiting for $id's graph", it) }
    }

    /** `GET /route/status` `areaRouting.replan`: the networks a route waits for, the last build that ended for one, and what the card did. */
    fun replanJson(): Map<String, Any?> = linkedMapOf("waiting" to waiters.keys.toList(), "last" to lastEnd, "card" to RouteSession.lastReplan)
}
