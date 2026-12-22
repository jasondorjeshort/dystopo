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
 * [whenReady] holds the routes waiting for a network to be planned again on it.
 */
object GraphBuilds {
    private const val PACK = "pack:"

    /** The id of pack [name]'s network among the builds (an area's is its record's id). */
    fun packId(name: String): String = PACK + name

    /** The pack's name in [id], null for an area's. */
    fun packOf(id: String): String? = if (id.startsWith(PACK)) id.removePrefix(PACK) else null

    /** A network owed: [why] (`missing`, `stale`, `format`, or `requested`), its state [now] and what starts (or adopts) its build. */
    class Owing(val id: String, val name: String, val why: String, val now: () -> GraphBuild?, val start: () -> GraphBuild)

    fun owed(app: DystopoApp): List<Owing> =
        RoutePlanner.owed(app) + AreaRouting.owed(app).map { (r, why) -> Owing(r.id, r.name, why, { AreaRouting.stateOf(r) }, { AreaRouting.ensure(app, r) }) }

    /** The user's Cancel of [id]'s build (the notification's); true when one was running. */
    fun cancel(app: DystopoApp, id: String): Boolean = packOf(id)?.let { RoutePlanner.cancelBuild(app, it) } ?: AreaRouting.cancelBuild(app, id)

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

    /**
     * T559 (2): what runs once when a network is next ready: the route the card answered on discs, or failed, while it built past
     * the plan's wait is planned again on it ([RouteSession]). One per network (the latest route's); fired on the build's thread,
     * so the callback only hands its work on.
     */
    private val waiters = ConcurrentHashMap<String, () -> Unit>()
    @Volatile private var lastReady: Map<String, Any?>? = null

    /** Runs [then] once when [id]'s network is ready, at once when [ready] says it is already. */
    fun whenReady(id: String, ready: () -> Boolean, then: () -> Unit) {
        waiters[id] = then
        if (ready()) fire(id)
    }

    fun fire(id: String) {
        val cb = waiters.remove(id) ?: return
        lastReady = linkedMapOf("area" to id, "at" to System.currentTimeMillis())
        runCatching { Log.i(RoutePlanner.TAG, "route network $id ready: the route answered while it built is planned again") }
        runCatching { cb() }.onFailure { Log.w(RoutePlanner.TAG, "the re-plan after $id's graph", it) }
    }

    /** `GET /route/status` `areaRouting.replan`: the networks a route waits for, and the last one that fired. */
    fun replanJson(): Map<String, Any?> = linkedMapOf("waiting" to waiters.keys.toList(), "last" to lastReady)
}
