package io.github.jasondorjeshort.dystopo.app.readout

import io.github.jasondorjeshort.dystopo.store.LocationFix

/**
 * T632a: which device fixes the one readout takes ([LiveReadout]), pure (`ReadoutFeedTest`). Three listeners may hear the
 * same GPS fix ([From]): the map's, which runs only with the app in front, the recorder's (`Tracking`) and navigation's
 * (`NavSession`), which run with the screen off too.
 *
 * - The map's fixes are always taken, as before.
 * - The recorder's and navigation's are taken only while somebody asks for the height ([ask], a [HeightReason]): with
 *   nobody asking they are left at the door ([wanted]) and a recording costs what it did before.
 * - Each fix is taken once, by its elapsed-realtime stamp, whichever listener brings it first.
 *
 * [take] is called on the readout's one thread; [ask] and [wanted] from any.
 */
class ReadoutFeed {
    enum class From(val code: String) { MAP("map"), RECORDER("recorder"), NAVIGATION("navigation") }

    private data class Key(val stampMs: Long, val timeMs: Long = 0, val lat: Double = 0.0, val lon: Double = 0.0)

    private val asks = java.util.EnumSet.noneOf(HeightReason::class.java)

    /** Somebody asks for the height. */
    @Volatile var asked = false
        private set

    private val recent = ArrayDeque<Key>()
    private val counts = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun bump(k: String) { counts.merge(k, 1L, Long::plus) }

    fun count(key: String): Long = counts[key] ?: 0L

    @Synchronized
    fun ask(reason: HeightReason, on: Boolean) {
        if (on) asks += reason else asks -= reason
        asked = asks.isNotEmpty()
    }

    @get:Synchronized
    val reasons: List<String> get() = asks.map { it.code }

    /** Whether a fix from [from] is worth handing to the readout's thread; counted when not. */
    fun wanted(from: From): Boolean {
        if (from == From.MAP || asked) return true
        bump("notAsked")
        return false
    }

    /**
     * [fix] brought by [from], [onScreen] when it came: true the first time the fix is seen, false for a copy of it. A
     * fix without an elapsed stamp is told by its time and place.
     */
    fun take(from: From, fix: LocationFix, onScreen: Boolean): Boolean {
        val key = fix.elapsedMs?.takeIf { it > 0 }?.let { Key(it) } ?: Key(0, fix.time, fix.lat, fix.lon)
        if (key in recent) {
            bump("duplicates.${from.code}")
            return false
        }
        recent.addLast(key)
        while (recent.size > KEEP) recent.removeFirst()
        bump("fed.${from.code}")
        if (!onScreen) bump(FED_SCREEN_OFF)
        return true
    }

    /** Forgets the fixes and the counters, not who asks. The readout's thread. */
    fun reset() {
        recent.clear()
        counts.clear()
    }

    fun json(): Map<String, Any?> = linkedMapOf(FED_SCREEN_OFF to count(FED_SCREEN_OFF)) + counts.toSortedMap()

    companion object {
        /** The counter of fixes taken with the app not on screen: 0 while nobody asks. */
        const val FED_SCREEN_OFF = "fedScreenOff"

        /** Stamps remembered: the listeners are at most a few fixes apart. */
        const val KEEP = 32
    }
}

/** T632a: who asks for the height to be followed while a track records or navigation runs ([LiveReadout.followHeight]). */
enum class HeightReason(val code: String) {
    /** The elevation call-outs' setting (T632b). */
    CALL_OUTS("callOuts"),

    /** `POST /readout/follow`. */
    DEBUG("debug"),
}
