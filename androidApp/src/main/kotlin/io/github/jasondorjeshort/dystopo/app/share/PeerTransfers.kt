package io.github.jasondorjeshort.dystopo.app.share

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.areas.AreaDownload
import io.github.jasondorjeshort.dystopo.app.areas.AreaLoop
import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.AutoResume
import io.github.jasondorjeshort.dystopo.app.areas.DownloadWorker
import io.github.jasondorjeshort.dystopo.app.areas.Reconciler
import io.github.jasondorjeshort.dystopo.app.areas.RoadsRows
import io.github.jasondorjeshort.dystopo.app.areas.aboutSize
import io.github.jasondorjeshort.dystopo.app.areas.WantedBlocks
import io.github.jasondorjeshort.dystopo.app.areas.budgetError
import io.github.jasondorjeshort.dystopo.app.areas.budgetSize
import io.github.jasondorjeshort.dystopo.app.areas.countBytes
import io.github.jasondorjeshort.dystopo.app.areas.isWhole
import io.github.jasondorjeshort.dystopo.app.areas.keptAsk
import io.github.jasondorjeshort.dystopo.app.areas.recordFor
import io.github.jasondorjeshort.dystopo.app.areas.replacesFile
import io.github.jasondorjeshort.dystopo.app.blocks.BlockGather
import io.github.jasondorjeshort.dystopo.app.online.OnlineFetcher
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.packs.MapFiles
import io.github.jasondorjeshort.dystopo.app.routing.AreaRouting
import io.github.jasondorjeshort.dystopo.areas.AreaManifest
import io.github.jasondorjeshort.dystopo.areas.BlockClock
import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockSet
import io.github.jasondorjeshort.dystopo.areas.BlockVersion
import io.github.jasondorjeshort.dystopo.areas.Blocks
import io.github.jasondorjeshort.dystopo.areas.NeedsNewerApp
import io.github.jasondorjeshort.dystopo.areas.SourceOffer
import io.github.jasondorjeshort.dystopo.packs.PackPrecedence
import io.github.jasondorjeshort.dystopo.routing.RoadsLayer
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * T586: the areas this phone gets from others, one at a time ([PeerIntake] does the work). Its record is on the list from the first block on, partial, and
 * the loop leaves it alone ([AutoResume.STOP_FAILURES]) until the transfer has ended or the user taps Continue there, which gets the rest from this
 * phone's own source.
 */
object PeerTransfers {
    private const val TAG = PeerSources.TAG

    /** The area's own line when a transfer ended before all of it was here. */
    internal const val NOT_FINISHED = "Not finished: the other phone stopped sending. Get it again on the Share screen, or tap Continue for the rest from your map source."
    internal const val NOT_ALL = "The other phone did not have all of it. Tap Continue for the rest from your map source."

    internal const val REPLACING = "This area is still replacing a map from your file. Let that finish, then tap Get."

    class Job internal constructor(/** [PeerSources.Peer.id]: the phone keeps it where the network gives it another address. */ val phone: String, val token: String, val number: Int) {
        /** Where the phone was last. */
        @Volatile var addr: String = phone
            internal set

        /** `queued`, `running`, `waiting` (the other phone does not answer now), `done`, `stopped`, `cancelled`, `failed`. */
        val state: String get() = ended ?: if (startedAt == null) "queued" else if (intake?.waiting == true) "waiting" else "running"
        val active: Boolean get() = ended == null
        @Volatile internal var intake: PeerIntake? = null
        @Volatile internal var cancel = false
        @Volatile internal var ended: String? = null
        @Volatile var whole = false
            internal set
        @Volatile var error: String? = null
            internal set
        @Volatile var area: String? = null
            internal set
        @Volatile var name: String? = null
            internal set
        @Volatile var startedAt: Long? = null
            internal set
        @Volatile var finishedAt: Long? = null
            internal set

        val doneBytes: Long get() = intake?.doneBytes ?: 0
        val totalBytes: Long get() = intake?.totalBytes ?: 0

        fun json(): Map<String, Any?> = linkedMapOf(
            "peer" to addr, "id" to token, "number" to number, "state" to state, "area" to area, "name" to name, "whole" to whole, "error" to error,
            "bytes" to doneBytes, "totalBytes" to totalBytes, "startedAt" to startedAt, "finishedAt" to finishedAt,
        ) + (intake?.let { i ->
            mapOf(
                "blocks" to i.blocks, "blocksDone" to i.blocksDone, "written" to i.written, "held" to i.held, "missing" to i.missing, "bad" to i.bad,
                "lastBad" to i.lastBad, "cuts" to i.cuts, "received" to i.received,
            )
        } ?: emptyMap())
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "dystopo-peer-maps").apply { isDaemon = true } }
    private val jobs = LinkedHashMap<String, Job>()

    /** Each area's number in its phone's list, by the order seen: what the user calls it by before its name is here. */
    private val numbers = HashMap<String, LinkedHashMap<String, Int>>()

    private val app: DystopoApp get() = DystopoApp.instance
    private val service: OnlineService get() = OnlineService.get(app)

    /** The fetcher where this phone has a map source of its own; without one the fetcher's first source is a phone, which is no area's. */
    private fun ownSource() = service.fetcher?.takeUnless { it.server.startsWith(PeerSources.SCHEME) }

    @Synchronized
    fun number(phone: String, token: String): Int = numbers.getOrPut(phone) { LinkedHashMap() }.let { n -> n.getOrPut(token) { n.size + 1 } }

    @Synchronized
    fun of(phone: String, token: String): Job? = jobs["$phone $token"]

    @Synchronized
    fun all(): List<Job> = jobs.values.toList()

    val busy: Boolean get() = all().any { it.active }

    @Synchronized
    fun start(phone: String, token: String): Job {
        jobs["$phone $token"]?.takeIf { it.active }?.let { return it }
        val j = Job(phone, token, number(phone, token))
        PeerSources.find(phone)?.let { j.addr = it.addr }
        jobs["$phone $token"] = j
        worker.execute { run(j) }
        return j
    }

    fun cancel(phone: String, token: String): Boolean {
        val j = of(phone, token)?.takeIf { it.active } ?: return false
        j.cancel = true
        return true
    }

    private fun run(j: Job) {
        j.startedAt = System.currentTimeMillis()
        val host = PeerHost(j.phone, here) { r -> j.area = r.id; j.name = r.name }
        val intake = PeerIntake(service.blocks, { path ->
            val p = PeerSources.find(j.phone)
            if (p == null) { // forgotten on the Share screen
                j.cancel = true
                throw IOException("no such phone")
            }
            j.addr = p.addr
            val code = PeerSources.codeFor(j.addr) ?: throw ShareClient.WrongCodeException(PeerSources.CODE_CHANGED)
            PeerSources.request(j.addr, code, "GET", path).let { PeerReply(it.status, it.contentType, it.body) }
        }, host, cancelled = { j.cancel || j.area?.let(::isReplacing) == true })
        j.intake = intake
        val end = try {
            intake.run(j.token)
        } catch (e: Exception) {
            Log.w(TAG, "a map area from ${j.addr} failed", e)
            PeerIntake.End(PeerIntake.Reason.REFUSED, false, null, "Something went wrong here. Tap Get to try again.")
        }
        runCatching { over(j, end) }.onFailure { Log.w(TAG, "the end of a map area from ${j.addr}", it) }
        j.whole = end.whole
        j.error = when (end.reason) {
            PeerIntake.Reason.REFUSED -> end.why
            PeerIntake.Reason.CODE -> "The other phone shows a new code. Enter it, tap Use its maps, then Get."
            PeerIntake.Reason.FULL -> "This phone is out of space. Free some, then tap Get for the rest."
            PeerIntake.Reason.DISK -> "This phone could not save it. Tap Get to try again."
            PeerIntake.Reason.GONE -> "The area was removed on this phone."
            else -> null
        }
        j.finishedAt = System.currentTimeMillis()
        j.ended = when (end.reason) {
            PeerIntake.Reason.DONE -> "done"
            PeerIntake.Reason.CUT -> "stopped"
            PeerIntake.Reason.CANCELLED -> "cancelled"
            else -> "failed"
        }
        Log.i(TAG, "a map area from ${j.addr}: ${j.state}, ${end.reason}${end.why?.let { ": $it" } ?: ""}, ${intake.written} blocks written, ${intake.held} here before, ${intake.bad} refused, ${intake.missing} missing")
    }

    /**
     * T585: whether the area [id] takes the place of an opened file's ("Update from ..."). The user agreed to lose the file for the source's map, so that
     * area is filled from there alone: no transfer into it begins, and one under way ends.
     */
    private fun isReplacing(id: String) = replacesFile(id, MapFiles.files.all())

    /** [r] once all of it is here: its size is what it takes (T619), [counted], and no longer what the other phone's list said; null: it could not be counted. Pure. */
    internal fun finished(r: Areas.Record, counted: Long?): Areas.Record = r.copy(
        state = "done", error = null, autoResume = null, cancelled = false, cursor = null, bytes = counted ?: r.bytes, estimateBytes = counted ?: r.estimateBytes,
    )

    /** As the loop ends an area ([AreaLoop]). */
    private fun over(j: Job, end: PeerIntake.End) {
        val id = end.place?.id ?: return
        service.cells.flush(sync = true)
        if (isReplacing(id)) return AreaLoop.wake("an area from another phone", Reconciler.Waker.OTHER) // the loop has it
        val r = Areas.get(id) ?: return
        val manifest = AreaDownload.localManifest(r.area, r.source).copy(id = id)
        Areas.saveManifest(ownSource()?.serverKey?.let { r.versions[it] }?.let { manifest.copy(versions = it) } ?: manifest)
        val counted = Areas.countBytes(r)
        val bytes = counted ?: r.bytes
        if (end.whole) {
            Areas.update(id) { finished(it, counted) }
            Areas.markBlocks(id, looseLeft = false)
        } else {
            Areas.update(id) { if (it.isWhole) it.copy(bytes = bytes) else it.copy(state = "partial", bytes = bytes, error = if (end.reason == PeerIntake.Reason.DONE) NOT_ALL else NOT_FINISHED) }
        }
        if (r.area.osmZooms()?.contains(RoadsLayer.ZOOM) == true) runCatching { AreaRouting.Roads.changed(app) }.onFailure { Log.w(TAG, "the roads graph's trigger failed", it) }
        DownloadWorker.afterDownload(id, end.whole) {}
        AreaLoop.wake("an area from another phone", Reconciler.Waker.OTHER)
    }

    /** The app itself, for [PeerHost]. */
    private val here = object : PeerApp {
        override fun records() = Areas.all()
        override fun put(r: Areas.Record) { Areas.put(r) }
        override fun update(id: String, change: (Areas.Record) -> Areas.Record) { Areas.update(id, change) }
        override fun isDownloading(id: String) = AreaLoop.at == id
        override fun isReplacing(id: String) = PeerTransfers.isReplacing(id)
        override fun source() = ownSource()?.let { f -> PeerApp.Source(f.server, f.serverKey, f.currentVersions()[f.serverKey].orEmpty()) }
        override fun bytes(r: Areas.Record) = Areas.countBytes(r)
        override val used: Long get() = Areas.budgetBytes()
        override val budgetMb: Long get() = AppSettings.pinnedCacheMb
        override val free: Long get() = app.filesDir.usableSpace
        override fun wanted() = Areas.wantedBlocks.now()
        override fun blocksOfFile(id: String) = MapFiles.blocksOf(id)
        override fun isGivenUp(copy: BlockCopy) = MapFiles.files.isGivenUp(copy)
    }

    // The rows of the Share screen.

    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.US)

    /** "Map area 2 · 420 MB · detail to zoom 15 · data from 3 Nov 2026": neither name nor place, which come with the tiles. Pure, tested. */
    internal fun offerLine(number: Int, row: Map<String, Any?>, zone: ZoneId = ZoneId.systemDefault()): String = listOfNotNull(
        "Map area $number",
        (row["bytes"] as? Number)?.let { mb(it.toLong()) },
        (row["detail"] as? Number)?.let { "detail to zoom ${it.toInt()}" },
        (row["dataMs"] as? Number)?.toLong()?.takeIf { it in 1..4_102_444_800_000 }?.let { "data from ${DAY.format(Instant.ofEpochMilli(it).atZone(zone))}" },
        if (row["whole"] == false) "not all of it" else null,
    ).joinToString(" · ")

    /** What the row says of a transfer, by its [state]; null: the offer stands. Pure, tested. */
    internal fun jobLine(state: String, title: String, whole: Boolean, done: Long, total: Long, error: String?): String? = when (state) {
        "queued" -> "$title: waiting for its turn"
        "running" -> if (total == 0L) "$title: asking the other phone…" else "$title: ${ofMb(done, total)}"
        "waiting" -> "$title: waiting for the other phone… ${ofMb(done, total)}"
        "done" -> if (whole) "$title: on this phone" else "$title: the other phone did not have all of it. Continue it in Offline maps."
        "stopped", "cancelled" -> if (total == 0L) "$title: stopped" else "$title: stopped. ${ofMb(done, total)} kept."
        "failed" -> "$title: ${error ?: "failed"}"
        else -> null
    }

    private fun ofMb(done: Long, total: Long): String = mb(total).let { all -> "${mb(minOf(done, total)).removeSuffix(all.takeLast(3))} of $all" }
}

/** T586: what [PeerHost] asks of the app. */
internal interface PeerApp {
    /** This phone's own map source: its address, its key in the copies' names, and the versions it announced. */
    class Source(val server: String, val key: String, val versions: Map<String, String>)

    fun records(): List<Areas.Record>
    fun put(r: Areas.Record)
    fun update(id: String, change: (Areas.Record) -> Areas.Record)

    /** The loop works on the area [id] now. */
    fun isDownloading(id: String): Boolean
    fun isReplacing(id: String): Boolean

    /** Null: this phone has none. */
    fun source(): Source?

    /** What of [r] is on the phone; null: it cannot be counted now. */
    fun bytes(r: Areas.Record): Long?
    val used: Long
    val budgetMb: Long
    val free: Long
    fun wanted(): WantedBlocks.Now

    /** The blocks of an opened file's area; null: [id] is none. */
    fun blocksOfFile(id: String): BlockSet?
    fun isGivenUp(copy: BlockCopy): Boolean
}

/** T586: the receiving phone's area list and source, for the transfer from [phone]; [began] hears of the area once it is on the list. */
internal class PeerHost(private val phone: String, private val app: PeerApp, private val now: () -> Long = System::currentTimeMillis, private val began: (Areas.Record) -> Unit = {}) : PeerIntake.Host {
    override fun begin(record: PeerRecord, listing: PeerListing): PeerIntake.Place {
        val area = record.area
        val old = recordFor(app.records(), area)
        when {
            old?.opaque != null -> throw PeerRefused(NeedsNewerApp.USER_SENTENCE)
            old?.pack != null -> throw PeerRefused("This area is on this phone already, in its map file.")
            old != null && (old.raise != null || app.isDownloading(old.id)) -> throw PeerRefused("This phone is downloading this area itself now. Let that finish, then tap Get.")
            old != null && app.isReplacing(old.id) -> throw PeerRefused(PeerTransfers.REPLACING)
        }
        val source = app.source()
        val current = source?.versions.orEmpty()
        val most = PeerNames.mostly(source?.key, listing, BlockClock(now(), BlockClock.WRITTEN_MS))
        val versions = old?.versions?.get(source?.key)?.takeIf { it.isNotEmpty() } ?: BlockLayer.entries.associate { l -> nameOf(l).let { it to (most[l] ?: current[it].orEmpty()) } }
        val more = if (source == null) emptyMap() else mapOf(source.key to versions)
        val new = Areas.Record(
            id = area.id, name = record.name, area = area.withName(record.name), createdAt = now(), state = "partial", source = source?.server, error = PeerTransfers.NOT_FINISHED,
            versions = more, autoResume = AutoResume(stopped = AutoResume.STOP_FAILURES), blocksOnly = true, madeInBlocks = true,
        )
        if (Areas.peakNames(new) || RoadsRows.routingOnly(new)) throw PeerRefused(PeerIntake.UNUSABLE) // never offered

        val bytes = listing.items.sumOf { it.bytes }
        val here = old?.let { app.bytes(it) ?: it.bytes } ?: 0L
        val used = app.used
        if (budgetError(used, bytes, here, app.budgetMb) != null) {
            throw PeerRefused("This area is about ${aboutSize(bytes)}; ${aboutSize(used)} of your ${budgetSize(app.budgetMb)} offline budget is in use. Raise the budget in Settings › Storage, then tap Get.")
        }
        val free = app.free
        if (free < bytes - here + BlockGather.MIN_ROOM) throw PeerRefused("This area is about ${aboutSize(bytes)}; this phone has ${aboutSize(free)} free.")

        if (old == null) app.put(new.copy(estimateBytes = bytes))
        else app.update(old.id) { it.copy(versions = more + it.versions, pinned = true, source = it.source ?: source?.server) }
        val id = old?.id ?: new.id
        val r = app.records().firstOrNull { it.id == id } ?: throw PeerRefused("This phone could not save it. Tap Get to try again.")
        began(r)
        return PeerIntake.Place(r.id, r.area, PeerNames(phone, source?.key))
    }

    override fun lists(): PeerIntake.Lists {
        val wants = app.wanted()
        return PeerIntake.Lists(wants.most, wants.generation, app::isGivenUp) { id ->
            app.blocksOfFile(id) ?: app.records().firstOrNull { it.id == id }?.let(::keptAsk)?.let { Blocks.wanted(listOf(it), Blocks.ELEVATION_TOP) }
        }
    }

    override fun offer(layer: BlockLayer): SourceOffer? {
        val source = app.source() ?: return null
        val version = source.versions[nameOf(layer)]?.takeIf { it.isNotEmpty() }
        return SourceOffer("${source.key}/${layer.route}", version?.let { BlockVersion(it, PackPrecedence.versionMs(it)) } ?: BlockVersion())
    }

    private fun nameOf(l: BlockLayer): String = OnlineFetcher.VERSION_OF.getValue(l.route)
}
