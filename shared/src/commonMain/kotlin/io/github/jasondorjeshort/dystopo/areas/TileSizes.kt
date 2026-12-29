package io.github.jasondorjeshort.dystopo.areas

/**
 * T619: how large the tiles still to come of an area will be: as large as its own of that layer that are on the phone already, against
 * [AreaManifest.estimate], once there are [enough] of them; before that, as the estimate says. One rule for what Edit shape says, for the
 * row's size and for the budget, so that they agree.
 *
 * One ratio for a layer, over all its zooms. Circles were widened to twice their size (2026-12-29). The elevation that came was
 * 0 to 3 % less than the ratio said on steep ground (Mount Rainier, 16 circles) and 4 % more on a plain (the North Slope), where the estimate,
 * taken from steep ground, is 2.4 times too high. One ratio for each zoom, or the nearest blocks' own, did no better.
 *
 * What the ground beyond is like nobody knows before it is fetched: around Bonneville, salt flats between hills, the ratio was 24 % too low to
 * 48 % too high (7 circles of 11 within 20 %; before the floor, [least]), and the estimate 2.4 to 4.3 times what came. So the budget is watched
 * while a download runs too, by the bytes that came (the app's `LoopRecords.overBudget`).
 */
class TileSizes private constructor(private val ratios: Map<BlockLayer, Double>) {
    /** [estimate], the sum of [AreaManifest.estimate] over tiles of [layer], as those tiles will be. */
    fun of(layer: BlockLayer, estimate: Long): Long = ratios[layer]?.let { (estimate * it + 0.5).toLong() } ?: estimate

    /** Whether the tiles of [layer] go by the area's own. */
    fun knows(layer: BlockLayer): Boolean = layer in ratios

    /** The tiles on the phone, as they are counted. */
    class Held {
        private class Sum(var tiles: Long = 0L, var bytes: Long = 0L, var estimate: Long = 0L)

        private val sums = HashMap<BlockLayer, Sum>()

        /** [tiles] of [layer] take [bytes], where [AreaManifest.estimate] says [estimate]. Tiles without bytes (nothing is known of them) say nothing. */
        fun add(layer: BlockLayer, tiles: Int, bytes: Long, estimate: Long) {
            if (bytes <= 0L || tiles <= 0) return
            val s = sums.getOrPut(layer) { Sum() }
            s.tiles += tiles
            s.bytes += bytes
            s.estimate += estimate
        }

        fun sizes(): TileSizes = TileSizes(sums.filter { (l, s) -> s.tiles >= enough(l) && s.estimate > 0L }.mapValues { (l, s) -> (s.bytes.toDouble() / s.estimate).coerceAtLeast(least(l)) })
    }

    companion object {
        /** Nothing is held: the estimates. */
        val ESTIMATE = TileSizes(emptyMap())

        /**
         * So many tiles say how large the others will be. Map: some hundred (T573b); it is a whole block, its overview and more. Elevation, over
         * 100 made-up widenings on each ground: on flat ground the mean of 60 to 100 tiles was 28 % off (the middle one) and up to 52 % too low,
         * that of 100 to 150 tiles 24 % off and at most 24 % too low, and the estimate three to five times too high; on steep ground any
         * number was at most 6 % off.
         */
        fun enough(layer: BlockLayer): Int = when (layer) {
            BlockLayer.MAP -> 300
            BlockLayer.ELEVATION -> 100
        }

        /**
         * No ratio is less, however little the tiles held take. Elevation: the sea or a lake is one tile over and over, which a block keeps once,
         * so a circle on a coast widened onto the land was shown at 0.67 of what came (Cannon Beach, 2026-12-29). Of 0.3 to 0.5, tried on 31 circles: 0.4 brings that
         * to 0.99 and Bonneville's widening on a phone from 0.70 to 0.85, and leaves plains and polders (0.40 to 0.49) by their own tiles, which 0.45 and 0.5
         * show up to a half too large. The price: circles that stay on the salt flats are shown 8 to 26 % too large, not 6 to 15 % too small.
         * It does not help where the land beyond is steep hills (two circles are still shown at 0.45 of what came). Map: none, as empty land has such small tiles too: a desert's are under a
         * tenth of the estimate (three at Bonneville).
         */
        fun least(layer: BlockLayer): Double = when (layer) {
            BlockLayer.MAP -> 0.0
            BlockLayer.ELEVATION -> 0.4
        }
    }
}
