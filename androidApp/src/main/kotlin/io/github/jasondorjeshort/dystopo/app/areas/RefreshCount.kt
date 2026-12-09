package io.github.jasondorjeshort.dystopo.app.areas

import android.util.Log
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * T443d (ADR 0060's refresh settings, as amended 2026-12-03 and 2026-12-05): the day's counter of automatic work. It counts the
 * payload bytes this phone's own client receives for automatic work alone (an area download started by the opening's refresh,
 * [AreaDownload.TRIGGER_REFRESH]: each tile fetched from the network, as the job's own `bytes` counts it), by the local calendar
 * day; a tap (Download, Update, Update now, Retry) never counts, nor a resume of a tapped download. "Background updates up to"
 * ([AppSettings.BACKGROUND_UPDATES_MB]) is the day's limit: the refresh stops after the cell in flight once the day's bytes reach
 * it and goes on the next local day ("A day at a time", the owner).
 *
 * Kept in `files/areas/refresh-count.json` (`{"day": <epoch day>, "bytes": N}`; ADR 0033: a new file, read by nothing older, a
 * missing or unreadable one is a day with nothing counted), written at most every [SAVE_MS] while bytes come and at a run's end
 * ([flush]), so a kill loses at most that window. A new local day starts from 0 ([Day.on]).
 *
 * Debug builds (`POST /areas/refresh`): [clockOffsetMs] moves this counter's clock (so a refresh crosses midnight on demand) and
 * [limitOverride] sets a limit below the smallest setting; both in memory, gone at a restart.
 */
object RefreshCount {
    const val FILE = "refresh-count.json"

    /** How often a running count is written (and at a run's end). */
    const val SAVE_MS = 2_000L

    /** Bytes in one MB as the settings count them (the chips' 250 MB, 1 GB = 1024 MB). */
    const val MB = 1024L * 1024L

    private const val TAG = "DystopoRefresh"

    @Volatile private var dirOverride: File? = null
    private var state: Day? = null
    private var savedAt = 0L
    private var dirty = false

    /** Debug: this counter's clock is the system's plus this (`POST /areas/refresh?clockMs=`; 0: the system's). */
    @Volatile var clockOffsetMs = 0L

    /** Debug: the day's limit in bytes instead of the setting's (`POST /areas/refresh?limitBytes=`; null: the setting's). */
    @Volatile var limitOverride: Long? = null

    /** The counter's clock: the system's, moved by [clockOffsetMs] in a debug run. */
    fun now(): Long = System.currentTimeMillis() + clockOffsetMs

    /** For tests: the folder the file is kept in (null: the app's `files/areas`). */
    internal fun attachDir(dir: File?) {
        synchronized(this) { dirOverride = dir; state = null; dirty = false }
    }

    private fun file(): File? = runCatching { File(dirOverride ?: File(DystopoApp.instance.filesDir, Areas.DIR), FILE) }.getOrNull()

    private fun load(): Day {
        state?.let { return it }
        val d = runCatching { file()?.takeIf { it.isFile }?.readText()?.let { Day.parse(it) } }.getOrNull() ?: Day(Long.MIN_VALUE, 0L)
        state = d
        return d
    }

    /** Automatic work received [n] payload bytes at [nowMs]: added to the day's count (a new local day starts from 0). */
    fun add(n: Long, nowMs: Long = now()) {
        if (n <= 0) return
        synchronized(this) {
            state = load().on(localDay(nowMs)).plus(n)
            dirty = true
            if (nowMs - savedAt >= SAVE_MS) save(nowMs)
        }
    }

    /** The bytes automatic work received on the local day of [nowMs]. */
    fun usedToday(nowMs: Long = now()): Long = synchronized(this) { load().on(localDay(nowMs)).bytes }

    /** The day's limit in bytes ([limitOverride], else the setting's); null: Unlimited. */
    fun limitBytes(): Long? = limitOverride ?: limitOfSetting(AppSettings.BACKGROUND_UPDATES_MB.value)

    /** Today's bytes have reached the limit (never with Unlimited). */
    fun reached(nowMs: Long = now()): Boolean = limitBytes()?.let { usedToday(nowMs) >= it } ?: false

    /** Writes the count now when it changed since the last write (a run's end). */
    fun flush() {
        synchronized(this) { if (dirty) save(now()) }
    }

    private fun save(nowMs: Long) {
        val d = state ?: return
        savedAt = nowMs
        dirty = false
        runCatching {
            val f = file() ?: return
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, "$FILE.tmp")
            tmp.writeText(d.encode())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }.onFailure { Log.w(TAG, "the day's count could not be written", it) }
    }

    /** `GET /areas/refresh` and `GET /storage` `refresh`: the day, its bytes, the limit and the lines as drawn. */
    fun json(nowMs: Long = now()): Map<String, Any?> {
        val used = usedToday(nowMs)
        val limit = limitBytes()
        return linkedMapOf(
            "usedTodayBytes" to used, "limitBytes" to limit, "limitMb" to AppSettings.BACKGROUND_UPDATES_MB.value,
            "limitOverride" to limitOverride, "localDay" to localDay(nowMs), "nowMs" to nowMs, "clockOffsetMs" to clockOffsetMs,
            "resetsAt" to nextMidnight(nowMs), "reached" to (limit != null && used >= limit),
            "line" to usedLine(used, limit), "notification" to notificationLine(used, limit),
        )
    }

    /** One local day's count. */
    data class Day(val day: Long, val bytes: Long) {
        /** This count on [today]: itself, or a new day's 0. */
        fun on(today: Long): Day = if (today == day) this else Day(today, 0L)

        fun plus(n: Long): Day = copy(bytes = bytes + n)

        fun encode(): String = MiniJson.encode(linkedMapOf("day" to day, "bytes" to bytes))

        companion object {
            /** [text] as written by [encode]; null when it is not one. */
            fun parse(text: String): Day? = runCatching {
                val m = MiniJson.parseObject(text)
                Day((m["day"] as Number).toLong(), (m["bytes"] as Number).toLong().coerceAtLeast(0L))
            }.getOrNull()
        }
    }

    // ---- pure, tested ----

    /** The local calendar day of [ms] in [zone], as an epoch day. */
    fun localDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

    /** The next local midnight after [ms] in [zone], in epoch ms. */
    fun nextMidnight(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /** The setting's limit in bytes: [mb] MB, or null for Unlimited (0). */
    fun limitOfSetting(mb: Int): Long? = if (mb <= 0) null else mb * MB

    /** A count of bytes as the lines say it: "0 MB", "3.2 MB" under 10 MB, "412 MB", "1.2 GB". */
    fun bytesText(bytes: Long): String {
        val mb = bytes.toDouble() / MB
        return when {
            bytes <= 0 -> "0 MB"
            mb >= 1024 -> String.format(Locale.US, "%.1f GB", mb / 1024)
            mb >= 10 -> String.format(Locale.US, "%.0f MB", mb)
            else -> String.format(Locale.US, "%.1f MB", mb)
        }
    }

    /** A limit as the lines say it: the chip's label ("1 GB", "250 MB") for a whole number of MB, else [bytesText]. */
    fun limitText(limitBytes: Long): String =
        if (limitBytes % MB == 0L) io.github.jasondorjeshort.dystopo.app.storage.Storage.sizeLabel(limitBytes / MB) else bytesText(limitBytes)

    /** The Storage screen's line under "Background updates up to": "N MB used today of 1 GB, resets at midnight". */
    fun usedLine(used: Long, limitBytes: Long?): String =
        if (limitBytes == null) "${bytesText(used)} used today, resets at midnight" else "${bytesText(used)} used today of ${limitText(limitBytes)}, resets at midnight"

    /** The download notification's addition for an automatic refresh: "N MB of today's 1 GB" ("N MB today" with Unlimited). */
    fun notificationLine(used: Long, limitBytes: Long?): String =
        if (limitBytes == null) "${bytesText(used)} today" else "${bytesText(used)} of today's ${limitText(limitBytes)}"

    /** An area's line while its automatic refresh waits for the next local day (the owner's "A day at a time"). */
    fun daysLine(days: Int): String = "Updating over about $days ${if (days == 1) "day" else "days"}"
}
