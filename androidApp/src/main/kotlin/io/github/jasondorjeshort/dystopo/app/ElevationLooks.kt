package io.github.jasondorjeshort.dystopo.app

import io.github.jasondorjeshort.dystopo.packs.PackBounds
import io.github.jasondorjeshort.dystopo.tiles.ContourTileOptions
import io.github.jasondorjeshort.dystopo.tiles.ContourTiles
import io.github.jasondorjeshort.dystopo.tiles.DemPyramid
import io.github.jasondorjeshort.dystopo.tiles.ShadeTiles
import io.github.jasondorjeshort.dystopo.tiles.SunShadeOptions
import java.util.zip.CRC32

/**
 * T568: the looks at the elevation under the tiles made on the phone ([PickedElevation]), each over what its kind reads. A look
 * reads no tile and costs some tens of index lookups, so it is counted ([timing], `GET /holdings` `picks.looks`) and a cliff tile's,
 * which every pan over cliffs asks for, is kept while nothing the areas and maps hold changed ([cliffNow]).
 *
 * [low] is the shallowest zoom elevation is held at or asked for, [find] and [size] the door's ([HeldTiles.find], `HeldReader.size`), [box]
 * the box that cuts a map's clipped tile (null: read it whole), [generation] [HeldPicks.generation], [areas] whether an area is on the phone,
 * [whole] whether a map's clipped tile is whole all the same (T602, `Pack.wholeElevation`): then no box cuts it.
 */
class ElevationLooks(
    private val low: () -> Int,
    private val find: (z: Int, x: Int, y: Int) -> HeldTile?,
    private val size: (HeldTile) -> Long?,
    private val box: (HeldTile) -> PackBounds?,
    private val generation: () -> Long,
    private val areas: () -> Boolean,
    private val whole: (HeldTile) -> Boolean = { false },
    private val contourOptions: (z: Int, x: Int, y: Int) -> ContourTileOptions,
) {
    val timing = Timing(keepRecent = 40)

    /** Looks made. */
    @Volatile var count = 0L
        private set

    /**
     * A held elevation tile's name for what is made from it: a map's by its archive, any other by its copy and stored size (the index has
     * it: nothing is read). It relies on a tile stored anew under its copy's name having another size: one of equal size serves what was
     * made from the old. T572a's block store has a checksum of each tile, which then takes the size's place here.
     */
    fun storedName(h: HeldTile): String = if (h.ofMap) h.copy.substringAfterLast('@') else storedName(h.copy, size(h) ?: 0L)

    fun of(windows: List<PickedElevation.Window>, options: ContourTileOptions? = null): PickedElevation {
        val started = System.nanoTime()
        val gen = generation() // before the look: what comes during it asks for another
        val e = PickedElevation.of(windows, low(), ::storedName, box, gen, whole, options, find)
        val ns = System.nanoTime() - started
        synchronized(timing) { count++ }
        timing.add(ns / 1e6, mapOf("us" to ns / 1000, "named" to e.any))
        return e
    }

    /** The elevation contour tile z/x/y reads, with the options it is read by ([PickedElevation.options]). */
    fun contour(z: Int, x: Int, y: Int): PickedElevation {
        val o = contourOptions(z, x, y)
        val w = ContourTiles.plan(z, x, y, o).readWindow
        return of(listOf(PickedElevation.Window(w.sampleZoom, w.windowX, w.windowY, w.windowSize, halo = w.halo)), o)
    }

    private fun shadeWindow(z: Int, x: Int, y: Int) = ShadeTiles.plan(z, x, y, HeldTiles.MAX_DEM).let { PickedElevation.Window(it.sampleZoom, it.windowX, it.windowY, it.windowSize, halo = it.halo) }

    /** The elevation shade tile z/x/y reads. */
    fun shade(z: Int, x: Int, y: Int): PickedElevation = of(listOf(shadeWindow(z, x, y)))

    /** The elevation the sun-and-shade tile z/x/y of [o] reads: its own and the ground toward the sun, for each depth it may be drawn for. [online]: its own zoom may be fetched. */
    fun sun(z: Int, x: Int, y: Int, o: SunShadeOptions, online: Boolean): PickedElevation {
        val own = shadeWindow(z, x, y)
        val here = of(listOf(own))
        val top = minOf(z, HeldTiles.MAX_DEM)
        val depths = (top downTo low()).filter { k -> k == top && online || here.at(k, x shr (z - k), y shr (z - k)) != null }.take(SUN_DEPTHS)
        if (depths.isEmpty()) return here
        return of(listOf(own) + depths.flatMap { d -> ShadeTiles.sunPlan(z, x, y, d, o).windows.map { (w, _) -> PickedElevation.Window(w.zoom, w.x0, w.y0, w.width, w.height) } })
    }

    /** The elevation the cliff sides of vector tile z/x/y are decided from, looked at now. */
    fun cliff(z: Int, x: Int, y: Int): PickedElevation {
        val size = 2 * 256
        val m = CliffTiles.MARGIN_PX
        return of(listOf(PickedElevation.Window(z + 1, x * size - m, y * size - m, size + 2 * m, halo = m)))
    }

    /** A kept look; [reused]: an earlier ask had it, so a browsed tile may have landed since. */
    private class Kept(val e: PickedElevation) {
        @Volatile var reused = false
    }

    private val cliffs = object : LinkedHashMap<Triple<Int, Int, Int>, Kept>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<Int, Int, Int>, Kept>?) = size > KEEP
    }

    /**
     * [cliff] as last looked at, while [generation] stands: no look at all for a tile asked for again. A browsed tile that landed moves
     * no generation, and the ticks are not turned for it either. With no area on the phone the maps decide the sides, and there is no look.
     */
    fun cliffNow(z: Int, x: Int, y: Int): PickedElevation {
        val gen = generation()
        if (!areas()) return PickedElevation.none(gen)
        keptCliff(z, x, y, gen)?.let { return it.e.also { _ -> it.reused = true } }
        return lookAtCliff(z, x, y)
    }

    /**
     * [cliffNow] for a tile about to be turned: the kept look only if it was made for this very ask. An older one may lack a browsed
     * tile that landed since: what is turned by it is kept nowhere ([PickedTile.keepAs]), and would be turned again on every ask.
     */
    fun cliffToTurn(z: Int, x: Int, y: Int): PickedElevation {
        val gen = generation()
        if (!areas()) return PickedElevation.none(gen)
        return keptCliff(z, x, y, gen)?.takeIf { !it.reused }?.e ?: lookAtCliff(z, x, y)
    }

    /** Kept cliff looks; each may hold the bytes of the elevation tiles it was read by. */
    val kept: Int get() = synchronized(cliffs) { cliffs.size }

    /** Drops them. */
    fun trimMemory() = synchronized(cliffs) { cliffs.clear() }

    private fun keptCliff(z: Int, x: Int, y: Int, gen: Long): Kept? = synchronized(cliffs) { cliffs[Triple(z, x, y)] }?.takeIf { it.e.generation == gen }
    private fun lookAtCliff(z: Int, x: Int, y: Int): PickedElevation = cliff(z, x, y).also { synchronized(cliffs) { keep(Triple(z, x, y), it) } }

    /** Looks of an older generation are used by nobody any more. */
    private fun keep(t: Triple<Int, Int, Int>, e: PickedElevation) {
        if (e.generation != keptAt) cliffs.clear()
        keptAt = e.generation
        cliffs[t] = Kept(e)
    }
    private var keptAt = 0L

    companion object {
        /** A tile's name by its copy's and its stored size ([storedName]). */
        fun storedName(copy: String, size: Long) = "$copy~$size"

        /** The depths whose windows toward the sun are looked at: the tile's own and the two next to it. */
        const val SUN_DEPTHS = 3

        /** Cliff looks kept: more than the tiles of a few views. */
        private const val KEEP = 400
    }
}

/**
 * T568: the elevation that decides the cliff sides of a vector tile ([CliffTiles.Ground]): the pick's over an area's ground and for an
 * area's own tile, else the maps' as before ([maps]: their cache directory and pyramid; null outside them). [size] is a vector tile's stored size.
 */
class CliffGrounds(
    private val looks: ElevationLooks, private val decoded: DecodedTiles, private val low: () -> Int,
    private val size: (HeldTile) -> Long?, private val maps: (copy: String, z: Int, x: Int, y: Int) -> Pair<String, () -> DemPyramid>?,
) {
    /** For vector tile z/x/y of [c], being answered as [asked] (null: outside [TileAnswers]), which is told the look; [turning] as [CliffTiles.orient] asks. */
    fun of(c: HeldTile, z: Int, x: Int, y: Int, asked: TileAnswers.Asked?, turning: Boolean): CliffTiles.Ground {
        val e = if (turning) looks.cliffToTurn(z, x, y) else asked?.cliffs ?: looks.cliffNow(z, x, y)
        asked?.cliffs = e
        return of(c, z, x, y, e)
    }

    /** For vector tile z/x/y of [c] over [e], as it was looked at for this tile. */
    fun of(c: HeldTile, z: Int, x: Int, y: Int, e: PickedElevation): CliffTiles.Ground {
        if (!e.areas && c.ofMap) {
            val (dir, pyramid) = maps(c.copy, z, x, y) ?: return CliffTiles.Ground.none(e.generation)
            val key = ContourCache.key(dir, z, x, y)
            return CliffTiles.Ground(dir, e.generation, key, pyramid) { cache, b -> cache?.put(key, b); true }
        }
        if (!e.any) return CliffTiles.Ground.none(e.generation)
        val p = PickedTile(e, false, low(), decoded, looks::storedName, { looks.cliff(z, x, y) }, { false }, { true })
        val from = if (c.ofMap) c.copy.substringAfterLast('@') else ElevationLooks.storedName(c.copy, size(c) ?: 0L)
        val name = "%08x".format(CRC32().apply { update(from.toByteArray()) }.value) + p.name
        val key = ContourCache.key(ContourCache.cliffDir(ContourCache.PICK, ContourCache.PICK), z, x, y)
        return CliffTiles.Ground(name, e.generation, ContourCache.pickedKey(key, name), { p.surface().pyramid }) { cache, b ->
            (p.keepAs(mayReadNothing = true) != null).also { sure -> if (sure && cache != null) ContourCache.putPicked(cache, key, name, b) }
        }
    }
}
