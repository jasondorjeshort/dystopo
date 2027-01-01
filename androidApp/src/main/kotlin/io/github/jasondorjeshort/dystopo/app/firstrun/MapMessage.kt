package io.github.jasondorjeshort.dystopo.app.firstrun

import io.github.jasondorjeshort.dystopo.app.areas.Areas
import io.github.jasondorjeshort.dystopo.app.areas.AutoResume
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_INTERRUPTED
import io.github.jasondorjeshort.dystopo.app.areas.RESUME_PAUSED
import io.github.jasondorjeshort.dystopo.app.areas.isWhole
import io.github.jasondorjeshort.dystopo.packs.PackBounds

/**
 * T332 (the idea of 2026-11-20, a phone with its surroundings downloaded told it had no map): what the map says about the
 * maps on the phone, from one pure rule ([MapMessage.choose]). The phone **holds a map** when a region (a pack) is open or
 * a downloaded area of tiles is on the phone ([heldArea]); the first-run card and the no-map text are for a phone that
 * holds none, once the packs and the areas have been read. A phone that holds one, with the view wholly outside every
 * region and area and no online source drawing the view, reads [OUTSIDE_TEXT] with [OUTSIDE_ACTION]; an online source
 * draws the view, so it says nothing then.
 */
enum class MapMessage(val code: String, val firstRun: Boolean, val hidesControls: Boolean) {
    /** The packs or the areas are still being read: no card and no text yet. */
    OPENING("opening", firstRun = false, hidesControls = false),
    /** Nothing held and nothing online: the first-run card, after "Not now" the no-map text; Recentre, the scale bar and the switch hide. */
    NOTHING_HELD("nothingHeld", firstRun = true, hidesControls = true),
    /** Nothing held, an online source draws: the first-run card (it offers to save a map); no text after "Not now". */
    NOTHING_HELD_ONLINE("nothingHeldOnline", firstRun = true, hidesControls = false),
    /**
     * T590b: a part of the map that the card itself downloads is held and nothing whole ([firstUnfinished]): the card stays, or is back, and the
     * controls stay, since a part draws. After "Not now" the phone is one that holds a map, as T332 has it.
     */
    FIRST_UNFINISHED("firstUnfinished", firstRun = true, hidesControls = false),
    /** A map held, the view outside every one, nothing online: [OUTSIDE_TEXT] and the way to Offline maps. */
    OUTSIDE("outside", firstRun = false, hidesControls = false),
    /** Nothing to say. */
    NONE("none", firstRun = false, hidesControls = false);

    companion object {
        /**
         * Pure, tested. [opened]: the packs and the area records have been read. [regions] and [areas]: the boxes of the
         * open regions and of the downloaded areas. [view]: the visible box (null while the map is not up). [online]: an
         * online source (a server, or the phone's own reading of the public sources) draws the view. [firstUnfinished]: of the function of
         * that name, false after "Not now".
         */
        fun choose(opened: Boolean, regions: List<PackBounds>, areas: List<PackBounds>, view: PackBounds?, online: Boolean, firstUnfinished: Boolean = false): MapMessage = when {
            !opened -> OPENING
            regions.isEmpty() && areas.isEmpty() -> if (online) NOTHING_HELD_ONLINE else NOTHING_HELD
            firstUnfinished && regions.isEmpty() -> FIRST_UNFINISHED
            online || view == null -> NONE
            covers(regions + areas, view) -> NONE
            else -> OUTSIDE
        }

        /** Pure, tested: [view] shares any part with one of [boxes], edges included (a view straddling an edge is inside). */
        fun covers(boxes: List<PackBounds>, view: PackBounds): Boolean {
            // A view across the antimeridian comes as minLon > maxLon: its two halves.
            val halves = if (view.minLon <= view.maxLon) listOf(view) else listOf(
                PackBounds(view.minLon, view.minLat, 180.0, view.maxLat), PackBounds(-180.0, view.minLat, view.maxLon, view.maxLat),
            )
            return boxes.any { b -> halves.any { v -> v.minLon <= b.maxLon && v.maxLon >= b.minLon && v.minLat <= b.maxLat && v.maxLat >= b.minLat } }
        }

        /**
         * T418 (the owner, 2026-12-01, "Chip if drawn, line if blank"): nothing draws at the view but the bundled world
         * overview, by the lookup's answer the status chip reads ([source], `OnlineView.source`): `world` or `none`, and
         * `wider`. Only then does [OUTSIDE] show its line; where tiles viewed earlier, an area or the network draw, the chip
         * alone says where the map comes from. `wider` counts as blank: under [OUTSIDE] it means no map tile (roads, water,
         * names) serves the view, only terrain cut from a coarser elevation tile, which on the emulator at Aconcagua z10 drew
         * nothing to the eye (every phone that has shown the world at a low zoom holds such a tile almost anywhere, so
         * without it the line would hardly ever show). Pure, tested.
         */
        fun blank(source: String): Boolean = source in BLANK

        /** T418: [blank]'s source words. */
        private val BLANK = setOf(
            io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.WORLD, io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.NONE,
            io.github.jasondorjeshort.dystopo.app.online.OnlineTiles.WIDER,
        )

        /**
         * T637: a downloaded area counts once something of it is on the phone ([Areas.holds]), also while it goes on, waits or was cancelled. Not one whose
         * [first] download is at work, nor one that an older app left as failed: the card speaks of them. An area that became a pack is a region. Pure, tested.
         */
        fun heldArea(r: Areas.Record, first: Boolean = Areas.firstUnderWay(r)): Boolean = r.pack == null && !first && r.state !in FAILED && Areas.holds(r)

        /** T637: what an older app wrote of a download that failed or was refused; today's stay "partial". */
        private val FAILED = setOf("failed", "refused")

        /**
         * T590b (the owner, 2026-12-30): no area of [records] is whole, and one that the card started ([own], read only when it matters) downloads or
         * stopped with an error, tapped again or not ([unfinishedInPart]). Tiles from merely looking at the map count as saved, so without this the card left at nearly
         * every failure, and nothing on the map said so. An area cancelled, or cut short by the app's end or the background, is not meant. Pure, tested.
         */
        internal fun firstUnfinished(records: List<Areas.Record>, tapped: (String) -> Boolean, own: () -> Set<String>): Boolean {
            if (records.any { it.isWhole || it.raise != null }) return false // while detail is added the old one is whole
            val open = records.filter { open(it, tapped) }
            return open.isNotEmpty() && own().let { ids -> open.any { it.id in ids } }
        }

        /** T637: [r] is to be a map still: it waits, downloads or [unfinishedInPart]. The card, where it is the card's own, stays for it and speaks of it. Pure, tested. */
        internal fun open(r: Areas.Record, tapped: (String) -> Boolean): Boolean =
            !r.cancelled && (r.state == "pending" || r.state == "downloading" || unfinishedInPart(r, tapped))

        /** T590b: [r] failed with a part saved, or that was tapped again and its download has not begun ([tapped]: of its id; the tap clears the error). Pure, tested. */
        internal fun unfinishedInPart(r: Areas.Record, tapped: (String) -> Boolean): Boolean =
            failedInPart(r) || r.state == "partial" && !r.cancelled && r.error == null && tapped(r.id)

        /** T590b: [r] has a part of its tiles and stopped with an error; its limit of tiles for one tap is none. Pure, tested. */
        internal fun failedInPart(r: Areas.Record): Boolean =
            r.state == "partial" && !r.cancelled && r.error != null && r.error != RESUME_INTERRUPTED && r.error != RESUME_PAUSED && r.autoResume?.stopped != AutoResume.STOP_CAP
    }
}

/**
 * T332 (ADR 0031: listed for the owner): the map's line when the phone holds maps and none covers the view. T418 (the
 * owner's words, 2026-12-01): "No offline map here · Offline maps", a small notice ([MapHint]); before, the centred
 * "No offline map covers this view" with "Go to my offline maps".
 */
internal const val OUTSIDE_TEXT = "No offline map here"

/** T332: its action, opening Offline maps (T418: the link "Offline maps"). */
internal const val OUTSIDE_ACTION = "Offline maps"
