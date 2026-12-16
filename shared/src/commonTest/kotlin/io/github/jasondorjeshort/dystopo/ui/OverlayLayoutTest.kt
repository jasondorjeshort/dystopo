package io.github.jasondorjeshort.dystopo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T224: [OverlayLayout] over a grid of phone windows, portrait and landscape, at font scales 1.0, 1.5 and 2.0, with every
 * combination of cards. Sizes follow what `GET /layout` read on an emulator (the chips capped at 1.3, the cards and the
 * strip at the system's non-linear curve).
 */
class OverlayLayoutTest {
    private class Phone(val w: Float, val h: Float)

    private val phones = listOf(Phone(320f, 568f), Phone(360f, 640f), Phone(360f, 740f), Phone(393f, 851f), Phone(411f, 731f), Phone(412f, 915f), Phone(448f, 998f))

    /** The system's curve, near enough: larger type grows less (Android 14). */
    private fun curve(scale: Float) = when {
        scale <= 1f -> 1f
        scale <= 1.5f -> 1.4f
        else -> 1.75f
    }

    /**
     * T326: the credit line as `about/AttributionLine.kt` draws it: [oneLine] dp wide on one line, so many lines at a width
     * (the words break short of it: a tenth more), each [lineDp] tall, capped at [maxLines] (ellipsised past it). The Rainier
     * pack's credit with the Flights layer's notice, near enough.
     */
    private class CreditText(val oneLine: Float, val lineDp: Float, val maxLines: Int) {
        fun lines(room: Float): Int = kotlin.math.ceil(oneLine * 1.1f / room.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        fun size(room: Float): OverlaySize = OverlaySize(minOf(oneLine * 1.1f, room), minOf(lines(room), maxLines) * lineDp + 4f)
    }

    private fun creditText(k: Float) = CreditText(330f * k, 13f * k, 3)

    /** T326: the switch's three segments ("Map | Horizon | Panorama", 249 dp at 1.0 and 294 at 2.0 on an emulator), capped as the chips are. */
    private fun switchSize(chip: Float) = OverlaySize(249f * chip, 48f * chip)

    private fun input(w: Float, h: Float, landscape: Boolean, scale: Float, cards: Int, buttons: Int, offCentre: Boolean, online: Boolean): OverlayInput {
        val k = curve(scale)
        val chip = minOf(k, 1.3f)
        fun card(natural: Float, least: Float, headline: Float, width: Float) = OverlayCard(natural * k, least * k, headline * k, minOf(width, w - 16f))
        // T326: the credit beside the switch with 240 dp of room there, else above it across the window (choice h).
        val insetRight = if (landscape) 48f else 0f
        val beside = OverlayLayout.creditRoomBeside(w, 0f, insetRight, switchSize(chip).width)
        val credit = creditText(k).size(if (OverlayLayout.creditAbove(beside)) OverlayLayout.creditRoomAcross(w, 0f, insetRight) else beside)
        return OverlayInput(
            windowWidth = w, windowHeight = h,
            insetTop = 24f, insetBottom = if (landscape) 0f else 48f, insetRight = if (landscape) 48f else 0f,
            fontScale = scale,
            search = OverlaySize(OverlayLayout.SEARCH_WIDTH, 40f * chip),
            topRow = OverlaySize(150f * chip, 36f * chip),
            credit = credit,
            online = if (online) OverlaySize(140f * chip, 66f * chip) else null,
            trackBar = OverlaySize(170f * chip, 36f * chip),
            routes = OverlaySize(70f * chip, 36f * chip),
            activity = OverlaySize(78f * chip, 36f * chip), // T263
            horizonSwitch = switchSize(chip), // T309: map chrome, capped as the chips are; T326: three segments
            scaleBar = OverlaySize(112f, 36f * k),
            strip = listOf(OverlaySize(84f * k, 40f * k), OverlaySize(70f * k, 40f * k), OverlaySize(70f * k, 40f * k), OverlaySize(60f * k, 40f * k)),
            buttons = buttons, offCentre = offCentre,
            navigation = if (cards and 1 != 0) card(230f, 150f, 70f, 520f) else null,
            warning = if (cards and 2 != 0) card(190f, 110f, 80f, 420f) else null,
            planning = if (cards and 4 != 0) card(320f, 140f, 44f, 420f) else null,
            trip = if (cards and 8 != 0) card(240f, 120f, 40f, 440f) else null,
            update = if (cards and 16 != 0) card(110f, 90f, 50f, 440f) else null,
        )
    }

    private fun grid(each: (OverlayInput, OverlayPlacement, String) -> Unit) {
        for (p in phones) for (landscape in listOf(false, true)) for (scale in listOf(1f, 1.5f, 2f)) for (cards in 0 until 32) {
            for (buttons in 1..3) for (off in listOf(false, true)) for (online in listOf(false, true)) {
                val w = if (landscape) p.h else p.w
                val h = if (landscape) p.w else p.h
                val i = input(w, h, landscape, scale, cards, buttons, off, online)
                each(i, OverlayLayout.place(i), "${w}x$h scale $scale cards $cards buttons $buttons off $off online $online")
            }
        }
    }

    private fun OverlayPlacement.isShown(id: String) = this[id]?.rect != null

    @Test
    fun theScaleBarNeverYieldsToTheStripsExtraEntries() = grid { i, o, at -> // T257
        val k = i.strip[0].height / 40f
        val extra = i.copy(strip = i.strip + List(3) { OverlaySize(90f * k, 40f * k) }, stripCore = i.strip.size)
        val e = OverlayLayout.place(extra)
        assertEquals(emptyList(), e.overlaps(), at)
        if (o.isShown(OverlayIds.SCALE_BAR)) assertTrue(e.isShown(OverlayIds.SCALE_BAR), "the extra entries cost the scale bar at $at")
        if (!e.isShown(OverlayIds.SCALE_BAR)) assertTrue(e.entriesDrawn <= i.strip.size, "extra entries kept with the scale bar gone at $at")
        if (e.isShown(OverlayIds.SCALE_BAR) && o.isShown(OverlayIds.STRIP)) assertTrue(e.entriesDrawn >= o.entriesDrawn, "the core entries kept at $at")
    }

    /** T263: the activity chip in [o]: under the settings row and the Routes chip, at the chips' right edge; it goes first. */
    private fun activityChipHolds(i: OverlayInput, o: OverlayPlacement, at: String) {
        val a = assertNotNull(o[OverlayIds.ACTIVITY], "the activity chip is placed or hidden at $at")
        val r = a.rect
        if (r == null) {
            assertEquals(OverlayLayout.REASON_NO_ROOM, a.reason, at)
            return
        }
        val row = assertNotNull(o[OverlayIds.SETTINGS_ROW]?.rect, at)
        assertTrue(r.top >= row.bottom, "the activity chip $r under the settings row $row at $at")
        val right = i.windowWidth - i.insetRight - 8f
        assertTrue(kotlin.math.abs(r.right - right) < 0.01f, "the activity chip $r at the chips' right edge $right at $at")
        o[OverlayIds.ROUTES]?.rect?.let { routes -> assertTrue(r.top >= routes.bottom, "the activity chip $r under the Routes chip $routes at $at") }
        o[OverlayIds.TRACK_BAR]?.rect?.let { bar -> assertTrue(r.top >= bar.bottom, "the activity chip $r under the track bar $bar at $at") }
        // It yields before the Routes chip: shown with the bar and Routes up, Routes is shown too.
        if (i.routes != null && o.isShown(OverlayIds.TRACK_BAR)) assertTrue(o.isShown(OverlayIds.ROUTES), "the Routes chip hid before the activity chip at $at")
    }

    @Test
    fun theActivityChipSitsUnderTheRoutesChipAndGoesFirst() = grid { i, o, at -> // T263
        activityChipHolds(i, o, at)
        val j = drawnFrom(i)
        activityChipHolds(j, OverlayLayout.place(j), "drawn: $at")
    }

    @Test
    fun theActivityChipIsShownOnACommonPhone() { // T263: upright and on its side, at 1.0 and 2.0, no card
        for (landscape in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            val i = input(if (landscape) 915f else 412f, if (landscape) 412f else 915f, landscape, scale, 0, 1, false, true)
            assertTrue(OverlayLayout.place(i).isShown(OverlayIds.ACTIVITY), "landscape $landscape scale $scale")
            assertTrue(OverlayLayout.place(drawnFrom(i)).isShown(OverlayIds.ACTIVITY), "drawn: landscape $landscape scale $scale")
        }
    }

    @Test
    fun theActivityChipYieldsToAnOpenTrackPanelItLeavesShort() { // T263: landscape at 2.0, the picker open under the bar
        val i = drawnFrom(input(915f, 412f, true, 2f, 0, 1, false, true)).copy(trackPanel = 300f)
        val o = OverlayLayout.place(i)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.ACTIVITY]?.reason)
        val without = OverlayLayout.place(i.copy(activity = null))
        assertEquals(without.trackRoom, o.trackRoom, "the panel gets the room it had before the chip")
        assertEquals(emptyList(), o.overlaps())
        // A short panel leaves the chip in place.
        assertTrue(OverlayLayout.place(i.copy(trackPanel = 10f)).isShown(OverlayIds.ACTIVITY))
    }

    // T431
    /** T431: [i] with the map's Flights toggle up (Flight tracking on), sized as the chips are (48 dp tall at the least). */
    private fun withFlights(i: OverlayInput): OverlayInput {
        val chip = (i.activity?.height ?: 36f) / 36f
        return i.copy(flights = OverlaySize(84f * chip, maxOf(48f, 36f * chip)))
    }

    /** T431: the Flights toggle under the activity chip at the chips' right edge, or hidden for room; nothing overlaps. */
    @Test
    fun theFlightsToggleSitsUnderTheActivityChipAndNothingOverlaps() = grid { i0, _, at ->
        val i = withFlights(i0)
        for ((j, where) in listOf(i to at, drawnFrom(i) to "drawn: $at")) {
            val o = OverlayLayout.place(j)
            assertEquals(emptyList(), o.overlaps(), where)
            val f = assertNotNull(o[OverlayIds.FLIGHTS], "the Flights toggle is placed or hidden at $where")
            val r = f.rect ?: run { assertEquals(OverlayLayout.REASON_NO_ROOM, f.reason, where); null } ?: continue
            o[OverlayIds.ACTIVITY]?.rect?.let { a -> assertTrue(r.top >= a.bottom, "the Flights toggle $r under the activity chip $a at $where") }
            val right = j.windowWidth - j.insetRight - 8f
            assertTrue(kotlin.math.abs(r.right - right) < 0.01f, "the Flights toggle $r at the chips' right edge $right at $where")
            assertTrue(r.height >= 48f - 0.01f, "the Flights toggle $r at least 48 dp tall at $where")
        }
    }

    /** T431 (ADR 0078 §2): the toggle is shown on a common phone upright and on its side, at font scale 1.0 and 2.0, no card. */
    @Test
    fun theFlightsToggleIsShownOnACommonPhone() {
        for (landscape in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            val i = withFlights(input(if (landscape) 915f else 412f, if (landscape) 412f else 915f, landscape, scale, 0, 1, false, true))
            assertTrue(OverlayLayout.place(i).isShown(OverlayIds.FLIGHTS), "landscape $landscape scale $scale")
            assertTrue(OverlayLayout.place(drawnFrom(i)).isShown(OverlayIds.FLIGHTS), "drawn: landscape $landscape scale $scale")
            assertTrue(OverlayLayout.place(i).isShown(OverlayIds.ACTIVITY), "the activity chip kept beside it: landscape $landscape scale $scale")
        }
    }

    /** T431: to an open activity picker it leaves short, the Flights toggle yields before the activity chip. */
    @Test
    fun theFlightsToggleYieldsFirstToAnOpenTrackPanel() {
        val i = drawnFrom(withFlights(input(915f, 412f, true, 2f, 0, 1, false, true))).copy(trackPanel = 300f)
        val o = OverlayLayout.place(i)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.FLIGHTS]?.reason)
        assertEquals(emptyList(), o.overlaps())
        assertEquals(OverlayLayout.place(i.copy(flights = null)).trackRoom, o.trackRoom, "the panel gets the room it had without the toggle")
        assertTrue(OverlayLayout.place(i.copy(trackPanel = 10f)).isShown(OverlayIds.ACTIVITY), "a short panel leaves the activity chip in place")
    }
    // end T431

    @Test
    fun theRectanglesNeverIntersect() = grid { _, o, at ->
        assertEquals(emptyList(), o.overlaps(), at)
    }

    @Test
    fun everyRectangleStaysInTheWindow() = grid { i, o, at ->
        for (e in o.elements) {
            val r = e.rect ?: continue
            assertTrue(r.left >= 0f && r.top >= 0f && r.right <= i.windowWidth + 0.01f && r.bottom <= i.windowHeight + 0.01f, "$at: ${e.id} $r")
            assertTrue(r.width >= 0f && r.height > 0f, "$at: ${e.id} $r")
        }
    }

    @Test
    fun theNeverHiddenAreShown() = grid { i, o, at ->
        assertTrue(o.isShown(OverlayIds.CREDIT), at)
        assertTrue(o.isShown(OverlayIds.SEARCH), at)
        if (i.navigation != null) assertTrue(o.isShown(OverlayIds.NAV_CARD), at)
        if (i.warning != null) assertTrue(o.isShown(OverlayIds.WARNING_CARD), at)
        if (i.offCentre) assertTrue(o.isShown(OverlayIds.POSITION), at)
        if (i.planning != null && i.navigation == null) assertTrue(o.isShown(OverlayIds.PLANNING_CARD), at)
        if (i.planning != null && i.navigation != null) assertEquals(OverlayLayout.REASON_NAVIGATING, o[OverlayIds.PLANNING_CARD]?.reason, at)
    }

    @Test
    fun theHidingOrderHolds() = grid { i, o, at ->
        val lockGone = i.buttons >= 3 && !o.isShown(OverlayIds.LOCK)
        val orientationGone = i.buttons >= 2 && !o.isShown(OverlayIds.ORIENTATION)
        val barGone = !o.isShown(OverlayIds.SCALE_BAR)
        val entriesLeftOut = o.entriesDrawn < i.strip.size
        val stripGone = !o.isShown(OverlayIds.STRIP)
        if (orientationGone && i.buttons >= 3) assertTrue(lockGone, "$at: the lock before the orientation button")
        if (barGone) {
            if (i.buttons >= 2) assertTrue(orientationGone, "$at: the orientation button before the scale bar")
            if (i.buttons >= 3) assertTrue(lockGone, at)
        }
        if (entriesLeftOut) assertTrue(barGone, "$at: the scale bar before the entries")
        if (stripGone) assertEquals(0, o.entriesDrawn, at)
        if (!o.isShown(OverlayIds.POSITION)) {
            assertFalse(i.offCentre, at)
            assertTrue(stripGone, "$at: the position button after the elevation")
        }
    }

    @Test
    fun theElevationIsTheLastEntryToGo() {
        // Tall enough for the plate with the elevation alone and nothing more: the first entry is the one drawn.
        val base = input(360f, 640f, false, 2f, 2 or 4, 1, false, false)
        var seen = false
        for (h in 640..1000 step 2) {
            val o = OverlayLayout.place(base.copy(windowHeight = h.toFloat()))
            if (o.entriesDrawn == 1) {
                seen = true
                assertEquals(base.strip[0].height + 6f, o[OverlayIds.STRIP]?.rect?.height, "the elevation alone at $h")
            }
        }
        assertTrue(seen, "some height leaves the elevation alone")
    }

    @Test
    fun theLadderOnlyWalksDownAsTheRoomShrinks() {
        val base = input(360f, 800f, false, 2f, 2 or 4, 3, false, false)
        var last = Int.MAX_VALUE
        for (h in 800 downTo 340 step 4) {
            val o = OverlayLayout.place(base.copy(windowHeight = h.toFloat()))
            val score = o.buttonsDrawn * 100 + (if (o.isShown(OverlayIds.SCALE_BAR)) 50 else 0) + o.entriesDrawn
            assertTrue(score <= last, "at height $h: $score after $last")
            last = score
        }
    }

    @Test
    fun cardsYieldBeforeAnythingIsHidden() {
        // A warning that would take the whole band scrolls, and the buttons and the scale bar stay.
        // T263: without the activity chip, which as a chip keeps its room before the ladder walks (here it costs the lock).
        val i = input(393f, 851f, false, 2f, 2, 3, false, true).let { it.copy(warning = it.warning!!.copy(natural = 2000f), activity = null) }
        val o = OverlayLayout.place(i)
        assertEquals(OverlayState.COMPACT, o[OverlayIds.WARNING_CARD]?.state)
        assertEquals(OverlayLayout.REASON_SCROLLS, o[OverlayIds.WARNING_CARD]?.reason)
        // T326: at 2.0 the credit line stands above the three-segment switch (choice h); that band is taken from the ladder,
        // in its order, the warning having scrolled first.
        assertTrue(OverlayLayout.creditAbove(i))
        assertTrue(o.isShown(OverlayIds.POSITION))
        if (!o.isShown(OverlayIds.SCALE_BAR)) assertTrue(!o.isShown(OverlayIds.LOCK) && !o.isShown(OverlayIds.ORIENTATION))
        if (!o.isShown(OverlayIds.ORIENTATION)) assertTrue(!o.isShown(OverlayIds.LOCK))
    }

    @Test
    fun aHeadlineStaysWholeOnACommonPhone() {
        for (landscape in listOf(false, true)) for (scale in listOf(1f, 1.5f, 2f)) for (cards in listOf(1, 2, 4, 3, 6)) {
            // T315: on its side the emulator's 914 x 411; at 360 dp tall the switch's band at the bottom leaves a warning's headline short at 1.5.
            val w = if (landscape) 914f else 360f
            val h = if (landscape) 411f else 800f
            val o = OverlayLayout.place(input(w, h, landscape, scale, cards, 1, true, true))
            for (id in listOf(OverlayIds.NAV_CARD, OverlayIds.WARNING_CARD)) {
                val e = o[id] ?: continue
                assertTrue(e.reason != OverlayLayout.REASON_HEADLINE_SCROLLS, "$w x $h scale $scale cards $cards: $id ${e.rect}")
            }
        }
    }

    @Test
    fun aPhoneOnItsSideKeepsTheChipsInTheirOwnColumn() {
        // Navigating at 2.0 on a phone on its side: the card takes the rest, and the chips stay beside it.
        val o = OverlayLayout.place(input(800f, 360f, true, 2f, 1, 1, true, false))
        assertTrue(o.sideColumn)
        val nav = assertNotNull(o[OverlayIds.NAV_CARD]?.rect)
        val bar = assertNotNull(o[OverlayIds.TRACK_BAR]?.rect)
        assertTrue(bar.left >= nav.right, "$bar beside $nav")
        assertTrue(o.isShown(OverlayIds.POSITION))
    }

    @Test
    fun headlinesThatDoNotFitBesideTheChipsTakeTheirWidth() {
        // Navigating with a warning at 2.0 on a phone on its side: two columns, and the chips give up their width.
        val o = OverlayLayout.place(input(800f, 360f, true, 2f, 3, 1, true, false))
        assertEquals(2, o.cardColumns)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.TRACK_BAR]?.reason)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.ROUTES]?.reason)
        assertTrue(o.isShown(OverlayIds.POSITION))
    }

    @Test
    fun aChipWithNoRoomHidesAndSaysSo() {
        // A portrait window too short for the bar under a tall card: the chips hide, the off-centre button stays.
        val i = input(360f, 420f, false, 2f, 1, 1, true, true).copy(windowWidth = 270f)
        val o = OverlayLayout.place(i)
        assertEquals(emptyList(), o.overlaps())
        assertEquals(OverlayState.HIDDEN, o[OverlayIds.TRACK_BAR]?.state)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.TRACK_BAR]?.reason)
        assertEquals(OverlayState.HIDDEN, o[OverlayIds.ROUTES]?.state, "the Routes chip hides with the bar it sits under")
        assertTrue(o.isShown(OverlayIds.POSITION))
    }

    @Test
    fun searchNarrowsForTheTopRowAndNeverShrinksBelowItsLeast() {
        val o = OverlayLayout.place(input(360f, 640f, false, 2f, 0, 1, false, false))
        val s = assertNotNull(o[OverlayIds.SEARCH])
        assertEquals(OverlayState.COMPACT, s.state)
        assertEquals(OverlayLayout.REASON_NARROWED, s.reason)
        assertTrue(s.rect!!.width >= OverlayLayout.SEARCH_MIN)
        // Too narrow for both on one line: the top row takes a line of its own, Search its full width, nothing hides.
        val small = OverlayLayout.place(input(320f, 568f, false, 2f, 0, 1, false, false))
        val row = assertNotNull(small[OverlayIds.SETTINGS_ROW]?.rect)
        assertTrue(row.top >= small[OverlayIds.SEARCH]!!.rect!!.bottom)
        assertEquals(emptyList(), small.overlaps())
    }

    @Test
    fun theSwitchKeepsItsAnchorWhateverIsUp() = grid { i, o, at -> // T315
        val anchor = OverlayLayout.switchRect(i.windowWidth, i.windowHeight, i.insetLeft, i.insetBottom, i.horizonSwitch!!)
        assertEquals(i.insetLeft + OverlayLayout.SWITCH_EDGE, anchor.left, at)
        assertEquals(i.windowHeight - i.insetBottom - OverlayLayout.SWITCH_EDGE, anchor.bottom, at)
        for (p in listOf(o, OverlayLayout.place(drawnFrom(i)))) {
            val sw = assertNotNull(p[OverlayIds.HORIZON_SWITCH], at)
            assertEquals(OverlayState.SHOWN, sw.state, at)
            assertEquals(anchor, sw.rect, "the same rectangle with every set of cards: $at")
            // The credit line beside it at its right (T326: or above it, choice h); everything else above it (no other element
            // reaches its band at the left).
            val credit = p[OverlayIds.CREDIT]!!.rect!!
            val creditAbove = OverlayLayout.creditAbove(i)
            if (creditAbove) assertTrue(credit.bottom <= anchor.top, "credit above: $credit $at")
            else assertTrue(credit.left >= anchor.right, "credit beside: $credit $at")
            for (e in p.elements) {
                val r = e.rect ?: continue
                if (e.id == OverlayIds.HORIZON_SWITCH || e.id == OverlayIds.CREDIT) continue
                assertTrue(r.bottom <= anchor.top, "${e.id} above the switch: $r $anchor $at")
                if (creditAbove) assertTrue(r.bottom <= credit.top, "${e.id} above the credit line: $r $credit $at")
            }
        }
    }

    /**
     * T326's Done when (choice h as revised): the credit line stands beside the switch where the room there is 240 dp or
     * more, else above it across the window; its room is never under 240 dp in any cell, and its width never under its own.
     */
    @Test
    fun theCreditLineHas240DpOrStandsAboveTheSwitch() {
        var above = 0
        var beside = 0
        grid { i, o, at ->
            val sw = OverlayLayout.switchRect(i)!!
            for (p in listOf(o, OverlayLayout.place(drawnFrom(i)))) {
                val credit = p[OverlayIds.CREDIT]!!.rect!!
                assertTrue(credit.width + 0.01f >= i.credit.width, "the credit line $credit under its width ${i.credit.width} at $at")
                assertEquals(i.credit.height, credit.height, 0.01f, at)
                val room = i.windowWidth - i.insetRight - 6f - credit.left
                assertTrue(room + 0.01f >= OverlayLayout.CREDIT_BESIDE_MIN, "the credit's room $room under 240 dp at $at")
                if (OverlayLayout.creditAbove(i)) assertTrue(credit.bottom <= sw.top, at) else assertTrue(credit.left >= sw.right, at)
            }
            if (OverlayLayout.creditAbove(i)) above++ else beside++
        }
        assertTrue(above > 0 && beside > 0, "above $above beside $beside")
        // The common phone: above at 411 wide (both scales), beside at 914 wide (both scales, the cutout's inset at the left).
        for (scale in listOf(1f, 2f)) {
            val up = input(411f, 914f, false, scale, 0, 1, false, true)
            assertTrue(OverlayLayout.creditAbove(up), "411 wide at $scale")
            val o = OverlayLayout.place(up)
            assertTrue(o[OverlayIds.CREDIT]!!.rect!!.bottom <= o[OverlayIds.HORIZON_SWITCH]!!.rect!!.top)
            assertEquals(emptyList(), o.overlaps())
            val side = input(914f, 411f, true, scale, 0, 1, false, true).copy(insetLeft = 48f)
            assertTrue(!OverlayLayout.creditAbove(side), "914 wide at $scale")
            val s = OverlayLayout.place(side)
            assertTrue(s[OverlayIds.CREDIT]!!.rect!!.left >= s[OverlayIds.HORIZON_SWITCH]!!.rect!!.right)
            assertEquals(emptyList(), s.overlaps())
        }
    }

    @Test
    fun theScaleBarAndTheStripStandAboveTheSwitch() { // T315
        for (scale in listOf(1f, 2f)) for (w in listOf(411f to 914f, 914f to 411f)) {
            val i = input(w.first, w.second, w.first > w.second, scale, 0, 1, false, true)
            for (o in listOf(OverlayLayout.place(i), OverlayLayout.place(drawnFrom(i)))) {
                val sw = o[OverlayIds.HORIZON_SWITCH]!!.rect!!
                val bar = assertNotNull(o[OverlayIds.SCALE_BAR]?.rect, "bar at $scale $w")
                assertTrue(bar.bottom <= sw.top && bar.left == sw.left, "$bar over $sw at $scale $w")
                o[OverlayIds.STRIP]?.rect?.let { assertTrue(it.bottom <= sw.top, "strip $it over $sw at $scale $w") }
                assertEquals(emptyList(), o.overlaps())
            }
        }
    }

    @Test
    fun theInventoryIdsAreNamed() {
        for (id in listOf(OverlayIds.SETTINGS_ROW, OverlayIds.SEARCH, OverlayIds.ONLINE, OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.NAV_CARD, OverlayIds.WARNING_CARD, OverlayIds.PLANNING_CARD, OverlayIds.POSITION, OverlayIds.ORIENTATION, OverlayIds.LOCK, OverlayIds.STRIP, OverlayIds.CREDIT)) {
            assertTrue(id.startsWith("M"), id)
            assertTrue(id in OverlayIds.CONTROLS[id].orEmpty(), id)
            assertNotNull(OverlayIds.NAMES[id], id)
        }
    }

    // ---- T239 (Layout B): the latch, and the placement around cards drawn by their own code ----

    @Test
    fun theLatchHoldsTheShapeUntilTheWindowTheFontOrTheCardsChange() {
        // A window on its side, narrow enough that a wider track bar would undo the side column.
        val base = input(600f, 360f, true, 1f, 0, 1, false, true)
        val first = OverlayLayout.place(base)
        assertTrue(first.sideColumn)
        val wider = base.copy(trackBar = OverlaySize(340f, 36f))
        assertFalse(OverlayLayout.place(wider).sideColumn, "on its own the wider bar takes the side column away")
        // The chips re-measured at a new width within the same window, font scale and cards: the shape holds.
        val held = OverlayLayout.place(wider, first.latch)
        assertTrue(held.sideColumn)
        assertEquals(first.latch, held.latch)
        assertEquals(emptyList(), held.overlaps())
        // A new window, font scale or set of cards decides again.
        assertFalse(OverlayLayout.place(wider.copy(windowHeight = 361f), first.latch).sideColumn)
        assertFalse(OverlayLayout.place(wider.copy(fontScale = 1.5f), first.latch).sideColumn)
        val withCard = wider.copy(warning = OverlayCard(120f, 90f, 60f, 420f))
        assertEquals(setOf(OverlayIds.WARNING_CARD), OverlayLayout.place(withCard, first.latch).latch?.cards)
        assertFalse(OverlayLayout.place(withCard, first.latch).sideColumn)
    }

    /** [i] with its cards drawn where the rule itself would put them (the warning left out: it follows the chips in the app). */
    private fun drawnFrom(i: OverlayInput): OverlayInput {
        val o = OverlayLayout.place(i)
        fun drawn(c: OverlayCard?, id: String) = c?.let { card -> o[id]?.rect?.let { card.copy(drawn = it) } }
        return i.copy(
            navigation = drawn(i.navigation, OverlayIds.NAV_CARD), warning = null, planning = drawn(i.planning, OverlayIds.PLANNING_CARD),
            trip = drawn(i.trip, OverlayIds.TRIP_CARD), update = drawn(i.update, OverlayIds.UPDATE_CARD), cardsDrawn = true,
        )
    }

    @Test
    fun aroundDrawnCardsTheRectanglesNeverIntersect() = grid { i, _, at ->
        val j = drawnFrom(i)
        val o = OverlayLayout.place(j)
        assertEquals(emptyList(), o.overlaps(), "drawn: $at")
        for (e in o.elements) {
            val r = e.rect ?: continue
            assertTrue(r.left >= 0f && r.top >= 0f && r.right <= j.windowWidth + 0.01f && r.bottom <= j.windowHeight + 0.01f, "drawn: $at: ${e.id} $r")
        }
        assertTrue(o.isShown(OverlayIds.CREDIT), at)
        for ((id, c) in listOf(OverlayIds.NAV_CARD to j.navigation, OverlayIds.PLANNING_CARD to j.planning, OverlayIds.TRIP_CARD to j.trip)) {
            val d = c?.drawn ?: continue
            assertEquals(d, o[id]?.rect, "drawn: $at: $id stays where it is drawn")
        }
    }

    @Test
    fun aroundDrawnCardsTheLadderHoldsInEachColumn() = grid { i, _, at ->
        val j = drawnFrom(i)
        val o = OverlayLayout.place(j)
        val lockGone = j.buttons >= 3 && !o.isShown(OverlayIds.LOCK)
        val orientationGone = j.buttons >= 2 && !o.isShown(OverlayIds.ORIENTATION)
        if (orientationGone && j.buttons >= 3 && o.isShown(OverlayIds.POSITION)) assertTrue(lockGone, "drawn: $at: the lock before the orientation button")
        // Where both columns have room, the ladder takes the scale bar only after the other buttons (a column with no room at
        // any rung hides whole, `noRoom`, and the other keeps its own).
        if (o.isShown(OverlayIds.POSITION) && o[OverlayIds.SCALE_BAR]?.reason == OverlayLayout.REASON_ORDER) {
            if (j.buttons >= 2) assertTrue(orientationGone, "drawn: $at: the orientation button before the scale bar")
        }
        if (o.entriesDrawn in 1 until j.strip.size) assertFalse(o.isShown(OverlayIds.SCALE_BAR), "drawn: $at: the scale bar before the entries")
    }

    /** The emulator's upright window at font scale 2.0 with a planning card drawn tall (`GET /layout` on a Pixel 6, dp). */
    private fun uprightPlanning(planningTop: Float) = OverlayInput(
        windowWidth = 411.4f, windowHeight = 914.3f, insetTop = 48.8f, insetBottom = 24f, fontScale = 2f,
        search = OverlaySize(OverlayLayout.SEARCH_WIDTH, 63.2f), topRow = OverlaySize(236.6f, 38.1f), credit = OverlaySize(399.2f, 55.6f),
        online = OverlaySize(200.4f, 32.4f), trackBar = OverlaySize(106.7f, 82.3f), routes = OverlaySize(86.9f, 38.1f),
        scaleBar = OverlaySize(79.6f, 41.9f), strip = List(4) { OverlaySize(59.1f, 66.4f) }, buttons = 1,
        planning = OverlayCard(600f, 140f, 44f, 395.4f, drawn = OverlayRect(8f, planningTop, 403.4f, 822.5f)), cardsDrawn = true,
    )

    @Test
    fun aDrawnCardThatLeavesThePositionColumnNoRoomHidesItAlone() {
        // The position button has no room between the chips and the card (the card's own cap leaves the scale bar's line
        // room on the left, beside the chips): the column hides alone, and the scale bar and the strip stay above the card.
        val o = OverlayLayout.place(uprightPlanning(291f))
        assertEquals(emptyList(), o.overlaps())
        assertEquals(OverlayState.HIDDEN, o[OverlayIds.POSITION]?.state)
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.POSITION]?.reason)
        assertTrue(o.isShown(OverlayIds.SCALE_BAR))
        assertEquals(4, o.entriesDrawn)
        val strip = assertNotNull(o[OverlayIds.STRIP]?.rect)
        val online = assertNotNull(o[OverlayIds.ONLINE]?.rect)
        assertTrue(strip.top >= online.bottom, "the strip under the online column: $strip $online")
        assertTrue(o[OverlayIds.SCALE_BAR]!!.rect!!.bottom <= 291f, "above the card")
        // With the card lower (it follows the chips a frame later), the button has its room again.
        assertTrue(OverlayLayout.place(uprightPlanning(330f)).isShown(OverlayIds.POSITION))
    }

    @Test
    fun theChipsStartUnderADrawnNavigationCard() {
        val nav = OverlayRect(8f, 126f, 403f, 380f)
        val i = uprightPlanning(291f).copy(planning = null, navigation = OverlayCard(270f, 150f, 70f, 395f, drawn = nav))
        val o = OverlayLayout.place(i)
        assertEquals(emptyList(), o.overlaps())
        assertEquals(nav.bottom + 6f, o[OverlayIds.TRACK_BAR]?.rect?.top)
        assertEquals(nav.bottom + 6f, o[OverlayIds.ONLINE]?.rect?.top)
        // On its side the chips' column starts under the card only where the card reaches it.
        val side = input(800f, 360f, true, 1f, 0, 1, false, true).copy(cardsDrawn = true)
        val narrow = OverlayLayout.place(side.copy(navigation = OverlayCard(200f, 150f, 70f, 400f, drawn = OverlayRect(100f, 90f, 500f, 260f))))
        assertTrue(narrow.sideColumn)
        assertTrue(narrow[OverlayIds.TRACK_BAR]!!.rect!!.top < 260f, "beside a card that does not reach the column")
        // T315: the card ends higher than before, since the switch's band at the bottom leaves the column shorter.
        val wide = OverlayLayout.place(side.copy(navigation = OverlayCard(200f, 150f, 70f, 700f, drawn = OverlayRect(50f, 90f, 750f, 230f))))
        assertTrue(wide[OverlayIds.TRACK_BAR]!!.rect!!.top >= 236f, "under a card that reaches it")
        assertEquals(emptyList(), wide.overlaps())
        // T518: a card at the start side down to the map row: the scale bar's line stands beside it, not hidden.
        val start = OverlayLayout.place(side.copy(navigation = OverlayCard(200f, 150f, 70f, 280f, drawn = OverlayRect(8f, 90f, 288f, 300f))))
        val bar = start[OverlayIds.SCALE_BAR]!!.rect!!
        assertTrue(bar.left >= 288f, "beside the card, not under it: $bar")
        assertEquals(emptyList(), start.overlaps())
    }

    @Test
    fun theChipsDoNotYieldToTheWarningItFollowsThem() {
        // The app draws the warning under the chips a frame after they move: one drawn where they go does not hide them.
        val i = uprightPlanning(291f).copy(planning = null, warning = OverlayCard(150f, 110f, 80f, 395f, drawn = OverlayRect(8f, 130f, 403f, 300f)))
        val o = OverlayLayout.place(i)
        assertTrue(o.isShown(OverlayIds.TRACK_BAR))
        assertTrue(o.isShown(OverlayIds.ROUTES))
        // The lower columns keep under it.
        val strip = o[OverlayIds.STRIP]?.rect
        if (strip != null) assertTrue(strip.top >= 306f)
        val bar = o[OverlayIds.SCALE_BAR]?.rect
        if (bar != null) assertTrue(bar.top >= 306f)
    }

    @Test
    fun anOpenPanelTakesWhatTheChipsAndThePositionButtonLeave() {
        val base = uprightPlanning(291f).copy(planning = null)
        val o = OverlayLayout.place(base.copy(trackPanel = 2000f))
        val bar = assertNotNull(o[OverlayIds.TRACK_BAR]?.rect)
        val button = assertNotNull(o[OverlayIds.POSITION]?.rect)
        assertTrue(o.isShown(OverlayIds.ROUTES), "the chip under the bar keeps its place")
        assertTrue(bar.height > 82.3f + 100f, "the panel opens: ${bar.height}")
        assertTrue(o[OverlayIds.ROUTES]!!.rect!!.bottom + 6f <= button.top + 0.01f, "and leaves the button its place")
        assertEquals(emptyList(), o.overlaps())
        assertEquals(82.3f + (bar.height - 82.3f), o.trackRoom, 0.01f)
        // A short panel is drawn whole.
        val short = OverlayLayout.place(base.copy(trackPanel = 120f))
        assertEquals(82.3f + 120f, short[OverlayIds.TRACK_BAR]!!.rect!!.height, 0.01f)
        assertTrue(short.trackRoom > 82.3f + 120f)
    }

    @Test
    fun theStripStaysShortOfTheChipsOrUnderThem() {
        // A narrow upright window with the strip wide enough to reach the chips' edge: it never reaches under a chip.
        for (w in 300..420 step 10) for (scale in listOf(1f, 2f)) {
            val i = input(w.toFloat(), 700f, false, scale, 4, 1, false, true).let { drawnFrom(it) }
            val o = OverlayLayout.place(i)
            val strip = o[OverlayIds.STRIP]?.rect ?: continue
            for (chip in listOf(OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.COMPASS)) {
                val c = o[chip]?.rect ?: continue
                assertFalse(strip.intersects(c), "$w at $scale: the strip $strip reaches $chip $c")
            }
            assertEquals(i.strip.size.coerceAtMost(o.entriesDrawn), o.entriesDrawn)
            assertTrue(o.stripRoom >= strip.width - 0.01f, "the strip's rows wrap at its room")
        }
    }

    @Test
    fun whereNoEntryFitsTheScaleBarStaysAlone() {
        // The emulator on its side at font scale 2.0 with a planning card drawn: the strip's entries are taller than the room
        // above the card, the scale bar is not; the ladder would take the bar first, but its going frees nothing there.
        val i = OverlayInput(
            windowWidth = 914.3f, windowHeight = 411.4f, insetLeft = 48.8f, insetTop = 24f, insetBottom = 24f, fontScale = 2f,
            search = OverlaySize(OverlayLayout.SEARCH_WIDTH, 40.8f), topRow = OverlaySize(236.6f, 38.1f), credit = OverlaySize(849f, 29.7f),
            online = OverlaySize(200.4f, 32.4f), trackBar = OverlaySize(197.7f, 38.1f), routes = OverlaySize(86.9f, 38.1f),
            scaleBar = OverlaySize(79.6f, 41.9f), strip = List(4) { OverlaySize(59.1f, 66.4f) }, buttons = 1,
            planning = OverlayCard(300f, 140f, 44f, 420f, drawn = OverlayRect(247.2f, 170.3f, 667.4f, 345.5f)), cardsDrawn = true,
        )
        val o = OverlayLayout.place(i)
        assertTrue(o.sideColumn)
        assertEquals(emptyList(), o.overlaps())
        assertTrue(o.isShown(OverlayIds.SCALE_BAR))
        assertEquals(OverlayLayout.REASON_NO_ROOM, o[OverlayIds.STRIP]?.reason)
        assertEquals(0, o.entriesDrawn)
        assertTrue(o.isShown(OverlayIds.POSITION), "the card does not reach the chips' column, so the button keeps its corner")
        assertTrue(o[OverlayIds.SCALE_BAR]!!.rect!!.bottom <= 170.3f - 6f + 0.01f)
    }

    // ---- T320: the first-run card, a bottom card the rule places ----

    /** The first-run card as `MapLayout` reads it at the curve's [k]: whole, its least (the fixed part and two lines), its fixed part. */
    private fun firstRun(k: Float) = OverlayCard(600f * k, 136f * k, 100f * k, 460f, keep = 170f * k) // T323: keep, the heading and the whole filled action

    private val topBlock = listOf(OverlayIds.SEARCH, OverlayIds.SETTINGS_ROW, OverlayIds.ONLINE, OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.ACTIVITY, OverlayIds.COMPASS)
    private val lower = listOf(OverlayIds.SCALE_BAR, OverlayIds.STRIP, OverlayIds.POSITION, OverlayIds.ORIENTATION, OverlayIds.LOCK)

    /** [o] with the first-run card up in [i] holds T320's rule against [plain], the same input without the card. */
    private fun firstRunHolds(i: OverlayInput, o: OverlayPlacement, plain: OverlayPlacement, at: String) {
        assertEquals(emptyList(), o.overlaps(), at)
        assertEquals(plain[OverlayIds.HORIZON_SWITCH]?.rect, o[OverlayIds.HORIZON_SWITCH]?.rect, "the switch's rectangle unchanged at $at")
        for (e in o.elements) if (e.rect == null) assertNotNull(e.reason, "${e.id} hidden without a reason at $at")
        val e = assertNotNull(o[OverlayIds.FIRST_RUN_CARD], "the card is placed or hidden at $at")
        val card = e.rect ?: return
        assertTrue(card.width <= OverlayLayout.FIRST_RUN_WIDTH + 0.01f, "$card at $at")
        val sw = o[OverlayIds.HORIZON_SWITCH]!!.rect!!
        assertTrue(card.bottom <= sw.top, "the card $card above the switch $sw at $at")
        // Under the whole top block across its span.
        for (id in topBlock) o[id]?.rect?.let { r ->
            if (r.left < card.right && r.right > card.left) assertTrue(r.bottom <= card.top, "$id $r over the card $card at $at")
        }
        // The lower controls stand above it.
        for (id in lower) o[id]?.rect?.let { r -> if (r.left < card.right && r.right > card.left) assertTrue(r.bottom <= card.top, "$id $r under the card $card at $at") }
        // The yield order: the fits and the ladder take no more than with the card at its least (its body scrolls first).
        val c = i.firstRun!!
        val atLeast = OverlayLayout.place(i.copy(firstRun = c.copy(natural = c.keep)))
        fun shown(p: OverlayPlacement) = (topBlock + lower).count { p.isShown(it) } + p.entriesDrawn
        assertTrue(shown(o) >= shown(atLeast), "the ladder walked with the card at ${card.height} over its keep ${c.keep} at $at")
        // Whole, or scrolling and saying so (narrower than it was measured at, it is taller: the rule keeps its area).
        if (e.state == OverlayState.SHOWN) assertTrue(card.height + 0.01f >= c.natural, "$card shown whole under its height ${c.natural} at $at")
        else assertNotNull(e.reason, at)
    }

    @Test
    fun theFirstRunCardTakesItsPlaceAmongTheControls() {
        for (p in phones + Phone(411f, 914f)) for (landscape in listOf(false, true)) for (scale in listOf(1f, 1.5f, 2f)) {
            for (buttons in 1..3) for (off in listOf(false, true)) for (online in listOf(false, true)) for (update in listOf(false, true)) {
                val w = if (landscape) p.h else p.w
                val h = if (landscape) p.w else p.h
                val base = input(w, h, landscape, scale, if (update) 16 else 0, buttons, off, online)
                val i = base.copy(firstRun = firstRun(curve(scale)))
                val at = "${w}x$h scale $scale buttons $buttons off $off online $online update $update"
                // As the app places it (the other cards drawn), and by the pure rule.
                val drawn = drawnFrom(base)
                firstRunHolds(drawn.copy(firstRun = i.firstRun), OverlayLayout.place(drawn.copy(firstRun = i.firstRun)), OverlayLayout.place(drawn), "drawn: $at")
                val pure = OverlayLayout.place(i)
                assertEquals(emptyList(), pure.overlaps(), "pure: $at")
                assertEquals(OverlayLayout.place(base)[OverlayIds.HORIZON_SWITCH]?.rect, pure[OverlayIds.HORIZON_SWITCH]?.rect, "pure: $at")
            }
        }
    }

    /** T320's Done when: 411 x 914 and 914 x 411 at 1.0 and 2.0, no map (the readout's elevation alone), nothing else up. */
    @Test
    fun theFirstRunCardOnACommonPhone() {
        for (landscape in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            val k = curve(scale)
            val base = input(if (landscape) 914f else 411f, if (landscape) 411f else 914f, landscape, scale, 0, 1, false, true).copy(cardsDrawn = true)
            val i = base.copy(firstRun = firstRun(k))
            val o = OverlayLayout.place(i)
            val at = "landscape $landscape scale $scale"
            firstRunHolds(i, o, OverlayLayout.place(base), at)
            val card = assertNotNull(o[OverlayIds.FIRST_RUN_CARD]?.rect, at)
            // Its least where the room holds it (upright); on its side at 2.0 it takes all the room under the top block and
            // the ladder has taken the scale bar's line (its whole content then scrolls in the app, `FirstRunCard.kt`).
            // T323: the card keeps its heading and whole filled action (keep) wherever the room holds it, the ladder hiding
            // what it must (the readout strip first); below that only when the room itself is less.
            if (landscape && scale == 1f) {
                assertTrue(card.height + 0.01f >= i.firstRun!!.keep, "the card $card under its keep at $at")
                assertTrue(!o.isShown(OverlayIds.STRIP), "the readout yields at $at")
                assertNotNull(o[OverlayIds.STRIP]?.reason, at)
            }
            if (card.height < i.firstRun!!.keep - 0.01f) {
                assertTrue(landscape && scale == 2f, "the card under its keep at $at: $card")
                assertTrue(!o.isShown(OverlayIds.STRIP) && !o.isShown(OverlayIds.SCALE_BAR), "the ladder walked to its end at $at")
            }
            // The chips stay: the card stands under them upright, beside their column on its side.
            for (id in listOf(OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.ACTIVITY)) assertTrue(o.isShown(id), "$id at $at")
            if (landscape) {
                val chipsLeft = listOf(OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.ACTIVITY).minOf { o[it]!!.rect!!.left }
                assertTrue(card.right <= chipsLeft, "the card $card beside the chips' column at $chipsLeft at $at")
                assertEquals(OverlayLayout.FIRST_RUN_WIDTH, card.width, 0.01f, at)
            }
            // At 1.0 upright the scale bar, the readout and the position button stand above the card.
            if (!landscape && scale == 1f) {
                for (id in listOf(OverlayIds.SCALE_BAR, OverlayIds.STRIP, OverlayIds.POSITION)) assertTrue(o.isShown(id), "$id at $at")
            }
        }
    }

    @Test
    fun aFirstRunCardWithNoRoomHidesAndSaysSo() {
        val base = input(360f, 300f, true, 2f, 0, 1, false, true).copy(cardsDrawn = true, firstRun = firstRun(1.75f))
        val o = OverlayLayout.place(base.copy(warning = OverlayCard(400f, 300f, 200f, 360f, drawn = OverlayRect(8f, 60f, 352f, 280f))))
        val e = assertNotNull(o[OverlayIds.FIRST_RUN_CARD])
        if (e.rect == null) assertEquals(OverlayLayout.REASON_NO_ROOM, e.reason)
        assertTrue(OverlayLayout.cardIds(base).contains(OverlayIds.FIRST_RUN_CARD))
    }

    // T381
    /**
     * The track bar's row at chip scale [chip] with the bar unfolded while recording (Hide, Waypoint, Tracks, the help icon's
     * 48 dp target, Pause, as the emulator measured them at 2.0), the recording panel [below] wide under it, in a column
     * [full] wide.
     */
    private fun unfoldedRow(chip: Float, below: Float, full: Float) = OverlayBarRow(
        listOf(OverlaySize(62f * chip, 29.3f * chip), OverlaySize(81.5f * chip, 29.3f * chip), OverlaySize(65.4f * chip, 29.3f * chip), OverlaySize(48f, 48f), OverlaySize(60.8f * chip, 29.3f * chip)),
        6f, below, full,
    )

    /** A length the app logged, given in px at the emulator's 2.625 px per dp. */
    private fun px(v: Int) = v / 2.625f

    /** The rule's input the app logged in the finding's scene (font 2.0, the bar unfolded, the turn-back card up, a server set). */
    private val t381Scene = OverlayInput(
        windowWidth = 411.42856f, windowHeight = 914.2857f, insetTop = 48.761906f, insetBottom = 24f, fontScale = 2f,
        search = OverlaySize(220f, 63.238094f), topRow = OverlaySize(236.57143f, px(100)), credit = OverlaySize(399.2381f, 55.61905f),
        online = OverlaySize(208f, 76.57143f), trackBar = OverlaySize(339.0476f, 92.190475f), routes = OverlaySize(86.85714f, px(100)),
        activity = OverlaySize(86.09524f, px(100)), scaleBar = OverlaySize(179.04762f, 41.904762f),
        strip = listOf(OverlaySize(80.7619f, 137.90475f), OverlaySize(80.7619f, 161.14285f), OverlaySize(80.7619f, 131.80952f)),
        horizonSwitch = OverlaySize(335.61905f, 48f), stripCore = 2, buttons = 1, offCentre = true,
        navigation = OverlayCard(199.57143f, 199.57143f, 136.57143f, 395.42856f, drawn = OverlayRect(8f, 126.09524f, 403.42856f, 259.0476f)),
        trackPanel = 179.80952f, panels = OverlayRect(8f, 641.1428f, 403.42856f, 766.4762f), cardsDrawn = true,
    )
    private val t381Row = unfoldedRow(1.3f, 297.14285f, 395.42856f)

    /**
     * The exchange as the app ran it: each round the bar's column is measured at the row's width from the round before
     * ([widthOf] that round's placement), its panel within the height the rule left it ([trackPanelNatural] at most), and the
     * rule ([rule]) places it; the placements of every round, until one repeats the round before or [rounds] are spent.
     */
    private fun exchange(
        i: OverlayInput, row: OverlayBarRow, trackPanelNatural: Float, rounds: Int,
        rule: (OverlayInput, OverlayLatch?) -> OverlayPlacement, widthOf: (OverlayPlacement) -> Float,
    ): List<OverlayPlacement> {
        val out = ArrayList<OverlayPlacement>()
        var w = row.full
        var room = Float.MAX_VALUE
        var latch: OverlayLatch? = null
        repeat(rounds) {
            val bar = OverlayLayout.barAt(row, w)
            val panel = minOf(trackPanelNatural, (room - bar.height).coerceAtLeast(0f))
            val p = rule(i.copy(trackBar = bar, trackPanel = panel), latch)
            latch = p.latch
            w = widthOf(p)
            room = if (p.trackRoom > 0f) p.trackRoom else Float.MAX_VALUE
            if (out.isNotEmpty() && out.last() == p) return out + p
            out += p
        }
        return out
    }

    @Test
    fun theBarsRowReadTheOnlineColumnsDrawnEdgeAndWentRound() {
        // Before T381: the row narrowed at the online column's drawn right edge (TrackControls' FlowRow, T91); shown, it
        // narrowed the row, the taller row left the column no room, hidden it widened the row, and so on.
        val old = { p: OverlayPlacement ->
            p[OverlayIds.ONLINE]?.rect?.let { r -> maxOf(OverlayLayout.ROW_CAP_MIN, t381Scene.windowWidth - r.right - 16f) } ?: t381Row.full
        }
        val rounds = exchange(t381Scene, t381Row, t381Scene.trackPanel, 12, { i, l -> OverlayLayout.place(i, l) }, old)
        assertEquals(12, rounds.size, "the old exchange never repeats a round")
        val shown = rounds.map { it[OverlayIds.ONLINE]?.rect != null }
        assertTrue(shown.contains(true) && shown.contains(false), "the online column flips: $shown")
    }

    @Test
    fun theBarsRowSettlesInTheLoggedScene() {
        val rounds = exchange(t381Scene, t381Row, t381Scene.trackPanel, 6, { i, l -> OverlayLayout.placeWithRow(i, t381Row, l) }, { it.barRowWidth })
        assertTrue(rounds.size <= 4, "at rest in ${rounds.size} rounds")
        val p = rounds.last()
        assertEquals(t381Row.full, p.barRowWidth, "the row across: the narrowed row leaves the online column no room")
        assertNotNull(p[OverlayIds.ONLINE]?.rect, "the online column shown")
        val bar = assertNotNull(p[OverlayIds.TRACK_BAR]?.rect)
        assertTrue(bar.top >= p[OverlayIds.ONLINE]!!.rect!!.bottom, "the bar under the online column")
        assertEquals(emptyList(), p.overlaps())
        // The same placement whatever width the row was last drawn at.
        for (w in listOf(160f, 179f, 250f, t381Row.full)) {
            val again = OverlayLayout.placeWithRow(t381Scene.copy(trackBar = OverlayLayout.barAt(t381Row, w)), t381Row, p.latch)
            assertEquals(p.copy(latch = null), again.copy(latch = null), "drawn at $w")
        }
    }

    @Test
    fun theRowNarrowsBesideTheOnlineColumnWhileItIsShown() { // T91's wrap, kept
        val i = drawnFrom(input(411f, 915f, false, 1f, 0, 1, false, true))
        val row = unfoldedRow(1f, 0f, 395f)
        val p = OverlayLayout.placeWithRow(i, row)
        assertEquals(OverlayLayout.rowCap(i, i.online!!, row), p.barRowWidth)
        val online = assertNotNull(p[OverlayIds.ONLINE]?.rect)
        val bar = assertNotNull(p[OverlayIds.TRACK_BAR]?.rect)
        assertTrue(bar.left >= online.right, "the row beside the column: $online $bar")
        // With no online column the row takes the column's width.
        assertEquals(row.full, OverlayLayout.placeWithRow(i.copy(online = null), row).barRowWidth)
        assertEquals(listOf(0..2, 3..4), OverlayLayout.flowLines(listOf(60f, 60f, 60f, 48f, 50f), 200f, 6f))
    }

    @Test
    fun theRuleWithTheBarsRowComesToRestAtEveryScaleSideAndCard() {
        var scenes = 0
        for (p in phones) for (landscape in listOf(false, true)) for (scale in listOf(1f, 1.25f, 1.5f, 1.75f, 2f)) for (cards in listOf(0, 1, 2, 4, 8, 16)) {
            for (online in listOf(false, true)) {
                val w = if (landscape) p.h else p.w
                val h = if (landscape) p.w else p.h
                val base = input(w, h, landscape, scale, cards, 1, true, online)
                val k = curve(scale)
                val row = unfoldedRow(minOf(k, 1.3f), minOf(170f * k, w - 16f), w - 16f)
                // The warning card as the app draws it: under the chips where the rule rests them without it, at its least.
                val i = drawnFrom(base).let { d ->
                    val c = base.warning ?: return@let d
                    val q = exchange(d, row, 120f * k, 8, { x, l -> OverlayLayout.placeWithRow(x, row, l) }, { it.barRowWidth }).last()
                    val top = listOf(OverlayIds.ONLINE, OverlayIds.TRACK_BAR, OverlayIds.ROUTES, OverlayIds.ACTIVITY).mapNotNull { q[it]?.rect?.bottom }.maxOrNull() ?: 100f
                    // (A card drawn by its own code past the frame is the app's own matter, not the rule's: left out here.)
                    if (top + 6f + c.least > h * 0.6f) d else d.copy(warning = c.copy(drawn = OverlayRect(8f, top + 6f, minOf(w - 8f, 428f), top + 6f + c.least)))
                }
                val at = "${w}x$h scale $scale cards $cards online $online"
                val rounds = exchange(i, row, 120f * k, 8, { x, l -> OverlayLayout.placeWithRow(x, row, l) }, { it.barRowWidth })
                assertTrue(rounds.size <= 4 && (rounds.size == 1 || rounds.last() == rounds[rounds.size - 2]), "at rest in ${rounds.size} rounds at $at")
                assertEquals(emptyList(), rounds.last().overlaps(), at)
                scenes++
            }
        }
        assertTrue(scenes > 700, "$scenes scenes")
    }
    @Test
    fun theActivityPickerIsABoxTheChipsAndTheCompassYieldTo() {
        for (scale in listOf(1f, 2f)) for (landscape in listOf(false, true)) {
            val k = curve(scale)
            val base = drawnFrom(input(if (landscape) 915f else 412f, if (landscape) 412f else 915f, landscape, scale, 0, 1, false, true))
                .copy(compass = OverlaySize(48f, 48f))
            val panel = 260f * k
            val box = OverlayLayout.place(base.copy(trackPanel = panel, trackPanelBox = true))
            val at = "scale $scale landscape $landscape"
            assertEquals(emptyList(), box.overlaps(), at)
            val bar = assertNotNull(box[OverlayIds.TRACK_BAR]?.rect, at)
            val row = base.trackBar!!.height
            // The picker gets its whole height, or every chip and the compass under it yielded first.
            val whole = bar.height + 0.01f >= row + panel
            val yielded = listOf(OverlayIds.ACTIVITY, OverlayIds.COMPASS, OverlayIds.ROUTES).all { box[it]?.rect == null }
            assertTrue(whole || yielded, "the picker cut with a chip under it at $at: $bar")
            for (id in listOf(OverlayIds.ROUTES, OverlayIds.ACTIVITY, OverlayIds.COMPASS)) box[id]?.rect?.let { r -> assertTrue(r.top >= bar.bottom, "$id under the picker at $at") }
            // A recording's panel is no box: the Routes chip keeps its place under the bar whatever the panel leaves.
            if (OverlayLayout.place(base.copy(trackPanel = 0f))[OverlayIds.ROUTES]?.rect != null) {
                assertNotNull(OverlayLayout.place(base.copy(trackPanel = panel))[OverlayIds.ROUTES]?.rect, at)
            }
        }
    }
    // end T381
}
