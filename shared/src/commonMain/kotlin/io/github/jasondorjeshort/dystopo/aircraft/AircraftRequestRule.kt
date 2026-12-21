package io.github.jasondorjeshort.dystopo.aircraft

import kotlin.math.ceil

/**
 * T530 (ADR 0085's amendment, `docs/design/decisions/0085-following-and-the-place-line.md` sections 1 and 7): when a feed
 * of positions is asked again, as one pure, feed-neutral rule. The interval, the last request's time and the ask's change
 * go in; out comes now, at a time, or no (paused). `AircraftPoller` calls it every tick, so a first ask, a centre change, a
 * return from the background and a settings change all go through it; a later feed (ships) calls it with its own interval.
 *
 * - **Time:** a request comes once the interval has passed since the last request ([Inputs.lastRequestMs]), whatever
 *   asked. A first ask with a request inside the interval waits for it (the old "first ask polls at once" path is gone);
 *   only the process's very first request goes at once.
 * - **Distance:** early, when the asked centre lies more than the distance setting ([Inputs.distanceKm], 0 off) from the
 *   last answered centre, or the ask no longer fits the last answered circle ([fits]: its centre outside that circle, or
 *   its radius larger). The fit trigger is always on, whatever the setting. An early request waits [SETTLE_MS] after the
 *   ask last changed and never comes within [FLOOR_MS] of the last request (fair use, not a setting); it fires once per
 *   change of the ask (an ask changed before the last request was answered by it, or failed with it and waits for time).
 * - **Holds:** while a hold of the feed stands ([Inputs.holdUntilMs], a 429 or a spent budget) the answer is its end.
 *
 * [Inputs.ask] is a plain circle: the map's view, the sky views' place at the fix, and (T531) the resolved view location
 * all feed it the same way.
 */
object AircraftRequestRule {
    /** An early request waits this long after the ask last changed (a pan or a run of hops settles first). */
    const val SETTLE_MS = 2_000L

    /** No early request within this long of the last request (fair use of the shared feed). */
    const val FLOOR_MS = 10_000L

    /**
     * The distance setting's choices in km, 0 for Off (time only), and its default (the wave 60 paragraph's [C8]: no
     * published distance rule was found, so the default is designed: 50 km, above the smallest sky-view radius of 15 nm,
     * 28 km; at 250 m/s cruise it adds at most about 18 requests an hour).
     */
    val DISTANCE_CHOICES_KM = listOf(25, 50, 100, 200, 0)
    const val DISTANCE_DEFAULT_KM = 50

    /** Why a request is due (`GET /aircraft` `next.why`, the poll log's `why`). */
    enum class Why(val json: String) {
        FIRST("first"), INTERVAL("interval"), DISTANCE("distance"), FIT("fit"), HOLD("hold"), PAUSED("paused");
    }

    /** The rule's answer: [Now], [At] a time (epoch ms), or [No] while paused or nobody asks. */
    sealed class Out {
        abstract val why: Why
        data class Now(override val why: Why) : Out()
        data class At(val ms: Long, override val why: Why) : Out()
        data class No(override val why: Why = Why.PAUSED) : Out()
    }

    /** A centre and a radius in nautical miles: an asked or an answered query. */
    data class Circle(val lat: Double, val lon: Double, val radiusNm: Int) {
        val radiusM: Double get() = radiusNm * AircraftQuery.NM_M

        companion object {
            fun of(q: AircraftQuery) = Circle(q.lat, q.lon, q.radiusNm)
        }
    }

    /**
     * What the rule reads. [nowMs] and every time epoch ms; [intervalS] the refresh setting; [lastRequestMs] the last
     * request made (answered or not; null before any); [answered] the last answered circle (null when none); [ask] the
     * circle asked for now (null: nobody asks); [askChangedMs] when [ask] last changed; [distanceKm] the distance setting
     * (0: off, time only); [holdUntilMs] the end of the feed's hold (0: none); [paused] in the background, off or no asker.
     */
    data class Inputs(
        val nowMs: Long,
        val intervalS: Int,
        val lastRequestMs: Long?,
        val answered: Circle?,
        val ask: Circle?,
        val askChangedMs: Long,
        val distanceKm: Int,
        val holdUntilMs: Long = 0,
        val paused: Boolean = false,
    )

    fun decide(i: Inputs): Out {
        val ask = i.ask
        if (i.paused || ask == null) return Out.No()
        if (i.nowMs < i.holdUntilMs) return Out.At(i.holdUntilMs, Why.HOLD)
        val last = i.lastRequestMs ?: return Out.Now(Why.FIRST)
        val due = last + i.intervalS * 1000L
        val early = moved(i.answered, ask, i.distanceKm)?.takeIf { i.askChangedMs > last }
        if (early != null) {
            val at = maxOf(i.askChangedMs + SETTLE_MS, last + FLOOR_MS)
            if (at < due) return if (i.nowMs >= at) Out.Now(early) else Out.At(at, early)
        }
        return if (i.nowMs >= due) Out.Now(Why.INTERVAL) else Out.At(due, Why.INTERVAL)
    }

    /**
     * Why [ask] is not answered by [answered]: [Why.FIT] when nothing was answered, the asked centre lies outside the
     * answered circle or the asked radius is larger; [Why.DISTANCE] when the centres lie more than [distanceKm] apart (0:
     * off); null when the answer still covers the ask.
     */
    fun moved(answered: Circle?, ask: Circle, distanceKm: Int): Why? {
        if (answered == null) return Why.FIT
        if (!fits(answered, ask)) return Why.FIT
        if (distanceKm > 0 && centresApartM(answered, ask) > distanceKm * 1000.0) return Why.DISTANCE
        return null
    }

    /** Whether [ask] fits [answered]: its centre inside the answered circle and its radius no larger. */
    fun fits(answered: Circle, ask: Circle): Boolean =
        ask.radiusNm <= answered.radiusNm && centresApartM(answered, ask) <= answered.radiusM

    fun centresApartM(a: Circle, b: Circle): Double = AircraftGeo.distanceM(a.lat, a.lon, b.lat, b.lon)

    /** Whether the asked place is answered (the waiting line shows when it is not). */
    fun answeredHere(answered: Circle?, ask: Circle?, distanceKm: Int): Boolean =
        ask != null && moved(answered, ask, distanceKm) == null

    /** The waiting line's N: whole seconds until [out] (0 for [Out.Now]; null for [Out.No]). */
    fun waitS(out: Out, nowMs: Long): Int? = when (out) {
        is Out.Now -> 0
        is Out.At -> ceil((out.ms - nowMs).coerceAtLeast(0) / 1000.0).toInt()
        is Out.No -> null
    }
}
