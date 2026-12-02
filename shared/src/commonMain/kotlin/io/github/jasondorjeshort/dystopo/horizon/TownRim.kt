package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.dem.Horizon
import io.github.jasondorjeshort.dystopo.dem.HorizonProfile
import io.github.jasondorjeshort.dystopo.dem.Peak
import io.github.jasondorjeshort.dystopo.dem.PeakView
import io.github.jasondorjeshort.dystopo.dem.Terrain
import io.github.jasondorjeshort.dystopo.dem.Viewshed
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import io.github.jasondorjeshort.dystopo.gpx.TrackStats
import io.github.jasondorjeshort.dystopo.mvt.Geometry
import io.github.jasondorjeshort.dystopo.mvt.MvtDecoder
import io.github.jasondorjeshort.dystopo.search.LayerFilter
import kotlin.math.floor
import kotlin.math.max

/**
 * T419: a named settlement of the map's `place` layer (OpenMapTiles: `class` city, town or village): [kind] its class,
 * [capital] the layer's `capital` (2 a national capital, 4 a state's; null for none), [rank] the layer's `rank` where a
 * source writes one (lower is more important; our own packs do not, the online map's tiles do).
 */
data class Town(val name: String, val kind: String, val lat: Double, val lon: Double, val capital: Int? = null, val rank: Int? = null) {
    /** As a [Peak] with no tagged height, so [Viewshed.peaks] tests its ground (the DEM's) for sight as it tests a summit. */
    fun asPeak(): Peak = Peak(name, kind, lat, lon, null)
}

/** T419: a [Town] seen from the observer: [view] its sight test ([Viewshed.peaks] on its ground). */
data class TownView(val town: Town, val view: PeakView) {
    val inSight: Boolean get() = PeakRim.inSight(view)

    /** Shown: in sight, or just out of sight as a peak is ([PeakRim.isCandidate]: hidden by no more than [PeakRim.HIDDEN_M]). */
    val candidate: Boolean get() = PeakRim.isCandidate(view)
}

/**
 * T419 (the owner, 2026-12-01: "the option for towns and cities to show on the horizon and pano views"): which towns and
 * cities the sky views name, beside [PeakRim]'s peaks. Pure.
 *
 * - **Read** ([read]): the `place` layer's named points of [CLASSES] (city, town, village; no hamlet, suburb or locality)
 *   within the range, in the bands the peak read uses (z12 near, coarser to the range; [Viewshed.readPeaks]), the same
 *   name within [SAME_NAME_M] one town. The layer is thinned below z13 most important class first, so the far bands keep
 *   the cities and towns.
 * - **Sight** ([views]): each tested as a peak with no tag (the ground under its point, [Viewshed.peaks]); a town is a
 *   candidate in sight or just out of sight as peaks are ([TownView.candidate]: hidden by no more than [PeakRim.HIDDEN_M]
 *   of height; a town spreads over its valley floor and its buildings stand above the ground, where its point is one spot
 *   of the DEM: on the emulator at Rainier, valley villages 20 to 30 km off came out hidden by 47 to 78 m). One hidden by
 *   more (behind a ridge) is not shown. The just hidden ones are drawn hollow and score [OUT_OF_SIGHT_FACTOR] less.
 * - **Rank** ([score], [rank]): by class ([CITY_W], [TOWN_W], [VILLAGE_W]), a capital's bonus, the source's `rank` where
 *   it has one, and nearness (`1 / (1 + d / 10 km)`, [W_DISTANCE]); ties nearer, then by name. Population is not in the
 *   map's tiles (neither our profile nor the online map's schema carries it), so the class stands in for it.
 * - **Cap** ([MAX_NAMED]): at most this many town names on a view, placed after the peaks' so a peak's name wins every
 *   collision ([HorizonLabels.placeLayers]).
 */
object TownRim {
    /** The `place` classes named: cities, towns and villages (villages ranked low by [VILLAGE_W]). */
    val CLASSES = setOf("city", "town", "village")

    /** The `place` layer's name in the map's tiles (OpenMapTiles). */
    const val LAYER = "place"

    /** The same name within this distance (metres) is one town (the bands read it twice). */
    const val SAME_NAME_M = 1000.0

    /** At most this many town names on a view. */
    const val MAX_NAMED = 6

    // The score's weights (first guesses, to tune against real views).
    const val CITY_W = 3.0
    const val TOWN_W = 2.0
    const val VILLAGE_W = 0.8
    const val CAPITAL_W = 1.0
    const val RANK_W = 1.0
    const val W_DISTANCE = 2.0
    const val DISTANCE_SCALE_M = 10_000.0

    /** The class term of [kind]. */
    fun classWeight(kind: String): Double = when (kind) {
        "city" -> CITY_W
        "town" -> TOWN_W
        else -> VILLAGE_W
    }

    /**
     * The named towns ([CLASSES]) of the `place` layer within [rangeM] of [lat], [lon] from [tiles] (a vector source's
     * `tile(z, x, y)`), each zoom from z12 down to [zoom] out to [Viewshed.peakBandM] (the last to the range), as the peak
     * read does. A point counts in its own tile only.
     */
    fun read(tiles: (Int, Int, Int) -> ByteArray?, lat: Double, lon: Double, rangeM: Double, zoom: Int = Viewshed.peakZoom(lat, rangeM)): List<Town> {
        val out = ArrayList<Town>()
        for (z in maxOf(zoom, 12) downTo zoom) {
            val r = if (z == zoom) rangeM else minOf(rangeM, Viewshed.peakBandM(lat, z))
            readAt(tiles, lat, lon, r, z, out)
        }
        return out
    }

    private fun readAt(tiles: (Int, Int, Int) -> ByteArray?, lat: Double, lon: Double, rangeM: Double, zoom: Int, out: MutableList<Town>) {
        val n = 1 shl zoom
        val mpp = WebMercator.metersPerPixel(lat, zoom, 1)
        val cx = WebMercator.lonToX(lon, zoom)
        val cy = WebMercator.latToY(lat, zoom)
        val r = rangeM / mpp
        for (ty in floor(cy - r).toInt().coerceAtLeast(0)..floor(cy + r).toInt().coerceAtMost(n - 1)) {
            for (tx in floor(cx - r).toInt()..floor(cx + r).toInt()) {
                val bytes = tiles(zoom, tx.mod(n), ty) ?: continue
                val layer = runCatching { MvtDecoder.decode(LayerFilter.filter(bytes, setOf(LAYER))).layer(LAYER) }.getOrNull() ?: continue
                for (f in layer.features) {
                    val kind = f.properties["class"]?.asText() ?: continue
                    if (kind !in CLASSES) continue
                    val name = f.properties["name"]?.asText()?.takeIf { it.isNotBlank() } ?: continue
                    val pts = (f.geometry as? Geometry.Points)?.points ?: continue
                    for (p in pts) {
                        if (p.x < 0 || p.y < 0 || p.x >= layer.extent || p.y >= layer.extent) continue
                        val plon = WebMercator.xToLon(tx + p.x.toDouble() / layer.extent, zoom)
                        val plat = WebMercator.yToLat(ty + p.y.toDouble() / layer.extent, zoom)
                        if (TrackStats.distanceM(lat, lon, plat, plon) > rangeM) continue
                        if (out.any { it.name == name && TrackStats.distanceM(it.lat, it.lon, plat, plon) < SAME_NAME_M }) continue
                        out += Town(
                            name, kind, plat, plon,
                            f.properties["capital"]?.asDouble()?.toInt()?.takeIf { it > 0 },
                            f.properties["rank"]?.asDouble()?.toInt()?.takeIf { it > 0 },
                        )
                    }
                }
            }
        }
    }

    /** [towns] tested for sight from [horizon]'s observer over [terrain] (the peaks' test on each one's ground), closest first. */
    fun views(terrain: Terrain, horizon: HorizonProfile, towns: List<Town>, k: Double = Horizon.REFRACTION_K): List<TownView> {
        val byPeak = towns.associateBy { it.asPeak() }
        return Viewshed.peaks(terrain, horizon, byPeak.keys.toList(), k).mapNotNull { v -> byPeak[v.peak]?.let { TownView(it, v) } }
    }

    /** The candidates: the towns in sight or just out of sight, closest first. */
    fun candidates(views: List<TownView>): List<TownView> = views.filter { it.candidate }.sortedWith(compareBy({ it.view.distanceM }, { it.view.bearingDeg }))

    /** A town just out of sight scores this share of one in sight. */
    const val OUT_OF_SIGHT_FACTOR = 0.9

    /** The score of [t]: class, capital, the source's rank, nearness. */
    fun score(t: TownView): Double {
        val capital = when (t.town.capital) {
            2 -> CAPITAL_W
            null -> 0.0
            else -> CAPITAL_W / 2
        }
        val rank = t.town.rank?.let { RANK_W / it } ?: 0.0
        val s = classWeight(t.town.kind) + capital + rank + W_DISTANCE / (1 + t.view.distanceM / DISTANCE_SCALE_M)
        return if (t.inSight) s else s * OUT_OF_SIGHT_FACTOR
    }

    /** [t] as a [HorizonLabel] ([LabelKind.TOWN], the [TownView] as its `ref`). */
    fun label(t: TownView): HorizonLabel =
        HorizonLabel(t.town.name, LabelKind.TOWN, t.view.bearingDeg, t.view.angleDeg, t.view.distanceM, if (t.inSight) max(t.view.clearanceDeg, 0.0) else t.view.clearanceDeg, t.view.eleM, ref = t)

    /** [candidates] scored and ranked, highest first (ties: nearer, then by name), as [HorizonLabels.Scored] for the placement. */
    fun rank(candidates: List<TownView>): List<HorizonLabels.Scored> =
        candidates.map { t -> HorizonLabels.Scored(label(t), 0.0, 0.0, 0.0, 0.0, 0.0, score(t)) }
            .sortedWith(compareByDescending<HorizonLabels.Scored> { it.score }.thenBy { it.label.distanceM }.thenBy { it.label.name })
}
