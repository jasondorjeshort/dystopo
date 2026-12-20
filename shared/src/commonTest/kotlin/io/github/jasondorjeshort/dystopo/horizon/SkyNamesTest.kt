package io.github.jasondorjeshort.dystopo.horizon

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T514: the sky views' stable names ([SkyNames]): a frame only filters a layout made once per place. */
class SkyNamesTest {
    private val w = 1080.0
    private val h = 810.0
    private val dp = 2.625
    private val text = PanoramaText({ s -> 6.2 * dp * s.length }, -10.0 * dp, 3.0 * dp)

    /** A dense synthetic circle of peaks (fixed seed): names of mixed length, near and far, up to a few degrees up. */
    private fun peaks(n: Int = 160, seed: Long = 7, jitter: Double = 0.0, noiseSeed: Long = 99): List<HorizonLabel> {
        var x = seed
        fun next(): Double { x = (x * 6364136223846793005L + 1442695040888963407L); return ((x ushr 11).toDouble() / (1L shl 53).toDouble()) }
        var y = noiseSeed
        fun noise(): Double { y = (y * 6364136223846793005L + 1442695040888963407L); return ((y ushr 11).toDouble() / (1L shl 53).toDouble()) - 0.5 }
        return (0 until n).map { i ->
            val b = next() * 360
            val d = 1500 + next() * 28_000
            val a = -2 + next() * 8
            val ele = 1500 + next() * 2500
            val name = "Peak " + "abcdefghij".take(1 + (next() * 9).toInt()) + " $i"
            HorizonLabel(
                name, LabelKind.PEAK, b + jitter * noise() * 0.02, a + jitter * noise() * 0.02, d + jitter * noise() * 5, 0.2 + next(), ele,
                promM = 50 + next() * 900, dominant = i == 0, key = "k$i",
            )
        }
    }

    private fun aim(b: Double, fov: Double) = PanoramaAim(b, PanoramaAim.opening(w, h, b, fov).tiltDeg, fov)

    /** The names shown on a frame: key to its plate's offset from its mark. */
    private fun frame(l: SkyNames.Layout, aim: PanoramaAim): Map<String, Pair<Double, Double>> =
        l.onLens(aim.lens(w, h, dp)).associate { (n, m) -> n.at(m, dp).let { p -> n.label.key to ((p.x - m.x) to (p.y - m.y)) } }

    private fun onView(labels: List<HorizonLabel>, aim: PanoramaAim): Set<String> {
        val lens = aim.lens(w, h, dp)
        return labels.filter { lens.mark(it.angleDeg, it.bearingDeg) != null }.map { it.key }.toSet()
    }

    private fun layout(level: NameLevel = NameLevel.NORMAL, labels: List<HorizonLabel> = peaks(), prev: SkyNames.State? = null) =
        SkyNames.layout(SkyNames.rank(labels, prev), SkyNames.Space.Lens.of(w), text, dp, level, prev)

    @Test
    fun aFullPanFlipsAndMovesNoName() {
        val labels = peaks()
        val l = layout(labels = labels)
        for (fov in listOf(60.0, 30.0)) {
            val aims = (0 until 720).map { aim(it * 0.5, fov) }
            var flips = 0
            var moves = 0
            var shown = 0
            for ((a, b) in aims.zipWithNext()) {
                val fa = frame(l, a)
                val fb = frame(l, b)
                shown += fa.size
                for (k in onView(labels, a) intersect onView(labels, b)) {
                    val p = fa[k]
                    val q = fb[k]
                    if ((p == null) != (q == null)) flips++
                    else if (p != null && q != null && hypot(p.first - q.first, p.second - q.second) > 1e-6) moves++
                }
            }
            assertEquals(0, flips, "fov $fov")
            assertEquals(0, moves, "fov $fov")
            assertTrue(shown > aims.size, "fov $fov: names shown ($shown over ${aims.size} frames)")
        }
    }

    @Test
    fun zoomingInLosesNoNameAndTheLevelsNestOnEveryFrame() {
        val labels = peaks()
        val levels = NameLevel.entries.associateWith { layout(it, labels) }
        val fovs = generateSequence(PanoramaAim.MAX_FOV_DEG) { (it / 1.15).takeIf { f -> f >= PanoramaAim.MIN_FOV_DEG } }.toList()
        for (b in 0 until 360 step 20) {
            for (lv in NameLevel.entries) {
                val frames = fovs.map { aim(b.toDouble(), it) }
                for ((a, c) in frames.zipWithNext()) {
                    val lost = frame(levels.getValue(lv), a).keys.filter { it in onView(labels, c) && it !in frame(levels.getValue(lv), c) }
                    assertTrue(lost.isEmpty(), "$lv bearing $b ${a.fovDeg} to ${c.fovDeg}: lost $lost")
                }
            }
            for (fov in fovs) {
                val a = aim(b.toDouble(), fov)
                // T529: over the marks on the view; a name past the edge slides off by its plate, which More may have moved.
                val on = onView(labels, a)
                val f = frame(levels.getValue(NameLevel.FEWER), a).keys intersect on
                val n = frame(levels.getValue(NameLevel.NORMAL), a).keys intersect on
                val m = frame(levels.getValue(NameLevel.MORE), a).keys intersect on
                assertTrue(n.containsAll(f), "Fewer within Normal at bearing $b fov $fov: ${f - n}")
                assertTrue(m.containsAll(n), "Normal within More at bearing $b fov $fov: ${n - m}")
            }
        }
        val dominant = labels.first { it.dominant }.key
        for (lv in NameLevel.entries) assertTrue(levels.getValue(lv).keys.contains(dominant), "the dominant named at $lv")
        val counts = NameLevel.entries.map { lv -> (0 until 360 step 10).sumOf { frame(levels.getValue(lv), aim(it.toDouble(), 60.0)).size } }
        assertTrue(counts[0] < counts[1], "Fewer shows fewer: $counts")
        assertTrue(counts[1] <= counts[2], "More shows no fewer: $counts")
    }

    @Test
    fun noNamesOverlapOnAnUnrolledFrame() {
        val labels = peaks()
        for (lv in NameLevel.entries) {
            val l = layout(lv, labels)
            for (fov in listOf(100.0, 60.0, 30.0, 10.0)) for (b in 0 until 360 step 5) {
                val lens = aim(b.toDouble(), fov).lens(w, h, dp)
                val placed = l.onLens(lens).map { (n, m) -> n.at(m, dp) }
                for (i in placed.indices) for (j in placed.indices) if (i != j) {
                    if (i < j) assertTrue(!placed[i].box.overlaps(placed[j].box), "$lv fov $fov b $b: ${placed[i].label.name} on ${placed[j].label.name}")
                    assertTrue(!placed[i].box.overlaps(placed[j].mark), "$lv fov $fov b $b: ${placed[i].label.name} on the mark of ${placed[j].label.name}")
                }
            }
        }
    }

    @Test
    fun aFiveMetreJitterChangesNoName() {
        val first = layout()
        var prev = first.state
        for (k in 1..9) {
            // About a 5 m move: each distance within 2.5 m, each bearing and angle within a hundredth of a degree.
            val l = layout(labels = peaks(jitter = 1.0, noiseSeed = 99L + k), prev = prev)
            assertEquals(first.keys.toSet(), l.keys.toSet(), "step $k: ${first.keys.toSet() - l.keys.toSet()} / ${l.keys.toSet() - first.keys.toSet()}")
            for (n in l.names) {
                val was = first.names.first { it.label.key == n.label.key }
                assertEquals(was.place, n.place, "${n.label.name} keeps its place at step $k")
            }
            prev = l.state
        }
    }

    @Test
    fun theRoundPlotTurnedUnderUprightNames() {
        val side = LensView.REF_PLOT_DP * dp
        val labels = peaks(60)
        val ranked = SkyNames.rank(labels)
        val g0 = RimGeometry.of(side, side, dp, 0.0)
        val l = SkyNames.layout(ranked, SkyNames.Space.Rim(g0, SkyNames.TURN_ARC_DEG), text, dp)
        assertTrue(l.names.size >= 3, "${l.names.size} names")
        for (rot in -30..30 step 2) {
            val g = RimGeometry.of(side, side, dp, rot.toDouble())
            val placed = l.onRim(g).map { (n, m) -> n to n.at(m, dp) }
            for ((n, p) in placed) {
                // Upright: the plate's offset from the mark is the same at every turn.
                val m = g.at(n.label.angleDeg, n.label.bearingDeg)
                assertEquals(n.x, p.x - m.x, 1e-9)
                assertEquals(n.y, p.y - m.y, 1e-9)
            }
            for (i in placed.indices) for (j in i + 1 until placed.size) {
                assertTrue(!placed[i].second.box.overlaps(placed[j].second.box), "turned $rot: ${placed[i].first.label.name} on ${placed[j].first.label.name}")
            }
        }
        // North up, the ring labels kept off.
        val ring = g0.ringLabel(30.0, 30 * dp, -10 * dp, 3 * dp)
        val north = SkyNames.layout(ranked, SkyNames.Space.Rim(g0, 0.0, listOf(ring)), text, dp)
        for ((n, m) in north.onRim(g0)) assertTrue(!n.at(m, dp).box.overlaps(ring), "${n.label.name} on the ring label")
        // Turned round the circle, laid out again past each arc with the last state: no fewer names than a fresh layout
        // at that turn less three, and none fewer than at the start less two (a name the ring labels kept out at one turn
        // comes back at the next; before, the count fell 9, 8, 7, 4 ... 1).
        var prev: SkyNames.State? = null
        val seq = ArrayList<String>()
        var first: Int? = null
        for (turn in 0 until 360 step 35) {
            val g = RimGeometry.of(side, side, dp, turn.toDouble())
            val rings = (0..2).map { g.ringLabel(30.0 * it, 30 * dp, -10 * dp, 3 * dp) }
            val r = SkyNames.rank(labels, prev)
            val carried = SkyNames.layout(r, SkyNames.Space.Rim(g, SkyNames.TURN_ARC_DEG, rings), text, dp, prev = prev)
            val fresh = SkyNames.layout(SkyNames.rank(labels), SkyNames.Space.Rim(g, SkyNames.TURN_ARC_DEG, rings), text, dp)
            seq += "$turn:${carried.names.size}/${fresh.names.size}"
            if (first == null) first = carried.names.size
            // No decay round the turn, and close to a fresh layout there (9 to 11 carried against 9 to 12 fresh).
            assertTrue(carried.names.size >= first!! - 2 && carried.names.size >= fresh.names.size - 3, "carried/fresh by turn: ${seq.joinToString(" ")}")
            prev = carried.state
        }
    }

    /** The aim (fov [fov], the opening's tilt) that puts [l]'s mark at x = [x] px, by bisection on the bearing. */
    private fun aimWithMarkAt(l: HorizonLabel, x: Double, fov: Double): PanoramaAim {
        var lo = l.bearingDeg - fov
        var hi = l.bearingDeg + fov
        repeat(80) {
            val mid = (lo + hi) / 2
            // Turning the view right moves the mark left.
            if (aim(mid, fov).lens(w, h, dp).project(l.angleDeg, l.bearingDeg)!!.x > x) lo = mid else hi = mid
        }
        return aim((lo + hi) / 2, fov)
    }

    private val lone = HorizonLabel("A Rather Long Peak Name", LabelKind.PEAK, 90.0, 1.5, 8000.0, 1.0, 2500.0, promM = 400.0, dominant = true, key = "lone")

    @Test
    fun t529ANameSlidesOffTheLeftEdgeAtItsOffsetAndIsGoneAWholeBoxPast() {
        // The layout's own place for a lone name (beside its mark, so on the view at 1 px off): shown at its offset.
        val real = layout(labels = listOf(lone))
        val fov = 60.0
        val realOn = frame(real, aim(lone.bearingDeg, fov)).getValue("lone")
        val realOff = frame(real, aimWithMarkAt(lone, -1.0, fov))
        assertEquals(realOn, realOff["lone"], "the layout's name at its offset with its mark 1 px off the left edge")
        // A name on its first step above its mark (its plate centred over the mark), so the plate crosses the edge.
        val mark0 = HorizonLabels.markBox(lone, RimPt(0.0, 0.0), dp)
        val p = SkyNames.places(text.width(lone.name), text, dp, RimPt(0.0, -1.0), false).first { it.x == 0.0 && !it.box.overlaps(mark0) }
        val n = SkyNames.Name(SkyNames.rank(listOf(lone)).single(), 0, p.index, p.x, p.y, p.box, p.leader, 0.0, false)
        val l = SkyNames.Layout(NameLevel.NORMAL, listOf(n), SkyNames.State(), 1, 0, 0.0, SkyNames.Space.Lens.of(w))
        val centre = aim(lone.bearingDeg, fov)
        val onView = frame(l, centre).getValue("lone")
        // 1 px off the left edge: still shown, its plate crossing the edge, at the offset it has on the view.
        val a = aimWithMarkAt(lone, -1.0, fov)
        val lens = a.lens(w, h, dp)
        val shown = l.onLens(lens)
        assertEquals(1, shown.size, "named with its mark 1 px off the left edge")
        val (sn, m) = shown.single()
        assertEquals(-1.0, m.x, 1e-6)
        assertEquals(null, lens.mark(lone.angleDeg, lone.bearingDeg), "the mark itself is off the view")
        val box = sn.at(m, dp).box
        assertTrue(box.left < 0 && box.right > 0, "the plate crosses the edge: $box")
        val off = frame(l, a).getValue("lone")
        assertEquals(onView.first, off.first, 1e-9)
        assertEquals(onView.second, off.second, 1e-9)
        // A whole plate past the edge (and the triangle's half width): gone.
        val gone = aimWithMarkAt(lone, -(n.box.right + 6 * dp) - 1.0, fov)
        assertTrue(l.onLens(gone.lens(w, h, dp)).isEmpty(), "gone a whole plate past the edge")
        // Sliding: each step left the name stays shown until no part of it is on the view, never flipping back.
        var was = true
        var steps = 0
        for (x in -1 downTo -(n.box.right.toInt() + 40)) {
            val s = l.onLens(aimWithMarkAt(lone, x.toDouble(), fov).lens(w, h, dp)).isNotEmpty()
            assertTrue(was || !s, "shown again at x $x after it left")
            if (s) steps++
            was = s
        }
        assertTrue(steps > 10, "shown over $steps px of slide")
    }

    @Test
    fun t529ANamePlacedLeftOfItsMarkLeavesAtTheRight() {
        // A name on its left side place (the plate wholly left of the mark), as the layout gives it beside a crowded mark.
        val w0 = text.width(lone.name)
        val mark0 = HorizonLabels.markBox(lone, RimPt(0.0, 0.0), dp)
        val p = SkyNames.places(w0, text, dp, RimPt(0.0, -1.0), false).first { it.box.right < 0 && !it.box.overlaps(mark0) }
        val scored = SkyNames.rank(listOf(lone)).single()
        val name = SkyNames.Name(scored, 0, p.index, p.x, p.y, p.box, p.leader, 0.0, false)
        val l = SkyNames.Layout(NameLevel.NORMAL, listOf(name), SkyNames.State(), 1, 0, 0.0, SkyNames.Space.Lens.of(w))
        val fov = 60.0
        // Mark 1 px past the right edge and 20 px past it: the plate is still on the view.
        for (past in listOf(1.0, 20.0)) {
            val a = aimWithMarkAt(lone, w + past, fov)
            val (n, m) = l.onLens(a.lens(w, h, dp)).single()
            assertEquals(w + past, m.x, 1e-6)
            val b = n.at(m, dp).box
            assertTrue(b.left < w && b.right < m.x, "the plate on the view, left of its mark: $b")
        }
        // Its plate's left edge past the right edge: gone.
        val gone = aimWithMarkAt(lone, w - p.box.left + 1.0, fov)
        assertTrue(l.onLens(gone.lens(w, h, dp)).isEmpty())
    }

    @Test
    fun t529BehindTheViewerAndBelowItsLeastZoomANameIsGone() {
        val l = layout(labels = listOf(lone))
        // Behind the viewer: project is null.
        val back = aim(lone.bearingDeg + 180, 60.0)
        assertEquals(null, back.lens(w, h, dp).project(lone.angleDeg, lone.bearingDeg))
        assertTrue(l.onLens(back.lens(w, h, dp)).isEmpty())
        // The least zoom still applies at the edge: the same name needing more zoom than the view has is not shown.
        val n = l.names.single()
        val needy = SkyNames.Name(n.scored, 0, n.place, n.x, n.y, n.box, n.leader, 1e9, false)
        val nl = SkyNames.Layout(NameLevel.NORMAL, listOf(needy), SkyNames.State(), 1, 0, 0.0, SkyNames.Space.Lens.of(w))
        assertTrue(nl.onLens(aim(lone.bearingDeg, 60.0).lens(w, h, dp)).isEmpty(), "below its least zoom on the view")
        assertTrue(nl.onLens(aimWithMarkAt(lone, -1.0, 60.0).lens(w, h, dp)).isEmpty(), "below its least zoom at the edge")
        assertTrue(l.onLens(aimWithMarkAt(lone, -1.0, 60.0).lens(w, h, dp)).isNotEmpty(), "its zoom reached at the edge")
    }

    @Test
    fun lookingDownAPeakBelowAndARimPeakOnOneBearingAreBothNamed() {
        // Cause 5 of the 2026-12-07 finding: the round plot's gap was by bearing alone.
        val below = HorizonLabel("Below", LabelKind.PEAK, 90.0, -35.0, 2000.0, 1.0, 1200.0, promM = 400.0, key = "below")
        val rim = HorizonLabel("Rim Peak", LabelKind.PEAK, 90.3, 1.0, 15_000.0, 1.0, 3200.0, promM = 900.0, dominant = true, key = "rim")
        val side = LensView.REF_PLOT_DP * dp
        val g = RimGeometry.of(side, side, dp, 0.0, down = true, beyondDeg = LookDown.beyondDeg(doubleArrayOf(1.0, 0.5), true))
        val l = SkyNames.layout(SkyNames.rank(listOf(below, rim)), SkyNames.Space.Rim(g), text, dp)
        assertEquals(setOf("below", "rim"), l.keys.toSet())
    }
}
