package io.github.jasondorjeshort.dystopo.app

/**
 * T602: decides when a map that stopped drawing before its picture was whole is asked for one more frame. MapLibre reports a
 * partial frame, the last tiles come, and no frame follows for them until the camera moves: seen at launch in v0.1.60 too, for
 * as long as nobody touched the map. Until now only a reader of `GET /health` asked for that frame, and a phone has none.
 *
 * [MapController] looks here after every frame that is not whole and again as long as the answer is [Look.LATER]. A frame is
 * asked for once nothing is under way and none came for [stuckMs]; each further one waits twice as long as the one before, at most
 * [most] in a row: a tile that failed never counts as loaded, and must not keep the phone drawing, however often it is asked for
 * again. A tile that came after the last request, or a camera move, starts the count again. Pure, tested.
 */
class RepaintWatch(private val stuckMs: Long, private val most: Int = 5) {
    enum class Look { DONE, LATER, DRAW }

    /** What the map says of itself at a look; times in elapsed ms, 0 for never. [lastTileAt]: a tile that came ([TileTimes.came]), not one that failed. */
    class State(val whole: Boolean, val pending: Int, val moving: Boolean, val lastFrameAt: Long, val lastTileAt: Long, val lastCameraAt: Long)

    private var asked = 0
    private var askedAt = 0L

    fun look(now: Long, s: State): Look {
        if (s.whole || maxOf(s.lastTileAt, s.lastCameraAt) > askedAt) asked = 0
        if (s.whole) return Look.DONE
        if (s.pending > 0 || s.moving) return Look.LATER
        if (asked >= most) return Look.DONE
        if (now - (if (asked > 0) maxOf(s.lastFrameAt, askedAt) else s.lastFrameAt) < stuckMs shl asked) return Look.LATER
        asked++
        askedAt = now
        return Look.DRAW
    }
}

/** T602: when the last request of each kind ended, and when the last tile came: a failed request (status 400 and up) brings none. */
class TileTimes {
    private val done = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val came = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun ended(kind: String, status: Int, at: Long) {
        done[kind] = at
        if (status < 400) came[kind] = at
    }

    fun done(kind: String): Long = done[kind] ?: 0L
    fun came(kind: String): Long = came[kind] ?: 0L
}
