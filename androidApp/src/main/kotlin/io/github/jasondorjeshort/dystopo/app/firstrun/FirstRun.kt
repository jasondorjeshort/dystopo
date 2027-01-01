package io.github.jasondorjeshort.dystopo.app.firstrun

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.OnlineRoutes
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.packs.PackManager
import io.github.jasondorjeshort.dystopo.app.packs.PacksUi
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.OfflineMapList
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_INTERRUPTED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_PAUSED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_STOPPED
import io.github.jasondorjeshort.dystopo.app.areas.aroundHereName
import io.github.jasondorjeshort.dystopo.app.areas.circleDetail
import io.github.jasondorjeshort.dystopo.app.areas.aboutSize
import io.github.jasondorjeshort.dystopo.app.areas.regionArea
import io.github.jasondorjeshort.dystopo.areas.AreaDetail
import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.render.ContourUnits
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * T79: the first run on a real phone. A fresh install has no pack and no server; the map then shows the
 * first-run card ([FirstRunCard]) with the ways to get a map, each with one sentence and one of them primary
 * ([firstRunChoices], T220, the survey `first-run-and-share.md`), each reachable through the UI alone:
 * - "Download the map around me": the phone's location (the last fix, else the last known location, else
 *   waiting up to [LOCATION_WAIT_MS] for one) and a box of [HALF_SIDE_KM] around it downloaded as an area of tiles ([aroundMeArea],
 *   [AreaDownload.start]), from the server or, with none set, from the public sources: the same as the editor's Download.
 * - T80 "Just look at the map" ([showAroundMe]; "Show the map around me" until T220): the camera to the location, the map read live from the
 *   sources (or the server), nothing saved.
 * - "Choose from server": the pack list with T53's "From server" section open.
 * - "Import pack files": the system file picker ([ImportPicker]) for a `-dem.pmtiles` and an optional
 *   `-outdoors.pmtiles` ([PackManager.importArea]).
 * The server itself is set and tested in Settings › Sources ([Sources]).
 *
 * The location permission is asked when the app starts ([io.github.jasondorjeshort.dystopo.app.MainActivity]); a tap
 * without it says why and what else there is.
 *
 * Debug routes in [FirstRunRoutes]: `GET /firstrun`, `POST /firstrun/download`, `POST /firstrun/test`, `POST /firstrun/dismiss`.
 */
object FirstRun {
    /** "Not now" on the card: hidden for this session (the plain no-pack message shows instead). */
    var dismissed by objectStateOf(false)

    /** A line under the card's buttons (what the last action did or why it could not). */
    var message by objectStateOf<String?>(null)

    /** The "around me" step before the area's download takes over: idle, locating, starting, started, failed. */
    @Volatile var aroundMe: String = "idle"
        private set
    @Volatile var lastBox: PackBounds? = null
        private set
    @Volatile var lastFix: Map<String, Any?>? = null
        private set

    const val HALF_SIDE_KM = 8.0
    const val LOCATION_WAIT_MS = 30_000L

    /**
     * T220: what "Download the map around me" would bring, for the card's "Uses about N MB of data": the phone's own plan of
     * the 16 km box at the fix it already has. Null with no fix or no source: the card then names no size. No wait for a fix and
     * no permission asked for this.
     */
    @Volatile var estimateBytes: Long? = null
        private set
    @Volatile private var estimateKey: String? = null
    @Volatile private var estimateTriedAt = 0L
    private val estimating = AtomicBoolean(false)
    private const val ESTIMATE_EVERY_MS = 5_000L

    /** Off the UI thread and at most every [ESTIMATE_EVERY_MS]; the card calls it while it is up. */
    fun refreshEstimate(app: DystopoApp = DystopoApp.instance) {
        val now = System.currentTimeMillis()
        if (now - estimateTriedAt < ESTIMATE_EVERY_MS || !estimating.compareAndSet(false, true)) return
        estimateTriedAt = now
        Thread({
            try {
                val server = OnlineService.get(app).fetcher?.server
                val fix = app.map.lastLocation ?: lastKnown(app)
                if (server == null) estimateBytes = null
                if (server != null && fix != null) {
                    val key = "$server ${(fix.latitude * 100).roundToInt()} ${(fix.longitude * 100).roundToInt()}" // about a kilometre
                    if (key != estimateKey) {
                        estimateBytes = AreaDownload.plan(aroundMeArea(boxAround(fix.latitude, fix.longitude, HALF_SIDE_KM), null), withLessDetail = false).bytes
                        estimateKey = key
                    }
                }
            } catch (e: RuntimeException) {
                Log.w(PackManager.TAG, "first-run estimate failed", e)
                estimateBytes = null
            } finally {
                estimating.set(false)
            }
        }, "dystopo-firstrun-size").apply { isDaemon = true }.start()
    }

    /**
     * True while the phone holds no map, once the packs and the areas have been read (what the card is for). T332: a
     * downloaded area counts as a held map as a region does ([MapMessage]); before, only a region did.
     */
    fun noPack(app: DystopoApp = DystopoApp.instance): Boolean = mapMessage(app, null).firstRun

    /**
     * T332: the boxes of the open regions (their elevation and vector archives). T359 (ADR 0066 build task 5): the lookup's
     * maps ([io.github.jasondorjeshort.dystopo.app.PackSet.holdings], in memory: each archive's box).
     */
    private fun regionBoxes(app: DystopoApp): List<PackBounds> =
        app.tiles.packs.holdings().filter { it.kind == io.github.jasondorjeshort.dystopo.packs.Holdings.Kind.MAP }
            .flatMap { listOfNotNull(it.dem?.bounds, it.vector?.bounds) }

    /**
     * T332: the boxes of the downloaded areas that hold tiles ([MapMessage.heldArea]). Read from the records, not the
     * lookup's areas: they are asked before the tiles' index is read, and by their boxes (`Areas.areaHoldings` goes by the tiles held).
     */
    private fun areaBoxes(): List<PackBounds> =
        Areas.list.filter { MapMessage.heldArea(it) && drawsMap(it) }.mapNotNull { runCatching { it.area.bounds }.getOrNull() }

    /** T434: a roads row is no map of the place, and peak names are none. */
    private fun drawsMap(r: Areas.Record): Boolean = !Areas.peakNames(r) && !io.github.jasondorjeshort.dystopo.app.areas.RoadsRows.routingOnly(r)

    /**
     * T359: an online source draws the view: the lookup's online member ([io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.onlineMember])
     * allows a fetch now, which reads the one network rule. Before, a source being set was enough, so with direct reading
     * on and no network a phone that holds only an area got no message (T332's
     * follow-up). Cached for a second: the map screen asks every half second.
     */
    private fun onlineDraws(app: DystopoApp): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - onlineAt < 1_000) return onlineNow
        onlineNow = runCatching { app.tiles.online?.onlineMember()?.allowed == true }.getOrDefault(app.tiles.online != null)
        onlineAt = now
        return onlineNow
    }

    @Volatile private var onlineAt = Long.MIN_VALUE / 2
    @Volatile private var onlineNow = false

    /** T332: the map's message for the visible box [view] ([MapMessage.choose]); the boxes are in memory, so any thread. */
    fun mapMessage(app: DystopoApp, view: PackBounds?): MapMessage = MapMessage.choose(
        opened = io.github.jasondorjeshort.dystopo.app.areas.Areas.isRead,
        regions = regionBoxes(app), areas = areaBoxes(), view = view, online = onlineDraws(app), // T359: a fetch allowed, not a source set
        firstUnfinished = !dismissed && MapMessage.firstUnfinished(Areas.list.filter { it.pack == null && it.opaque == null && drawsMap(it) }, AreaDownload::isUnderWay) { own }, // T590b
    )

    /** T332: what the map last chose (`GET /firstrun` `mapMessage`), set by the map screen each half second. */
    @Volatile var lastMessage: MapMessage? = null

    /** T418: the chip's source word for the view as last read with [lastMessage] ([MapMessage.blank] decides the outside line). */
    @Volatile var lastSource: String? = null
    @Volatile var lastView: PackBounds? = null

    /** Starts "Download the map around me" on a background thread ([lat]/[lon]: debug override of the fix). */
    fun downloadAroundMe(lat: Double? = null, lon: Double? = null): Map<String, Any?> {
        val app = DystopoApp.instance
        if (OnlineService.get(app).fetcher == null) {
            // T80: only when the phone's own source reading is off (no server and direct sources disabled).
            message = "Set your Dystopo server in ${Screens.SETTINGS} › ${Screens.SOURCES} first, then tap Download again."
            app.map.onMain { SettingsUi.open(io.github.jasondorjeshort.dystopo.app.settings.SettingsLayout.SERVER_GROUP) } // T103: the page with the server field
            return json()
        }
        if (aroundMe == "locating" || areaUnderWay()) return json()
        aroundMe = "locating"
        message = FINDING_LOCATION
        Thread({
            try {
                val fix = if (lat != null && lon != null) Triple(lat, lon, "given") else waitForFix(app)
                    ?: throw IllegalStateException(if (hasPermission(app)) "No location yet: go outside or turn on location, then try again." else "Location permission is off: allow it for Dystopo, or ${if (AppSettings.server.isNotEmpty()) "choose a map from the server" else "import a map"}.")
                lastFix = mapOf("lat" to fix.first, "lon" to fix.second, "source" to fix.third)
                val box = boxAround(fix.first, fix.second, HALF_SIDE_KM)
                lastBox = box
                aroundMe = "starting"
                message = null
                runCatching { app.map.setCamera(fix.first, fix.second, 11.0, 0.0, 0.0) }
                val name = aroundHereName(java.time.LocalDate.now())
                val area = aroundMeArea(box, name)
                // One that failed here is tried again: a second area of the same place would come beside it.
                val again = waiting().firstOrNull { sameSpot(it.area.bounds, box) }
                areaId = (again?.id ?: area.id).also(::keepOwn)
                if (again != null) AreaDownload.startOrQueue(again) else AreaDownload.start(area, name)
                aroundMe = "started"
                message = null
            } catch (e: Exception) {
                Log.w(PackManager.TAG, "download around me failed", e)
                aroundMe = "failed"
                message = e.message ?: e.javaClass.simpleName
            }
        }, "dystopo-firstrun").apply { isDaemon = true }.start()
        return json()
    }

    /** T589: the area that "Download the map around me" made last; its record says how it stands. */
    @Volatile private var areaId: String? = null

    /**
     * T590b: the ids of the areas that the card started and that are on the list still, kept over a restart: one of them that failed keeps the card
     * ([MapMessage.firstUnfinished]). Written before the download begins.
     */
    private val own: Set<String> get() = ownIds ?: ownPrefs().getStringSet(OWN, null).orEmpty().toSet().also { ownIds = it }
    @Volatile private var ownIds: Set<String>? = null
    private fun ownPrefs() = DystopoApp.instance.getSharedPreferences("dystopo-firstrun", Context.MODE_PRIVATE)
    private const val OWN = "areas"

    private fun keepOwn(id: String) {
        val listed = Areas.list.mapTo(HashSet()) { it.id }
        val ids = own.filterTo(LinkedHashSet()) { it in listed } + id
        ownIds = ids
        ownPrefs().edit().putStringSet(OWN, ids).apply()
    }

    private fun areaUnderWay(): Boolean = areaId?.let { Areas.get(it) }?.let { firstMap(it).downloading } == true

    /** The areas of tiles that are on their way to be a map of this phone, or failed to be one (T590b: the card's own also with a part saved, T637: and while it is tried again): with no map held, the first map is among them. */
    private fun waiting(): List<Areas.Record> = Areas.list.filter { it.pack == null && it.opaque == null && drawsMap(it) && (!MapMessage.heldArea(it) || MapMessage.open(it, AreaDownload::isUnderWay) && it.id in own) }

    private fun firstMap(r: Areas.Record): FirstMap {
        val job = AreaDownload.job?.takeIf { it.id == r.id && it.running }
        return firstMapOf(r, (job?.json()?.get("percent") as? Number)?.toDouble(), running = job != null, tapped = AreaDownload.isUnderWay(r.id))
    }

    /** The area the card speaks of, from the saved records, so the same after a restart: one that downloads, else the card's own, else the newest. */
    private fun firstMap(): Pair<Areas.Record, FirstMap>? {
        val all = waiting().map { it to firstMap(it) }
        return all.firstOrNull { it.second.downloading } ?: all.firstOrNull { it.first.id == areaId } ?: all.maxByOrNull { it.first.createdAt }
    }

    /** What the card says now ([firstRunView]). */
    internal fun view(app: DystopoApp = DystopoApp.instance): FirstRunView {
        val m = PackManager.get(app)
        return firstRunView(if (m.importRunning) importLine(m.importState) else null, aroundMe, firstMap()?.second, catalogue = m.downloads.activeCount() > 0)
    }

    /**
     * T80: "Just look at the map": the camera goes to the phone's location at [SHOW_ZOOM] and the card steps
     * aside for the session; with no server and no pack the map there comes straight from the public sources
     * ([io.github.jasondorjeshort.dystopo.app.online.DirectSources]), nothing is saved for offline use.
     */
    fun showAroundMe(lat: Double? = null, lon: Double? = null): Map<String, Any?> {
        val app = DystopoApp.instance
        if (aroundMe == "locating") return json()
        aroundMe = "locating"
        message = FINDING_LOCATION
        Thread({
            try {
                val fix = if (lat != null && lon != null) Triple(lat, lon, "given") else waitForFix(app)
                    ?: throw IllegalStateException(if (hasPermission(app)) "No location yet: go outside or turn on location, then try again." else "Location permission is off: allow it for Dystopo, or import a map.")
                lastFix = mapOf("lat" to fix.first, "lon" to fix.second, "source" to fix.third)
                app.map.setCamera(fix.first, fix.second, SHOW_ZOOM, 0.0, 0.0)
                aroundMe = "shown"
                message = null
                app.map.onMain { dismissed = true }
            } catch (e: Exception) {
                Log.w(PackManager.TAG, "show around me failed", e)
                aroundMe = "failed"
                message = e.message ?: e.javaClass.simpleName
            }
        }, "dystopo-firstrun-show").apply { isDaemon = true }.start()
        return json()
    }

    /** Map zoom of "Just look at the map" (DEM tiles one zoom deeper: 3DEP 1 m lidar is read from z13 tiles). */
    const val SHOW_ZOOM = 12.0

    fun chooseFromServer() {
        // Without a server the pack list's "From server" status says so and links to Settings › Sources.
        PacksUi.catalogOpen = true
        PacksUi.fitRequest++
        PacksUi.visible = true
    }

    /** A square box of 2 x [halfKm] around a point; at the 180th meridian its side of it. */
    fun boxAround(lat: Double, lon: Double, halfKm: Double): PackBounds {
        val dLat = halfKm / 110.57
        val dLon = halfKm / (111.32 * cos(lat * PI / 180).coerceAtLeast(0.05))
        return PackBounds((lon - dLon).coerceAtLeast(-180.0), (lat - dLat).coerceAtLeast(-85.0), (lon + dLon).coerceAtMost(180.0), (lat + dLat).coerceAtMost(85.0))
    }

    private fun hasPermission(app: DystopoApp) =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** The map's last fix, else the newest last-known location, else the first fix within [LOCATION_WAIT_MS]. */
    private fun waitForFix(app: DystopoApp): Triple<Double, Double, String>? {
        val deadline = System.currentTimeMillis() + LOCATION_WAIT_MS
        while (true) {
            app.map.lastLocation?.let { return Triple(it.latitude, it.longitude, "fix") }
            lastKnown(app)?.let { return Triple(it.latitude, it.longitude, "lastKnown:${it.provider}") }
            if (!hasPermission(app) || System.currentTimeMillis() > deadline) return null
            Thread.sleep(500)
        }
    }

    @android.annotation.SuppressLint("MissingPermission") // checked just below; a SecurityException is caught too
    private fun lastKnown(app: DystopoApp): Location? {
        if (!hasPermission(app)) return null
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return runCatching {
            lm.getProviders(true).mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }
        }.getOrNull()
    }

    /**
     * T418: the outside line's place for `GET /firstrun`: its rectangle (dp from the root's top left) and the
     * map's controls on screen it meets (`overlaps`, by name; empty when it covers none of them); null while it is not shown.
     */
    private fun hintJson(app: DystopoApp): Map<String, Any?>? {
        if (FirstRunCardState.text != OUTSIDE_TEXT) return null
        val r = FirstRunCardState.hintRectPx
        val d = app.resources.displayMetrics.density
        val rects = runCatching { app.map.onMain { controlRects() } }.getOrNull()
        return linkedMapOf(
            "rectDp" to r?.map { Math.round(it / d) },
            "overlaps" to if (r != null && rects != null) hintOverlaps(r, rects) else null,
        )
    }

    fun json(): Map<String, Any?> {
        val app = DystopoApp.instance
        val m = PackManager.get(app)
        val online = OnlineService.get(app)
        val view = view(app)
        val choices = firstRunChoices(AppSettings.server, online.isDirect, estimateBytes, AppSettings.units, view.downloading)
        return linkedMapOf(
            "noPack" to noPack(app),
            // T332: the rule's inputs and what the map chose last (`opening`, `nothingHeld`, `nothingHeldOnline`, `outside`, `none`).
            "mapHolds" to linkedMapOf(
                "opened" to io.github.jasondorjeshort.dystopo.app.areas.Areas.isRead, "regions" to app.tiles.packs.regions.size, "areas" to areaBoxes().size,
                "online" to onlineDraws(app), "sourceSet" to (app.tiles.online != null), // T359: the rule's `online` is a fetch allowed now
            ),
            "mapMessage" to lastMessage?.code, "textShown" to FirstRunCardState.text, "actionShown" to FirstRunCardState.action,
            "viewSource" to lastSource, "blank" to lastSource?.let { MapMessage.blank(it) }, // T418: the chip's source; nothing draws but the overview
            "hint" to hintJson(app), // T418: the outside line's rectangle and what it meets
            "viewInside" to lastView?.let { v -> MapMessage.covers(regionBoxes(app) + areaBoxes(), v) },
            "dismissed" to dismissed,
            "cardVisible" to FirstRunCardState.visible, "cardYieldedTo" to FirstRunCardState.yieldedTo, // T106
            // T320: how far the card's body scrolls in the room the layout rule gives it, and whether its links scroll with it.
            "cardScrollMaxPx" to FirstRunCardState.scrollMaxPx(), "cardAllScroll" to FirstRunCardUiState.allScroll,
            // T220: what the card draws, in its order: the state's sentence, the choices, the primary one, the way back.
            "title" to view.title, "downloading" to view.downloading, "line" to view.line,
            "body" to firstRunBody(AppSettings.server, online.isDirect, if (online.isDirect) online.direct.notice() else null),
            "choices" to choices.map { it.toMap() },
            "primary" to choices.firstOrNull { it.weight == ChoiceWeight.FILLED }?.id,
            "notNowLine" to NOT_NOW_LINE,
            "estimateBytes" to estimateBytes,
            "server" to AppSettings.server.ifEmpty { null },
            "direct" to OnlineService.get(app).isDirect, // T80: no server, the phone reads the sources itself
            "message" to message,
            "aroundMe" to aroundMe, "fix" to lastFix,
            "box" to lastBox?.let { listOf(it.minLon, it.minLat, it.maxLon, it.maxLat) },
            "area" to (areaId?.let { Areas.get(it) } ?: firstMap()?.first)?.let { linkedMapOf("id" to it.id, "name" to it.name, "state" to it.state, "error" to it.error, "line" to firstMap(it).line) }, // T589
            "import" to m.importState,
            "serverTest" to Sources.test,
            "assets" to BundledAssets.last, // T80
            "packs" to m.list().map { it.info.name },
        )
    }

    /** Sets the server like `POST /settings?server=` (validated, [CleartextPolicy] included); error message or null. Call off the main thread. */
    fun setServer(value: String): String? = OnlineRoutes.setServer(DystopoApp.instance, value)
}

/** T589: [box] as the area that "Download the map around me" downloads, at the detail the editor opens a circle of its size with ([circleDetail]). Pure, tested. */
internal fun aroundMeArea(box: PackBounds, name: String?): AreaOfInterest = regionArea(box, AreaDetail.byKey(circleDetail(FirstRun.HALF_SIDE_KM * 1_000))!!, name)

/** Whether [a] is the same map around a person as [b]: no edge is more than about a kilometre off. Pure, tested. */
internal fun sameSpot(a: PackBounds, b: PackBounds): Boolean {
    val lon = 0.01 / cos(b.minLat * PI / 180).coerceAtLeast(0.05)
    return kotlin.math.abs(a.minLat - b.minLat) < 0.01 && kotlin.math.abs(a.maxLat - b.maxLat) < 0.01 && kotlin.math.abs(a.minLon - b.minLon) < lon && kotlin.math.abs(a.maxLon - b.maxLon) < lon
}

/** An area that is to be the phone's first map: whether it is [downloading], and its [line] on the card (null once it is over, or was cancelled). */
internal data class FirstMap(val downloading: Boolean, val line: String?)

/**
 * How [r], an area with no map on the phone yet, stands: [running], its download is at work, [percent] of it done; [tapped], or its tap is
 * stored and it goes on. One that the app's end or the background cut short goes on by its tap; one that stopped for another reason has failed
 * until it is at work again, though it may try again by itself. T590b: while no download is at work (the server cannot be reached, or its turn has
 * not come) the line has the word of the area's row. Pure, tested.
 */
internal fun firstMapOf(r: Areas.Record, percent: Double?, running: Boolean, tapped: Boolean): FirstMap {
    val cutShort = r.error == null || r.error == RESUME_INTERRUPTED || r.error == RESUME_PAUSED
    return when {
        running || r.state == "pending" || r.state == "downloading" || r.state == "partial" && tapped && cutShort ->
            FirstMap(true, if (running) "Downloading ${r.name}" + (percent?.let { ": ${it.toInt().coerceIn(0, 99)}%" } ?: "") else "${r.name}: ${OfflineMapList.WAITING}")
        r.state == "failed" || r.state == "refused" || r.state == "partial" -> {
            // "Press Retry" is of the area's row; the card's own button is back beside this line.
            val why = r.error?.takeIf { it != RESUME_STOPPED }?.removePrefix("The download paused: ")
            FirstMap(false, "Download failed" + (why?.let { ": $it" } ?: ""))
        }
        else -> FirstMap(false, null)
    }
}

/** What the first-run card says of a map on its way: its [title], its progress or failure [line], and whether one is [downloading] or copied in (no second one is offered then). */
internal data class FirstRunView(val title: String, val downloading: Boolean, val line: String?)

/**
 * The owner, 2026-12-30: while the first map comes the card says so and offers no second download; both are back when it failed or was
 * cancelled. [aroundMe] is [FirstRun.aroundMe]: while the location is looked for nothing downloads yet. [importing]: the line of files being
 * copied in; [catalogue]: a map chosen from the server is on its way; [area]: the area of tiles that is to be the first map. Pure, tested.
 */
internal fun firstRunView(importing: String?, aroundMe: String, area: FirstMap?, catalogue: Boolean): FirstRunView {
    val downloading = importing != null || aroundMe == "starting" || area?.downloading == true || catalogue
    val line = when {
        importing != null -> importing
        aroundMe == "locating" -> FINDING_LOCATION
        area?.downloading == true -> area.line
        downloading -> "Downloading a map..."
        else -> area?.line
    }
    val title = if (importing != null) TITLE_IMPORTING else if (downloading) TITLE_DOWNLOADING else TITLE_NO_MAP
    return FirstRunView(title, downloading, line)
}

internal const val TITLE_NO_MAP = "No map on this phone yet"
internal const val TITLE_DOWNLOADING = "Downloading your first map"
internal const val TITLE_IMPORTING = "Importing your first map"
internal const val FINDING_LOCATION = "Finding your location..."

/** T220: how much a choice on the card asks for attention: filled (the primary one), outlined, or a text action. */
internal enum class ChoiceWeight(val json: String) { FILLED("filled"), OUTLINED("outlined"), TEXT("text") }

/** T220: one way to a map on the first-run card, with the one sentence that says what it does. */
internal data class FirstRunChoice(val id: String, val label: String, val sentence: String, val weight: ChoiceWeight) {
    fun toMap(): Map<String, Any?> = linkedMapOf("id" to id, "label" to label, "sentence" to sentence, "weight" to weight.json, "primary" to (weight == ChoiceWeight.FILLED))
}

/** T220: what "Not now" means for later, under the card's links. */
internal const val NOT_NOW_LINE = "You can download later from ${Screens.OFFLINE_MAPS}."

/**
 * T220 (the survey `first-run-and-share.md`, the critic's objection 16): the card's choices in order. The size is said
 * only when [sizeBytes] is known and names no network type (ADR 0023); the box's width follows the units setting
 * (ADR 0022). "Choose from server" is the server flow's entry, so it shows when a server is set. While the first map is
 * [downloading] the map around me is not offered, and no choice is the primary one. Pure, tested.
 */
internal fun firstRunChoices(server: String, direct: Boolean, sizeBytes: Long?, units: ContourUnits, downloading: Boolean = false): List<FirstRunChoice> = buildList {
    val width = if (units == ContourUnits.FEET) "${(FirstRun.HALF_SIDE_KM * 2 / 1.609344).roundToInt()} mi" else "${(FirstRun.HALF_SIDE_KM * 2).roundToInt()} km"
    val size = sizeBytes?.let { " Uses about ${aboutSize(it)} of data." } ?: ""
    if (!downloading) add(FirstRunChoice("download", "Download the map around me", "Saves about $width around you on this phone so it works without signal.$size", ChoiceWeight.FILLED))
    if (direct || server.isNotEmpty()) add(FirstRunChoice("look", "Just look at the map", "Moves the map to where you are. It loads over the network as you look and is not saved.", ChoiceWeight.OUTLINED))
    if (server.isNotEmpty()) add(FirstRunChoice("server", "Choose from server", "Pick from the maps your server already has.", ChoiceWeight.TEXT))
    add(FirstRunChoice("import", "Import", "Use map files you already have.", ChoiceWeight.TEXT))
}

/**
 * T220: the card's one sentence for each of its four states; the provider names moved to Settings › Sources (the credit
 * line on the map still names every source in view), [notice] is ADR 0023's. Pure, tested.
 */
internal fun firstRunBody(server: String, direct: Boolean, notice: String?): String = when {
    server.isNotEmpty() -> "Server: $server"
    direct && notice != null -> notice
    direct -> "The map comes straight from public sources, named in ${Screens.SETTINGS} › ${Screens.SOURCES}."
    else -> "No server set: set one in ${Screens.SETTINGS} › ${Screens.SOURCES} to download maps, or import map files you have."
}

/** What the card last drew (for `GET /firstrun`). */
internal object FirstRunCardState {
    @Volatile var visible = false
    /** T106: why the card is not shown although it would be (`bottomCards`: a trip, a route or navigation owns the bottom). */
    @Volatile var yieldedTo: String? = null

    /** T332: the centred line drawn instead of the card (the no-map text or the outside line), and its action's label. */
    @Volatile var text: String? = null
    @Volatile var action: String? = null

    /** T418: the outside line's rectangle as last drawn (px from the root's top left). */
    @Volatile var hintRectPx: FloatArray? = null

    /**
     * T320: the card's scrolling body as last measured (its height on screen, px) and its scroll state, for the layout
     * rule's input (`MapLayout`): the card's whole height is its height and what the body scrolls, its fixed part its height
     * less the body. Main thread.
     */
    var bodyPx = 0
    var scroll: androidx.compose.foundation.ScrollState? = null

    /**
     * T320: the card's fixed part (all but the scrolling body, px) as last measured with the links outside the scroll; the
     * rule's least is it and two lines. Kept while [FirstRunCardUiState.allScroll], which measures no fixed part, so the choice cannot flip back.
     */
    var fixedPx = 0

    /**
     * T323: where the first action (the filled one while there is one) ends in the body (px from the body's top: the heading, the sentence and the button
     * whole), 0 until measured. The rule keeps this much of the body before the ladder hides anything ([OverlayCard.keep]).
     */
    var actionEndPx = 0
    var headTopRoot = Float.NaN
    var actionBottomRoot = Float.NaN
    fun headTop(y: Float) { headTopRoot = y; refreshActionEnd() }
    fun actionBottom(y: Float) { actionBottomRoot = y; refreshActionEnd() }
    private fun refreshActionEnd() {
        // Both are in root coordinates and move together with the scroll, so their difference does not depend on it.
        if (!headTopRoot.isNaN() && !actionBottomRoot.isNaN() && actionBottomRoot > headTopRoot) actionEndPx = Math.round(actionBottomRoot - headTopRoot)
    }

    /** T320: how far the card's body scrolls, px (0 while it shows whole or is not up). */
    fun scrollMaxPx(): Int = scroll?.maxValue?.takeIf { it != Int.MAX_VALUE } ?: 0
}

/** T320: the first-run card's Compose state (a `*UiState` object, T240). */
internal object FirstRunCardUiState {
    /** The rule gave the card less than its least, so the links scroll with the choices (set by `MapLayout`). */
    var allScroll by objectStateOf(false)
}
