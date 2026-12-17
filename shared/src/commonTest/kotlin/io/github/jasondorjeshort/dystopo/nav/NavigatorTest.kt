package io.github.jasondorjeshort.dystopo.nav

import io.github.jasondorjeshort.dystopo.routing.CostModel
import io.github.jasondorjeshort.dystopo.routing.TravelMode
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [NavPath] and [Navigator] on synthetic lines (no real places needed: a line due north from 0,0). */
class NavigatorTest {
    private val mPerDegLat = 111_195.0

    /** [km] due north from 0,0 in 100 m steps, climbing [climbM] evenly; named waypoints at 1 km and the end. */
    private fun northLine(km: Double = 2.0, climbM: Double = 200.0): NavPath {
        val n = (km * 10).toInt()
        val pts = (0..n).map { i -> NavPoint(i * 100.0 / mPerDegLat, 0.0, 1000.0 + climbM * i / n) }
        return NavPath("north", pts, listOf("Half" to NavPoint(1000.0 / mPerDegLat, 0.0), "Top" to pts.last()))
    }

    private fun east(m: Double, lat: Double) = m / (mPerDegLat * cos(lat * PI / 180))

    @Test
    fun projectionAlongAndAcross() {
        val path = northLine()
        assertEquals(2000.0, path.totalM, 2.0)
        assertEquals(200.0, path.totalAscentM, 1e-9)
        val lat = 750.0 / mPerDegLat
        val p = path.project(lat, east(40.0, lat))
        assertEquals(750.0, p.alongM, 1.0)
        assertEquals(40.0, p.distanceM, 0.5)
        assertEquals(listOf("Half", "Top"), path.waypoints.map { it.name })
        assertEquals(1000.0, path.waypoints[0].alongM, 1.0)
    }

    @Test
    fun offRouteAfterThresholdSecondsAndBack() {
        val nav = Navigator(northLine(), NavOptions(offRouteM = 50.0, offRouteSeconds = 10.0, backOnRouteM = 30.0))
        var t = 0L
        fun walk(alongM: Double, eastM: Double): NavState {
            val lat = alongM / mPerDegLat
            t += 1000
            return nav.onFix(lat, east(eastM, lat), t)
        }
        for (i in 0 until 20) assertFalse(walk(i * 1.2, 0.0).offRoute)
        // 60 m east: off the line, but not off route until 10 s of it.
        var firstOffAt = 0L
        var st: NavState? = null
        for (i in 0 until 15) {
            st = walk(30.0 + i, 60.0)
            if (i == 0) firstOffAt = t
            if (i < 10) assertFalse(st.offRoute, "off route too early at $i") else assertTrue(st.offRoute, "not off route at $i")
            assertNotNull(st.rejoin)
        }
        val off = nav.events.single { it.type == NavEvent.OFF_ROUTE }
        assertEquals(10.0, off.afterS!!, 1e-9)
        assertEquals(firstOffAt + 10_000, off.timeMs)
        // The way back points west (the line is west of the walker), 60 m.
        assertEquals("W", st!!.rejoin!!.compass)
        assertEquals(60.0, st.rejoin!!.distanceM, 0.5)
        // 40 m is still off route (between the back-on and off thresholds); 25 m is back.
        assertTrue(walk(46.0, 40.0).offRoute)
        val back = walk(47.0, 25.0)
        assertFalse(back.offRoute)
        val ev = nav.events.single { it.type == NavEvent.BACK_ON_ROUTE }
        assertEquals(60.0, ev.maxDistanceM!!, 0.5)
        assertNull(walk(48.0, 0.0).rejoin)
    }

    @Test
    fun edgeWalkingDoesNotFlap() {
        val nav = Navigator(northLine(), NavOptions(offRouteM = 50.0, offRouteSeconds = 10.0))
        for (i in 0 until 120) {
            val lat = i / mPerDegLat
            nav.onFix(lat, east(if (i % 6 < 5) 55.0 else 45.0, lat), i * 1000L)
        }
        assertTrue(nav.events.none { it.type == NavEvent.OFF_ROUTE }, "${nav.events}")
    }

    @Test
    fun etaFollowsTheHikeModel() {
        val path = northLine(km = 4.0, climbM = 600.0)
        val nav = Navigator(path)
        val model = CostModel(TravelMode.HIKE)
        val s0 = nav.onFix(0.0, 0.0, 0L)
        // Naismith: 4 km at 5 km/h plus 600 m at 600 m/h = 48 + 60 minutes.
        assertEquals(108 * 60.0, s0.end.timeS, 1.0)
        assertEquals(model.timeS(4000.0, 600.0), nav.plannedTimeS, 1.0)
        assertTrue(abs(s0.end.etaMs - 108 * 60_000L) <= 2000, "eta ${s0.end.etaMs}")
        assertEquals("Half", s0.next!!.name)
        assertEquals(1000.0, s0.next!!.distanceM, 1.0)
        val s1 = nav.onFix(3000.0 / mPerDegLat, 0.0, 3_600_000L)
        assertEquals(1000.0, s1.end.distanceM, 1.0)
        assertEquals(150.0, s1.end.ascentM, 0.5)
        assertEquals(model.timeS(1000.0, 150.0), s1.end.timeS, 1.0)
        assertEquals("Top", s1.next!!.name)
        assertTrue(nav.events.any { it.type == "waypoint:Half" })
    }

    /** T516: a drive with the plan's time runs at the plan's mean speed: 5,820 s at the start, half at half the line. */
    @Test
    fun aDriveWithAPlanTimeFollowsThePlansMeanSpeed() {
        val path = northLine(km = 101.2, climbM = 0.0) // the owner's 62.9 mi drive, 1:37 on the route card
        val nav = Navigator(path, NavOptions(mode = TravelMode.DRIVE, planTimeS = 5820.0))
        val speed = path.totalM / 5820.0
        assertEquals(speed, nav.planSpeedMps!!, 1e-9)
        assertEquals(5820.0, nav.plannedTimeS, 1e-9)
        val s0 = nav.onFix(0.0, 0.0, 0L)
        assertEquals(5820.0, s0.end.timeS, 1.0)
        assertEquals(1.0, nav.etaVsPlan()!!, 1e-3)
        // Next ("Half", 1 km ahead) at the same mean speed.
        assertEquals(1000.0 / speed, s0.next!!.timeS, 1.0)
        val half = path.totalM / 2
        val lat = half / mPerDegLat
        val s1 = nav.onFix(lat, 0.0, 2_910_000L)
        assertEquals(2910.0, s1.end.timeS, 2.0)
        // Off route 200 m east of the half-way point: the rejoin stretch at the same speed, no jump to the flat model.
        var t = 2_910_000L
        var s2 = s1
        repeat(12) { t += 1000; s2 = nav.onFix(lat, east(200.0, lat), t) }
        assertTrue(s2.offRoute)
        assertEquals((path.totalM - s2.progress + s2.projection.distanceM) / speed, s2.end.timeS, 1.0)
        assertEquals(2910.0 + 200.0 / speed, s2.end.timeS, 3.0)
    }

    /** T516: without a plan time a drive keeps the flat 45 km/h; hike and bike ignore a plan time. */
    @Test
    fun aDriveWithoutAPlanTimeAndHikeAndBikeKeepTheirModel() {
        val path = northLine(km = 101.2, climbM = 0.0)
        val drive = Navigator(path, NavOptions(mode = TravelMode.DRIVE))
        assertNull(drive.planSpeedMps)
        assertEquals(path.totalM / (CostModel.DRIVE_SUMMARY_KMH / 3.6), drive.plannedTimeS, 1.0)
        assertEquals(drive.plannedTimeS, drive.onFix(0.0, 0.0, 0L).end.timeS, 1.0)
        val hilly = northLine(km = 4.0, climbM = 600.0)
        for (mode in listOf(TravelMode.HIKE, TravelMode.BIKE)) {
            val nav = Navigator(hilly, NavOptions(mode = mode, planTimeS = 999.0))
            assertNull(nav.planSpeedMps, "$mode")
            assertEquals(CostModel(mode).timeS(4000.0, 600.0), nav.plannedTimeS, 1.0)
            assertEquals(CostModel(mode).timeS(4000.0, 600.0), nav.onFix(0.0, 0.0, 0L).end.timeS, 1.0)
        }
        // A non-positive plan time is no plan time.
        assertNull(Navigator(path, NavOptions(mode = TravelMode.DRIVE, planTimeS = 0.0)).planSpeedMps)
    }

    @Test
    fun loopKeepsProgressOnTheRightLeg() {
        // A square loop 1 km a side starting and ending at 0,0, walked anticlockwise from the south-west corner.
        val d = 1000.0 / mPerDegLat
        val e = east(1000.0, 0.0)
        val corners = listOf(0.0 to 0.0, 0.0 to e, d to e, d to 0.0, 0.0 to 0.0)
        val pts = ArrayList<NavPoint>()
        for (k in 0 until 4) for (i in 0 until 10) {
            val (a, b) = corners[k]
            val (c, f) = corners[k + 1]
            pts += NavPoint(a + (c - a) * i / 10, b + (f - b) * i / 10)
        }
        pts += NavPoint(0.0, 0.0)
        val nav = Navigator(NavPath("loop", pts))
        assertEquals(0.0, nav.onFix(0.0, east(5.0, 0.0), 0).progress, 6.0)
        var last = 0.0
        var t = 0L
        for (i in 1..39) {
            val p = pts[i]
            val s = nav.onFix(p.lat, p.lon, ++t * 60_000)
            assertTrue(s.progress >= last, "progress went back at $i: ${s.progress} < $last")
            last = s.progress
        }
        val end = nav.onFix(0.0, east(5.0, 0.0), ++t * 60_000)
        assertEquals(4000.0, end.progress, 10.0)
        assertTrue(end.arrived)
        assertEquals(1, nav.events.count { it.type == NavEvent.ARRIVED })
    }

    @Test
    fun aLoopStartsAtItsStartNotItsEnd() {
        val d = 1000.0 / mPerDegLat
        val e = east(1000.0, 0.0)
        val pts = listOf(NavPoint(0.0, 0.0), NavPoint(0.0, e), NavPoint(d, e), NavPoint(d, 0.0), NavPoint(0.0, 0.0))
        val nav = Navigator(NavPath("loop", pts))
        val s = nav.onFix(0.0, 0.0, 0L)
        assertEquals(0.0, s.progress, 1.0)
        assertFalse(s.arrived)
        assertTrue(nav.events.none { it.type == NavEvent.ARRIVED })
    }

    @Test
    fun aFixFromTheFutureDoesNotStartTheOffRouteClockEarly() {
        // A live fix stamped now, then a replay with older times: the clock starts over at the replay.
        val nav = Navigator(northLine(), NavOptions(offRouteM = 50.0, offRouteSeconds = 10.0))
        val lat = 500.0 / mPerDegLat
        nav.onFix(lat, east(80.0, lat), 2_000_000_000_000L)
        for (i in 0 until 5) nav.onFix(lat, east(80.0, lat), 1_000_000_000_000L + i * 1000)
        assertTrue(nav.events.none { it.type == NavEvent.OFF_ROUTE }, "${nav.events}")
        for (i in 5..12) nav.onFix(lat, east(80.0, lat), 1_000_000_000_000L + i * 1000)
        assertEquals(10.0, nav.events.single { it.type == NavEvent.OFF_ROUTE }.afterS!!, 1e-9)
    }

    @Test
    fun relativeAndCompassWords() {
        assertEquals("N", RejoinHint.compassWord(359.0))
        assertEquals("NE", RejoinHint.compassWord(40.0))
        assertEquals("W", RejoinHint.compassWord(-90.0))
        assertEquals("ahead", RejoinHint.relativeWord(10.0))
        assertEquals("ahead-left", RejoinHint.relativeWord(-45.0))
        assertEquals("behind-right", RejoinHint.relativeWord(130.0))
        assertEquals(-170.0, Navigator.rel(190.0), 1e-9)
        val hint = RejoinHint(0.0, 0.0, 270.0, 120.0, Navigator.rel(270.0 - 0.0))
        assertEquals("Head W 120 m to rejoin (left)", hint.text("120 m"))
    }

    @Test
    fun compassAddsDeclinationAndWraps() {
        val c = Compass(smoothing = 0.5)
        c.locate(46.786, -121.736, 1_791_590_400_000L) // Paradise, Mount Rainier, 2026-10-10
        val decl = c.declinationDeg!!
        assertTrue(decl in 14.0..16.0, "declination $decl")
        assertEquals(Compass.norm(350.0 + decl), c.onMagnetic(350.0), 1e-9)
        // Readings either side of north average across the wrap, not to 180.
        val c2 = Compass(smoothing = 0.5)
        c2.onMagnetic(350.0)
        val h = c2.onMagnetic(10.0)
        assertTrue(h > 355.0 || h < 5.0, "wrapped heading $h")
        assertTrue(abs(Navigator.rel(h)) < 1.0)
    }
}

/** T448 (ADR 0073, Navigation on B): off route at 150 m on the major-roads layer, 50 m elsewhere. */
class NavigatorOnRoadsLayerTest {
    private val mPerDegLat = 111_195.0
    private fun east(m: Double, lat: Double) = m / (mPerDegLat * cos(lat * PI / 180))

    /** 10 km due north; from 2 km to 8 km planned on B. */
    private val path = NavPath("north", (0..100).map { i -> NavPoint(i * 100.0 / mPerDegLat, 0.0) })
    private val opts = NavOptions(mode = TravelMode.DRIVE, approximateAlongM = listOf(2000.0 to 8000.0))

    private fun drive(nav: Navigator, alongM: Double, eastM: Double, seconds: Int, t0: Long): Long {
        var t = t0
        repeat(seconds) { t += 1000; val lat = alongM / mPerDegLat; nav.onFix(lat, east(eastM, lat), t) }
        return t
    }

    @Test
    fun thresholdsFollowTheLayer() {
        assertEquals(50.0, opts.offRouteAt(1000.0))
        assertEquals(150.0, opts.offRouteAt(5000.0))
        assertEquals(100.0, opts.backOnRouteAt(5000.0))
        assertEquals(30.0, opts.backOnRouteAt(9000.0))
    }

    @Test
    fun onBA100MetreOffsetIsNotOffRouteButOnADetailedStretchItIs() {
        val nav = Navigator(path, opts)
        var t = drive(nav, 4000.0, 100.0, 30, 0L)
        assertFalse(nav.state!!.offRoute, "100 m off the coarse line on B is on route")
        assertNull(nav.state!!.rejoin)
        t = drive(nav, 5000.0, 200.0, 12, t)
        assertTrue(nav.state!!.offRoute, "200 m off on B is off route after 10 s")
        t = drive(nav, 5100.0, 90.0, 1, t)
        assertFalse(nav.state!!.offRoute, "back within 100 m on B")
        drive(nav, 9000.0, 100.0, 12, t)
        assertTrue(nav.state!!.offRoute, "100 m off on the detailed end is off route")
        assertEquals(2, nav.events.count { it.type == NavEvent.OFF_ROUTE })
    }
}

// T519
/** T519 (ADR 0040, its Amendment 2026-12-15): "Reroute from here": the swap onto a new line and the button's rule. */
class NavigatorRerouteTest {
    private val mPerDegLat = 111_195.0
    private fun east(m: Double, lat: Double) = m / (mPerDegLat * cos(lat * PI / 180))

    /** 2 km due north from 0,0, a point every 100 m. */
    private val north = NavPath("north", (0..20).map { i -> NavPoint(i * 100.0 / mPerDegLat, 0.0) })

    /** A straight line from ([lat], [lon]) to the end of [north], a point about every 50 m: the "router's" new line. */
    private fun straightToEnd(lat: Double, lon: Double): NavPath {
        val end = north.points.last()
        val n = 40
        return NavPath("north", (0..n).map { i -> NavPoint(lat + (end.lat - lat) * i / n, lon + (end.lon - lon) * i / n) })
    }

    /** A walker 500 m up the line, then 200 m east of it for 15 s: off route. Returns the last fix time. */
    private fun leave(nav: Navigator): Long {
        var t = 1_000_000L
        for (i in 0..5) { t += 1000; nav.onFix(i * 100.0 / mPerDegLat, 0.0, t) }
        val lat = 500.0 / mPerDegLat
        for (i in 0 until 15) { t += 1000; nav.onFix(lat, east(200.0, lat), t) }
        return t
    }

    @Test
    fun theSwapKeepsEventsAndTheFirstFixAndAddsRerouted() {
        val nav = Navigator(north, NavOptions(mode = TravelMode.DRIVE, planTimeS = 200.0))
        val t = leave(nav)
        assertTrue(nav.state!!.offRoute)
        val firstFix = nav.firstFixMs
        val fixes = nav.fixes
        val before = nav.events.map { it.type }
        assertEquals(listOf(NavEvent.OFF_ROUTE), before)
        val lat = 500.0 / mPerDegLat
        val lon = east(200.0, lat)
        val line = straightToEnd(lat, lon)
        val next = nav.rerouted(line, nav.options.copy(planTimeS = 150.0), lat, lon, t)
        // The events carried over, one `rerouted` added at the fix: 200 m off the old line, 500 m along it, off route for
        // 14 s (counted from the first fix off the line, as `offForS` is).
        assertEquals(before + NavEvent.REROUTED, next.events.map { it.type })
        val ev = next.events.last()
        assertEquals(t, ev.timeMs)
        assertEquals(200.0, ev.distanceM, 1.0)
        assertEquals(500.0, ev.alongM, 1.0)
        assertEquals(14.0, ev.afterS!!, 1e-9)
        assertEquals(firstFix, next.firstFixMs, "the first-fix time carries over")
        assertEquals(fixes, next.fixes, "the swap's fix is not counted again")
        assertEquals(1, next.reroutes)
        assertEquals(0, nav.reroutes, "the old navigator is unchanged")
        // The fix placed on the new line: on route, at its start; the new plan's time prices the end.
        val s = next.state!!
        assertFalse(s.offRoute)
        assertNull(s.rejoin)
        assertEquals(0.0, s.progress, 1.0)
        assertEquals(150.0, next.plannedTimeS, 1e-9)
        assertEquals(150.0, s.end.timeS, 1.0)
        // The next fix along the new line reads on route, with progress along it.
        val q = line.pointAt(100.0)
        val after = next.onFix(q.lat, q.lon, t + 1000)
        assertFalse(after.offRoute)
        assertEquals(100.0, after.progress, 2.0)
        assertEquals(fixes + 1, next.fixes)
        // A second reroute counts on.
        assertEquals(2, next.rerouted(line, next.options, q.lat, q.lon, t + 2000).reroutes)
    }

    @Test
    fun theButtonsRule() {
        assertTrue(Reroute.offered(TravelMode.DRIVE, loop = false, viaPoints = 0))
        assertTrue(Reroute.offered(TravelMode.HIKE, loop = false, viaPoints = 0), "any mode on a line that is not a loop")
        assertTrue(Reroute.offered(TravelMode.CROW, loop = false, viaPoints = 0))
        assertFalse(Reroute.offered(null, loop = false, viaPoints = 0), "a followed track has no mode")
        assertFalse(Reroute.offered(TravelMode.HIKE, loop = true, viaPoints = 0), "a loop's end is its start")
        assertFalse(Reroute.offered(TravelMode.DRIVE, loop = false, viaPoints = 1), "a kept trip's via points would be dropped")
        assertEquals(Reroute.NO_ROAD, Reroute.offNetwork(TravelMode.DRIVE))
        assertEquals(Reroute.NO_TRAIL, Reroute.offNetwork(TravelMode.HIKE))
        assertEquals(Reroute.NO_TRAIL, Reroute.offNetwork(TravelMode.BIKE))
    }

    private fun walkOffThenOnToTheEnd(): List<NavReplay.Fix> {
        val out = ArrayList<NavReplay.Fix>()
        var t = 0L
        for (i in 0..5) { t += 1000; out += NavReplay.Fix(i * 100.0 / mPerDegLat, 0.0, t) }
        val lat = 500.0 / mPerDegLat
        for (i in 1..15) { t += 1000; out += NavReplay.Fix(lat, east(i * 15.0, lat), t) } // 225 m east, off route by fix 11 or so
        // Then straight for the end from wherever the walker is, 50 m a second.
        val from = out.last()
        val line = straightToEnd(from.lat, from.lon)
        var a = 50.0
        while (a < line.totalM) { t += 1000; val p = line.pointAt(a); out += NavReplay.Fix(p.lat, p.lon, t); a += 50.0 }
        t += 1000
        out += NavReplay.Fix(north.points.last().lat, north.points.last().lon, t)
        return out
    }

    @Test
    fun theReplayReroutesAtTheOffRouteEventAndArrivesOnTheNewLine() {
        val asked = ArrayList<Pair<Double, Double>>()
        val replanner = NavReplay.Replanner { la, lo, toLat, toLon, mode ->
            assertEquals(north.points.last().lat, toLat, 1e-9)
            assertEquals(north.points.last().lon, toLon, 1e-9)
            assertEquals(TravelMode.HIKE, mode)
            asked += la to lo
            NavReplay.Replanned(Reroute.Line(straightToEnd(la, lo), 1234.0, emptyList(), emptyList()), 7)
        }
        val r = NavReplay.run(north, walkOffThenOnToTheEnd(), NavOptions(), replanner = replanner)
        assertEquals(true, r["rerouteOffered"])
        assertEquals(1, r["reroutes"])
        assertEquals(1, asked.size)
        @Suppress("UNCHECKED_CAST") val counts = r["counts"] as Map<String, Int>
        assertEquals(1, counts[NavEvent.OFF_ROUTE])
        assertEquals(1, counts[NavEvent.REROUTED])
        assertNull(counts[NavEvent.BACK_ON_ROUTE], "the walker never comes back to the old line")
        assertEquals(true, r["arrived"])
        @Suppress("UNCHECKED_CAST") val replan = (r["replans"] as List<Map<String, Any?>>).single()
        assertEquals(7L, replan["ms"])
        assertEquals(true, replan["found"])
        assertEquals(1234L, replan["newPlanTimeS"])
    }

    @Test
    fun aFailedReplanKeepsTheOldLine() {
        val replanner = NavReplay.Replanner { _, _, _, _, mode -> NavReplay.Replanned(null, 3, Reroute.offNetwork(mode)) }
        val r = NavReplay.run(north, walkOffThenOnToTheEnd(), NavOptions(mode = TravelMode.DRIVE), replanner = replanner)
        assertEquals(0, r["reroutes"])
        @Suppress("UNCHECKED_CAST") val replan = (r["replans"] as List<Map<String, Any?>>).single()
        assertEquals(Reroute.NO_ROAD, replan["notice"])
        @Suppress("UNCHECKED_CAST") val fp = r["finalPath"] as Map<String, Any?>
        assertEquals(r1(north.totalM), fp["totalM"], "the old line is still followed")
    }

    @Test
    fun aLoopIsNotRerouted() {
        // Out 1 km north and back the same way: a line whose end is its start.
        val pts = (0..10).map { i -> NavPoint(i * 100.0 / mPerDegLat, 0.0) } + (9 downTo 0).map { i -> NavPoint(i * 100.0 / mPerDegLat, east(5.0, 0.0)) }
        val loop = NavPath("loop", pts)
        val fixes = (0..20).map { i -> NavReplay.Fix(300.0 / mPerDegLat, east(200.0, 0.0), 1000L * i) }
        var calls = 0
        val r = NavReplay.run(loop, fixes, NavOptions(), replanner = { _, _, _, _, _ -> calls++; NavReplay.Replanned(null, 0) })
        assertEquals(false, r["rerouteOffered"])
        assertEquals(true, r["loop"])
        assertEquals(0, r["reroutes"])
        assertEquals(0, calls)
        @Suppress("UNCHECKED_CAST") val counts = r["counts"] as Map<String, Int>
        assertEquals(1, counts[NavEvent.OFF_ROUTE])
    }
}
// end T519
