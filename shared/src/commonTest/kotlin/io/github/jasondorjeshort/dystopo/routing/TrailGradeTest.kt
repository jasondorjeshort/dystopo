package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T502: the trail's grade on the route ([TrailGrades] from [Router.plan]'s step loop, [TrailGradeText]'s words) on a synthetic
 * line along the equator, three ways of about 111 m each (0.001 degree of longitude): a hiking (T1) path, an alpine hiking
 * (T4) path that is poorly visible, and an informal path with no grade.
 */
class TrailGradeTest {
    private val source = GraphSource("test", "fp", "", 14, 0, drive = true) // with the road data, so a drive can plan
    private val m = ContourUnits.METERS
    private val stepM = 111.2

    private fun graph(vararg lines: WayLine) = RoutingGraphBuilder(null).build(lines.toList(), source)

    private fun path(sac: Int = 0, flags: Int = 0) = WayAttrs(WayClass.PATH, sac = sac, flags = flags)

    private fun line(attrs: WayAttrs, fromLon: Double, toLon: Double) = WayLine.of(attrs, 0.0 to fromLon, 0.0 to toLon)

    private val three = graph(
        line(path(sac = 1), 0.0, 0.001),
        line(path(sac = 4, flags = WayAttrs.POOR_VISIBILITY), 0.001, 0.002),
        line(path(flags = WayAttrs.INFORMAL), 0.002, 0.003),
    )

    private fun plan(g: RoutingGraph, mode: TravelMode, toLon: Double = 0.003): PlannedRoute {
        val r = Router(g).route(0.0, 0.0, 0.0, toLon, mode)
        assertIs<RouteResult.Found>(r, "expected a route, got $r")
        return r.plan
    }

    @Test
    fun aGradedPoorlyVisibleAndInformalRouteOnFoot() {
        val p = plan(three, TravelMode.HIKE)
        val g = p.grades
        assertEquals(4, g.maxSac)
        assertEquals(setOf(1, 4), g.metersBySac.keys)
        assertEquals(stepM, g.metersBySac.getValue(1), 0.5)
        assertEquals(stepM, g.metersBySac.getValue(4), 0.5)
        assertEquals(stepM, g.poorlyVisibleM, 0.5)
        assertEquals(stepM, g.informalM, 0.5)
        // Three stretches in route order, each over its own points, from where it starts along the route.
        assertEquals(listOf(1, 4, 0), g.stretches.map { it.sac })
        assertEquals(listOf(false, true, false), g.stretches.map { it.poorlyVisible })
        assertEquals(listOf(false, false, true), g.stretches.map { it.informal })
        assertEquals(0.0, g.stretches[0].fromM, 0.01)
        assertEquals(stepM, g.stretches[1].fromM, 0.5)
        assertEquals(2 * stepM, g.stretches[2].fromM, 1.0)
        assertEquals(0, g.stretches.first().first)
        assertEquals(p.route.points.size - 1, g.stretches.last().last)
        for (k in 1 until g.stretches.size) assertEquals(g.stretches[k - 1].last, g.stretches[k].first)
        // The card's line names the highest grade (from T3 on foot) and the two flags; the sheet adds T1.
        assertEquals("111 m of alpine hiking (T4), 111 m poorly visible, 111 m informal", TrailGradeText.cardLine(g, TravelMode.HIKE, m))
        assertEquals(
            listOf("Alpine hiking (T4): 111 m", "Hiking (T1): 111 m", "Poorly visible: 111 m. Path hard to see in places", "Informal: 111 m. Not an official, maintained trail."),
            TrailGradeText.totals(g, TravelMode.HIKE, m),
        )
        assertEquals(
            listOf("At 0 m: 111 m of hiking (T1)", "At 111 m: 111 m of alpine hiking (T4), poorly visible", "At 222 m: 111 m informal"),
            TrailGradeText.shownStretches(g, TravelMode.HIKE).map { TrailGradeText.row(it, TravelMode.HIKE, m) },
        )
        assertEquals("365 ft of alpine hiking (T4), 365 ft poorly visible, 365 ft informal", TrailGradeText.cardLine(g, TravelMode.HIKE, ContourUnits.FEET))
        // In the route's JSON (`devtool route`, `GET /route`).
        @Suppress("UNCHECKED_CAST")
        val j = p.json()["grades"] as Map<String, Any?>
        assertEquals("T4", j["maxGrade"])
        assertEquals(listOf("T4", "T1"), (j["metersByGrade"] as Map<*, *>).keys.toList())
        assertEquals(3, (j["stretches"] as List<*>).size)
        assertEquals("T4", ((j["stretches"] as List<*>)[1] as Map<*, *>)["grade"])
    }

    @Test
    fun aBikeShowsNoGradeOnlyTheFlags() {
        val p = plan(three, TravelMode.BIKE)
        // The figures are kept (the JSON's), but the words name no grade: sac_scale is a walker's scale.
        assertEquals(4, p.grades.maxSac)
        assertEquals("111 m poorly visible, 111 m informal", TrailGradeText.cardLine(p.grades, TravelMode.BIKE, m))
        val totals = TrailGradeText.totals(p.grades, TravelMode.BIKE, m)
        assertEquals(listOf("Poorly visible: 111 m. Path hard to see in places", "Informal: 111 m. Not an official, maintained trail."), totals)
        val rows = TrailGradeText.shownStretches(p.grades, TravelMode.BIKE).map { TrailGradeText.row(it, TravelMode.BIKE, m) }
        assertEquals(listOf("At 111 m: 111 m poorly visible", "At 222 m: 111 m informal"), rows)
        assertFalse((listOf(TrailGradeText.cardLine(p.grades, TravelMode.BIKE, m)!!) + totals + rows).any { "(T" in it || "hiking" in it })
        // Two poorly visible stretches that meet where the grade changes are one on a bike, two on foot.
        val joined = graph(line(path(sac = 1, flags = WayAttrs.POOR_VISIBILITY), 0.0, 0.001), line(path(sac = 5, flags = WayAttrs.POOR_VISIBILITY), 0.001, 0.002))
        assertEquals(listOf("At 0 m: 222 m poorly visible"), TrailGradeText.shownStretches(plan(joined, TravelMode.BIKE, 0.002).grades, TravelMode.BIKE).map { TrailGradeText.row(it, TravelMode.BIKE, m) })
        assertEquals(2, TrailGradeText.shownStretches(plan(joined, TravelMode.HIKE, 0.002).grades, TravelMode.HIKE).size)
        // Graded alone, a bike has no line at all.
        val graded = plan(graph(line(path(sac = 5), 0.0, 0.002)), TravelMode.BIKE, 0.002)
        assertNull(TrailGradeText.cardLine(graded.grades, TravelMode.BIKE, m))
        assertEquals("222 m of demanding alpine hiking (T5)", TrailGradeText.cardLine(plan(graph(line(path(sac = 5), 0.0, 0.002)), TravelMode.HIKE, 0.002).grades, TravelMode.HIKE, m))
    }

    @Test
    fun underT3OnFootTheCardHasNoLineButTheSheetNamesTheGrade() {
        val p = plan(graph(line(path(sac = 2), 0.0, 0.001)), TravelMode.HIKE, 0.001)
        assertEquals(2, p.grades.maxSac)
        assertNull(TrailGradeText.cardLine(p.grades, TravelMode.HIKE, m))
        assertEquals(listOf("Mountain hiking (T2): 111 m"), TrailGradeText.totals(p.grades, TravelMode.HIKE, m))
        // T3 is the card's first grade.
        val t3 = plan(graph(line(path(sac = 3), 0.0, 0.001)), TravelMode.HIKE, 0.001)
        assertEquals("111 m of demanding mountain hiking (T3)", TrailGradeText.cardLine(t3.grades, TravelMode.HIKE, m))
        assertEquals("difficult alpine hiking (T6)", TrailGradeText.words(6))
    }

    @Test
    fun consecutiveWaysOfOneGradeAreOneStretch() {
        val p = plan(graph(line(path(sac = 4), 0.0, 0.001), line(path(sac = 4), 0.001, 0.002), line(path(sac = 3), 0.002, 0.003)), TravelMode.HIKE)
        assertEquals(listOf(4, 3), p.grades.stretches.map { it.sac })
        assertEquals(2 * stepM, p.grades.stretches[0].distanceM, 1.0)
        // The card names each grade from T3, highest first; T1 and T2 only in the sheet (the first test).
        assertEquals("222 m of alpine hiking (T4), 111 m of demanding mountain hiking (T3)", TrailGradeText.cardLine(p.grades, TravelMode.HIKE, m))
        assertEquals(listOf("Alpine hiking (T4): 222 m", "Demanding mountain hiking (T3): 111 m"), TrailGradeText.totals(p.grades, TravelMode.HIKE, m))
    }

    @Test
    fun anUngradedRouteHasNothing() {
        val p = plan(graph(line(path(), 0.0, 0.002)), TravelMode.HIKE, 0.002)
        assertTrue(p.grades.isEmpty)
        assertEquals(TrailGrades.NONE, p.grades)
        assertNull(TrailGradeText.cardLine(p.grades, TravelMode.HIKE, m))
        assertEquals(emptyList(), TrailGradeText.totals(p.grades, TravelMode.HIKE, m))
        // The JSON still says so on foot: no grade, nothing flagged.
        @Suppress("UNCHECKED_CAST")
        val j = p.json()["grades"] as Map<String, Any?>
        assertNull(j["maxGrade"])
        assertEquals(0.0, j["poorlyVisibleM"])
    }

    @Test
    fun emptyOnADriveAndALine() {
        // A drive over a minor road tagged with a grade and both flags: no grades, no JSON field, no line.
        val road = graph(WayLine.of(WayAttrs(WayClass.MINOR, Surface.PAVED, sac = 4, flags = WayAttrs.POOR_VISIBILITY or WayAttrs.INFORMAL), 0.0 to 0.0, 0.0 to 0.003))
        val drive = plan(road, TravelMode.DRIVE)
        assertEquals(TrailGrades.NONE, drive.grades)
        assertFalse("grades" in drive.json())
        assertNull(TrailGradeText.cardLine(drive.grades, TravelMode.DRIVE, m))
        // The same line by a hike shows them, so the drive's emptiness is the mode's.
        assertEquals(4, plan(road, TravelMode.HIKE).grades.maxSac)
        // Even handed a graded set, the words say nothing on a drive or a line.
        val g = plan(three, TravelMode.HIKE).grades
        assertNull(TrailGradeText.cardLine(g, TravelMode.DRIVE, m))
        assertNull(TrailGradeText.cardLine(g, TravelMode.CROW, m))
        assertEquals(emptyList(), TrailGradeText.shownStretches(g, TravelMode.CROW))
        val crow = Crow.plan(0.0, 0.0, 0.01, 0.01, null)
        assertEquals(TrailGrades.NONE, crow.grades)
        assertFalse("grades" in crow.json())
    }
}
