package io.github.jasondorjeshort.dystopo.app.launch

import io.github.jasondorjeshort.dystopo.app.CliffGrounds
import io.github.jasondorjeshort.dystopo.app.CliffTiles
import io.github.jasondorjeshort.dystopo.app.DecodedTiles
import io.github.jasondorjeshort.dystopo.app.ElevationLooks
import io.github.jasondorjeshort.dystopo.app.HeldPicks
import io.github.jasondorjeshort.dystopo.app.HeldTiles
import io.github.jasondorjeshort.dystopo.app.PickRule
import io.github.jasondorjeshort.dystopo.app.ServedTiles
import io.github.jasondorjeshort.dystopo.app.TileAnswers
import io.github.jasondorjeshort.dystopo.app.TileCounters
import io.github.jasondorjeshort.dystopo.app.TileService
import io.github.jasondorjeshort.dystopo.app.Timing
import io.github.jasondorjeshort.dystopo.app.blocks.BlockStore
import io.github.jasondorjeshort.dystopo.app.online.BothStores
import io.github.jasondorjeshort.dystopo.app.online.CellLedger
import io.github.jasondorjeshort.dystopo.app.online.LooseTiles
import io.github.jasondorjeshort.dystopo.app.online.OnlineService
import io.github.jasondorjeshort.dystopo.app.online.OsmRefreshCoalescer
import io.github.jasondorjeshort.dystopo.app.online.RedrawRetry
import io.github.jasondorjeshort.dystopo.app.online.RegionDownload
import io.github.jasondorjeshort.dystopo.app.online.StalledOsmTiles
import io.github.jasondorjeshort.dystopo.app.online.TileCache
import io.github.jasondorjeshort.dystopo.app.online.WiderZoom
import io.github.jasondorjeshort.dystopo.app.options.ShadeService
import io.github.jasondorjeshort.dystopo.tiles.ContourTileStats

/**
 * T612: the classes the main thread needs in the `online` and `tiles` stages, loaded on a thread of their own while the stages
 * before them run (`DystopoApp.attachBaseContext`), as `launch-make` does for the launch's own list. Loaded, not initialised: no
 * code of theirs runs here, so nothing can start early and no two threads can wait on each other's initialisers.
 *
 * Only a head start: a class that is not here, or not loaded yet, is loaded by the stage that needs it, as before. A class renamed
 * or removed stops the compile; one that a stage makes and that is missing here, or is here and no longer made, fails
 * `LaunchClassesTest`. `GET /debug/launch/cold` tells when the thread was done.
 */
internal object LaunchClasses {
    /** Naming a class here is what loads it. */
    fun online(): List<Class<*>> = listOf(
        OnlineService::class.java, TileCache::class.java, BlockStore::class.java, BothStores::class.java, LooseTiles::class.java,
        CellLedger::class.java, ServedTiles::class.java, RegionDownload::class.java, RedrawRetry::class.java, StalledOsmTiles::class.java,
        OsmRefreshCoalescer::class.java,
    )

    fun tiles(): List<Class<*>> = listOf(
        TileService::class.java, HeldPicks::class.java, HeldTiles::class.java, DecodedTiles::class.java, ElevationLooks::class.java,
        PickRule::class.java, TileAnswers::class.java, TileCounters::class.java, Timing::class.java, ShadeService::class.java, ContourTileStats::class.java,
        WiderZoom::class.java, CliffTiles::class.java, CliffGrounds::class.java,
    )

    /** How many were loaded, and when ([System.nanoTime]); 0: not yet. */
    @Volatile var loaded = 0
        private set
    @Volatile var from = 0L
        private set
    @Volatile var to = 0L
        private set
    @Volatile var failure: String? = null
        private set

    fun load() {
        from = System.nanoTime()
        try {
            loaded += online().size
            loaded += tiles().size
        } catch (e: LinkageError) { // the stage that needs it meets it too, where it is handled
            failure = e.toString()
        }
        to = System.nanoTime()
    }
}
