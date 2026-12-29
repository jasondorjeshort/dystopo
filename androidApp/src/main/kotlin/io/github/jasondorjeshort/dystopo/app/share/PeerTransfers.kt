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
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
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
        val host = Host(j)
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

    /** As the loop ends an area ([AreaLoop]). */
    private fun over(j: Job, end: PeerIntake.End) {
        val id = end.place?.id ?: return
        service.cells.flush(sync = true)
        if (isReplacing(id)) return AreaLoop.wake("an area from another phone", Reconciler.Waker.OTHER) // the loop has it
        val r = Areas.get(id) ?: return
        val manifest = AreaDownload.localManifest(r.area, r.source).copy(id = id)
        Areas.saveManifest(ownSource()?.serverKey?.let { r.versions[it] }?.let { manifest.copy(versions = it) } ?: manifest)
        val bytes = Areas.countBytes(r) ?: r.bytes
        if (end.whole) {
            Areas.update(id) { it.copy(state = "done", error = null, autoResume = null, cancelled = false, cursor = null, bytes = bytes, estimateBytes = maxOf(it.estimateBytes, bytes)) }
            Areas.markBlocks(id, looseLeft = false)
        } else {
            Areas.update(id) { if (it.isWhole) it.copy(bytes = bytes) else it.copy(state = "partial", bytes = bytes, error = if (end.reason == PeerIntake.Reason.DONE) NOT_ALL else NOT_FINISHED) }
        }
        if (r.area.osmZooms()?.contains(RoadsLayer.ZOOM) == true) runCatching { AreaRouting.Roads.changed(app) }.onFailure { Log.w(TAG, "the roads graph's trigger failed", it) }
        DownloadWorker.afterDownload(id, end.whole) {}
        AreaLoop.wake("an area from another phone", Reconciler.Waker.OTHER)
    }

    private class Host(val job: Job) : PeerIntake.Host {
        override fun begin(record: PeerRecord, listing: PeerListing): PeerIntake.Place {
            val area = record.area
            val old = recordFor(Areas.all(), area)
            when {
                old?.opaque != null -> throw PeerRefused(NeedsNewerApp.USER_SENTENCE)
                old?.pack != null -> throw PeerRefused("This area is on this phone already, in its map file.")
                old != null && (old.raise != null || AreaLoop.at == old.id) -> throw PeerRefused("This phone is downloading this area itself now. Let that finish, then tap Get.")
            }
            if (old != null && isReplacing(old.id)) throw PeerRefused(REPLACING)
            val f = ownSource()
            val key = f?.serverKey
            val current = key?.let { f.currentVersions()[it] }.orEmpty()
            val clock = BlockClock(System.currentTimeMillis(), BlockClock.WRITTEN_MS)
            val most = PeerNames.mostly(key, listing, clock)
            val versions = old?.versions?.get(key)?.takeIf { it.isNotEmpty() } ?: BlockLayer.entries.associate { l -> nameOf(l).let { it to (most[l] ?: current[it].orEmpty()) } }
            val names = PeerNames(job.phone, key, BlockLayer.entries.associateWith { l -> setOf(versions[nameOf(l)].orEmpty(), current[nameOf(l)].orEmpty()) })
            val more = listOfNotNull(names.phoneKey to BlockLayer.entries.associate { nameOf(it) to "" }, key?.let { it to versions }).toMap()
            val new = Areas.Record(
                id = area.id, name = record.name, area = area.withName(record.name), createdAt = System.currentTimeMillis(), state = "partial", source = f?.server, error = NOT_FINISHED,
                versions = more, autoResume = AutoResume(stopped = AutoResume.STOP_FAILURES), blocksOnly = true, madeInBlocks = true,
            )
            if (Areas.peakNames(new) || RoadsRows.routingOnly(new)) throw PeerRefused(PeerIntake.UNUSABLE) // never offered

            val bytes = listing.items.sumOf { it.bytes }
            val here = old?.let { Areas.countBytes(it) ?: it.bytes } ?: 0L
            val used = Areas.budgetBytes()
            if (budgetError(used, bytes, here, AppSettings.pinnedCacheMb) != null) {
                throw PeerRefused("This area is about ${aboutSize(bytes)}; ${aboutSize(used)} of your ${budgetSize(AppSettings.pinnedCacheMb)} offline budget is in use. Raise the budget in Settings › Storage, then tap Get.")
            }
            val free = app.filesDir.usableSpace
            if (free < bytes - here + BlockGather.MIN_ROOM) throw PeerRefused("This area is about ${aboutSize(bytes)}; this phone has ${aboutSize(free)} free.")

            if (old == null) Areas.put(new.copy(estimateBytes = bytes))
            else Areas.update(old.id) { it.copy(versions = more + it.versions, pinned = true, source = it.source ?: f?.server) }
            val r = Areas.get(old?.id ?: new.id) ?: throw PeerRefused("This phone could not save it. Tap Get to try again.")
            job.area = r.id
            job.name = r.name
            return PeerIntake.Place(r.id, r.area, names)
        }

        override fun lists(): PeerIntake.Lists {
            val now = Areas.wantedBlocks.now()
            return PeerIntake.Lists(now.most, now.generation, { MapFiles.files.isGivenUp(it) }) { id -> MapFiles.blocksOf(id) ?: Areas.get(id)?.let { r -> keptAsk(r)?.let { Blocks.wanted(listOf(it), Blocks.ELEVATION_TOP) } } }
        }

        override fun offer(layer: BlockLayer): SourceOffer? {
            val f = ownSource() ?: return null
            val version = f.currentVersions()[f.serverKey]?.get(nameOf(layer))?.takeIf { it.isNotEmpty() } ?: return null
            return SourceOffer("${f.serverKey}/${layer.route}", BlockVersion(version, PackPrecedence.versionMs(version)))
        }
    }

    private fun nameOf(l: BlockLayer): String = OnlineFetcher.VERSION_OF.getValue(l.route)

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
