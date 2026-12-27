package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.areas.BlockCopy
import io.github.jasondorjeshort.dystopo.areas.BlockKey
import io.github.jasondorjeshort.dystopo.areas.BlockLayer
import io.github.jasondorjeshort.dystopo.areas.BlockPick
import io.github.jasondorjeshort.dystopo.areas.BlockTiles
import io.github.jasondorjeshort.dystopo.dem.MergedTerrain
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.floor

/**
 * ADR 0066's one lookup for what the phone holds here (decision 5), in two parts.
 *
 * **The lookup** (T354, build task 1): [tile] and [point] answer, for one vector or elevation tile ([Role]), what each
 * holding stores there ([Member]: offline maps, downloaded areas' held tiles, the tile cache, the world overview), which one
 * serves, which are off (T342), and what the network would add ([Network]); [pointZoom] is the zoom `MergedTerrain.pointZoom`
 * reads a point at.
 *
 * **The order** (T565b, ADR 0089 item 5) is one pick per block and layer ([block], [HeldBlock]): of the copies on the phone the
 * one complete to the deepest zoom by the tiles it holds, then the better schema, the newer data, the key. A tile goes to the
 * pick, else to the next copy that holds all of it, else to the tile kept from browsing; then come maps past their depth, a
 * tile an archive's edge clips, the world overview. Which map was chosen last decides nothing.
 *
 * **T341's vector rule** ([vectorTile]): which source answers a vector tile at the world overview's zooms, between the
 * offline maps, the overview, the online tiles kept on the phone and the network; the tile path's (`app/TileService.kt`
 * `osmTile`) until T356 moves it onto the lookup.
 *
 * The ranking rule (ADR 0066, decision 2): what the phone holds answers first, by stored depth; the network goes ahead of a
 * holding only where its **stored** maximum zoom is deeper than the holding's, and only under the per-device setting
 * `onlineDetail` ("More detail from online", default on). A tile the phone holds answers at once and the network's fetch runs
 * behind it ([Answer.fetchBehind]); the map's vector source is refreshed once it lands. A map answers a vector tile only at its
 * own zooms (`PackRoleZooms.VECTOR`), so a map that answers is never passed over here: its reach over maps is ADR 0066's build
 * task 2. The world overview stores z0 to z5 (Natural Earth); the online vector sources store to z14 (OpenFreeMap) or a
 * server's declared `osmMaxZoom`; `OnlineTiles.OSM_MAX_ZOOM` is the URL range, which for vector tiles is the same 14.
 *
 * **T430: the source resolver** ([resolve], ADR 0077 decision 3): per [Purpose] the ordered members ([From]: maps, areas, the
 * world overview, the tile cache, the network) and the network policy ([Policy]); the sky views' terrain and names readers take
 * their members from it, and a purpose that departs from the views' rule names its record. **The cross-check** ([agree], ADR
 * 0077 decision 4): each view's own readings at one point, the disagreements with their documented reason or [NO_REASON]
 * (`GET /agree`).
 *
 * Pure, tested (`HoldingsTest`).
 */
object Holdings {
    /** Who answers the tile now. */
    enum class Source(val word: String) {
        /** An offline map on the phone holds the tile at its own zooms. */
        MAP("map"),
        /** The online tile the phone fetched earlier, kept in its cache. */
        CACHE("cache"),
        /** The network (the online fallback: fetched, else cut from a wider zoom the phone holds, else nothing). */
        NETWORK("network"),
        /** The built-in world overview. */
        OVERVIEW("overview"),
        /** Nothing: no map, no overview at this zoom, no online source. */
        NONE("none"),
    }

    /**
     * The online member: [storedMaxZoom] the deepest zoom its vector source stores, [demMaxZoom] the deepest its elevation
     * source stores (T354; null when unknown: the URL range is not stored detail), [allowed] whether a fetch may run now (a
     * source set, not offline, not paused by Mobile data or the session limit), [detail] the setting `onlineDetail`, [reason]
     * why it is not allowed (null when it is).
     */
    class Online(val storedMaxZoom: Int, val allowed: Boolean, val detail: Boolean, val reason: String? = null, val demMaxZoom: Int? = null) {
        /** The deepest zoom the source stores for [role]. */
        fun storedMax(role: Role): Int? = when (role) {
            Role.VECTOR -> storedMaxZoom
            Role.DEM -> demMaxZoom
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "vectorMaxZoom" to storedMaxZoom, "demMaxZoom" to demMaxZoom, "allowed" to allowed, "onlineDetail" to detail, "notAllowedBecause" to reason,
        )
    }

    /** The overview member: it stores [minZoom] to [maxZoom] and holds the tile whenever no map answers it there. */
    class Overview(val minZoom: Int, val maxZoom: Int)

    /**
     * The answer: [serves] answers now; [fetchBehind], the network fetches the tile behind it (a deeper online tile, drawn when
     * it lands); [cause] one word for `GET /why` (`map`, `overview`, `overview-online-off`, `overview-not-allowed`,
     * `online-kept`, `online-fetching`, `online`, `no-source`).
     */
    class Answer(val serves: Source, val fetchBehind: Boolean, val cause: String) {
        fun json(): Map<String, Any?> = linkedMapOf("serves" to serves.word, "fetchBehind" to fetchBehind, "cause" to cause)
    }

    /**
     * Who answers vector tile at zoom [z]: [mapAnswers] an offline map holds it at its own zooms; [overview] the world overview
     * (null when the phone has none); [online] the online member (null with no source set: no server and direct reading off);
     * [cached] the online tile is in the phone's cache.
     */
    fun vectorTile(z: Int, mapAnswers: Boolean, overview: Overview?, online: Online?, cached: Boolean): Answer {
        if (mapAnswers) return Answer(Source.MAP, false, "map")
        val overviewHolds = overview != null && z in overview.minZoom..overview.maxZoom
        if (!overviewHolds) {
            return if (online != null) Answer(Source.NETWORK, false, "online") else Answer(Source.NONE, false, "no-source")
        }
        // The overview holds the tile. The online member goes ahead only where it stores deeper, under the setting.
        if (online == null) return Answer(Source.OVERVIEW, false, "overview")
        if (online.storedMaxZoom <= overview!!.maxZoom) return Answer(Source.OVERVIEW, false, "overview")
        // T356 (decision 2): the kept tile is held by the phone, ranked by depth whatever the setting says; the setting gates fetches.
        if (cached) return Answer(Source.CACHE, false, "online-kept")
        if (!online.detail) return Answer(Source.OVERVIEW, false, "overview-online-off")
        if (!online.allowed) return Answer(Source.OVERVIEW, false, "overview-not-allowed")
        return Answer(Source.OVERVIEW, true, "online-fetching")
    }

    // ---- T354: the lookup (ADR 0066 build task 1) ----

    /** What a tile is for: the map's vector tiles or the elevation (DEM) tiles; [zooms] the zoom rule a map answers by. */
    enum class Role(val word: String, val zooms: PackRoleZooms) {
        VECTOR("vector", PackRoleZooms.VECTOR),
        DEM("dem", PackRoleZooms.DEM);

        /** T565b: the block grid's layer. */
        val layer: BlockLayer get() = if (this == VECTOR) BlockLayer.MAP else BlockLayer.ELEVATION

        companion object {
            fun of(layer: BlockLayer): Role = if (layer == BlockLayer.MAP) VECTOR else DEM
        }
    }

    /** What kind of thing on the phone a [Holding] is; [rank] orders two that hold only a tile's ancestor, at equal depth. */
    enum class Kind(val word: String, val rank: Int) {
        /** An offline map (a pack): its box, at its archives' zooms. */
        MAP("map", 0),
        /** A downloaded area: its own held cells (not its box), at its zooms. */
        AREA("area", 1),
        /** The online tile cache: the tiles fetched earlier, each where it is. */
        CACHE("cache", 2),
        /** The built-in world overview: always last (T264). */
        OVERVIEW("overview", 3),
    }

    /**
     * What a holding stores for one role: zooms [minZoom] to [maxZoom] (the stored maximum, its depth), inside [bounds] (null:
     * wherever its cells say, the cache); [wholeTiles] it keeps whole upstream tiles at its edges (an OpenFreeMap build; T572d: or whole
     * elevation tiles, `PackPrecedence.wholeElevation`);
     * T569: [peaks] its map tiles have the peak layer ([PackPrecedence.hasPeaks]; an area's and the cache's are taken to).
     */
    class Stored(val minZoom: Int, val maxZoom: Int, val bounds: PackBounds? = null, val wholeTiles: Boolean = false, val peaks: Boolean = true) {
        fun json(): Map<String, Any?> = linkedMapOf("zooms" to listOf(minZoom, maxZoom), "bounds" to bounds?.let { listOf(it.minLon, it.minLat, it.maxLon, it.maxLat) })
    }

    /**
     * One thing on the phone the lookup ranks: [name] (a map's or an area's, `cache`, `world`), [kind], what it stores for each
     * role ([vector], [dem]; null: none of that role), its vector [profile], [chosen] the map chosen last (`POST
     * /packs/activate`: where the map starts; it decides no tile), [off] switched off (T342: listed, holds nothing), and [cells]
     * whether it holds tile z/x/y of a role exactly (an area's held tiles, the cache's entries; null: by [Stored.bounds]).
     *
     * T565b: [parts] gives its copies' parts of a block, by the tiles they hold (null: one copy, by [cells] or [Stored.bounds]);
     * [dateMs] is when its data was made or fetched, [demDateMs] its elevation's where that is another (T569: a map's); [id]
     * tells it from another of the same name.
     */
    class Holding(
        val name: String,
        val kind: Kind,
        val vector: Stored?,
        val dem: Stored?,
        val profile: VectorProfile = VectorProfile.UNKNOWN,
        val chosen: Boolean = false,
        val off: Boolean = false,
        val cells: ((role: Role, z: Int, x: Int, y: Int) -> Boolean)? = null,
        val dateMs: Long = 0L,
        val id: String = "${kind.word}:$name",
        private val parts: ((BlockKey) -> List<HeldPart>)? = null,
        val demDateMs: Long = dateMs,
    ) {
        /** T569: the date of what it stores for [role]. */
        fun dateMs(role: Role): Long = if (role == Role.DEM) demDateMs else dateMs

        /** T565b: its copies' parts of [key]; none for the cache (browsed tiles are asked after every copy) and the overview. */
        fun partsOf(key: BlockKey): List<HeldPart> {
            if (off || kind == Kind.CACHE || kind == Kind.OVERVIEW) return emptyList()
            parts?.let { return it(key) }
            val role = Role.of(key.layer)
            val s = stored(role) ?: return emptyList()
            var t = BlockTiles()
            BlockTiles.forEach(key, minOf(key.holds, s.maxZoom)) { z, x, y -> if (member(this, role, z, x, y)?.how == How.STORES) t = t.plus(BlockTiles.index(key, z, x, y)) }
            return listOf(HeldPart(BlockCopy(id, name, t.depth(key), rank(role), fetchedAtMs = dateMs(role)), t, setOf(id)))
        }

        /**
         * T565b: step 3 of the pick where the tiles have no marks of their own: the map's profile. For elevation the deepest zoom
         * the copy stores, which is ADR 0079 item 9's first step (a factor of two in resolution a zoom): what the rest of that rank
         * reads, the source under each cell, no archive says.
         */
        fun rank(role: Role): Int = when (role) {
            Role.DEM -> dem?.maxZoom ?: 0
            Role.VECTOR -> when (profile) {
                VectorProfile.OUTDOORS -> BlockPick.RANK_OUTDOORS
                VectorProfile.OPENMAPTILES -> BlockPick.RANK_PUBLIC
                VectorProfile.UNKNOWN -> BlockPick.RANK_UNKNOWN
            }
        }

        fun stored(role: Role): Stored? = when (role) {
            Role.VECTOR -> vector
            Role.DEM -> dem
        }

        /** The holding as `PackPrecedence` sees one archive (null without a box for [role]). */
        fun coverage(role: Role): PackCoverage? {
            val s = stored(role) ?: return null
            val b = s.bounds ?: return null
            return PackCoverage(name, s.minZoom, s.maxZoom, b, if (role == Role.VECTOR) profile else VectorProfile.UNKNOWN, s.wholeTiles)
        }

        fun json(): Map<String, Any?> = linkedMapOf(
            "name" to name, "kind" to kind.word, "vector" to vector?.json(), "dem" to dem?.json(), "profile" to profile.label, "chosen" to chosen, "off" to off,
        )
    }

    /** How a member holds the tile. */
    enum class How(val word: String) {
        /** It stores the tile, all of it. */
        STORES("stores"),
        /** A map's elevation past its stored maximum: made from its deepest tile above (as deep as it is, no deeper). */
        SYNTHESISES("synthesises"),
        /** T565b: a map's box and zooms cover the tile, its archive has none there and another holding does: it can only make one from its ancestor. */
        LACKS("lacks"),
        /** A map's box covers part of the tile only: it answers when nothing ahead of it holds all of it. */
        EDGE("edge"),
    }

    /**
     * One holding that answers the tile: [depth] its stored maximum for the role (the cache's: the online source's stored
     * maximum, the source its tiles came from), [how] it holds it, [serves] it is the one that answers now.
     */
    class Member(val holding: Holding, val role: Role, val depth: Int, val how: How, val serves: Boolean = false) {
        internal fun serving() = Member(holding, role, depth, how, true)

        fun json(): Map<String, Any?> = linkedMapOf(
            "name" to holding.name, "kind" to holding.kind.word, "depth" to depth, "holds" to how.word, "serves" to serves, "chosen" to holding.chosen,
        ) + (if (role == Role.VECTOR) mapOf("profile" to holding.profile.label) else emptyMap())
    }

    /**
     * What the network would add at the tile: [storedMaxZoom] the online source's stored maximum for the role (null: unknown
     * or no source), [adds] that zoom where it is deeper than what serves (or nothing on the phone holds the tile), else
     * null; [ahead] it would go ahead of what serves under `onlineDetail` (ADR 0066 decision 2; no tile path takes it yet:
     * T356, T368); [allowed], [detail] and [reason] as [Online].
     */
    class Network(val storedMaxZoom: Int?, val adds: Int?, val ahead: Boolean, val allowed: Boolean, val detail: Boolean, val reason: String?) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "storedMaxZoom" to storedMaxZoom, "adds" to adds, "ahead" to ahead, "allowed" to allowed, "onlineDetail" to detail, "notAllowedBecause" to reason,
        )
    }

    /**
     * The lookup's answer for tile [z]/[x]/[y] of [role]: [members], every holding that answers it, best first (the one that
     * serves flagged), [off] the holdings switched off that would, [network] what the network adds (null with no source set).
     * T360: [shallower], for a vector tile, the maps, areas (on) and the world overview that store only the tile's ancestor, at their stored maximum
     * (MapLibre enlarges a vector source past its stored zooms, so where nothing in [members] serves the tile, the first of
     * these is what the map draws offline); the deepest first, none serving. Empty for elevation (a map past its depth is a
     * member, [How.SYNTHESISES]). T565b: [block] is the pick the members' order came from (null: one holding or none, nothing to pick).
     */
    class Here(
        val role: Role, val z: Int, val x: Int, val y: Int, val members: List<Member>, val off: List<Holding>, val network: Network?,
        val shallower: List<Member> = emptyList(), val block: HeldBlock? = null,
    ) {
        /** The member that answers now: the first that holds all of the tile, else the first that holds part of it; null: none. */
        val serving: Member? get() = members.firstOrNull { it.serves }

        /** The members in the order a reader asks them: the serving one, then the others in order (fallbacks where it has no tile). */
        val candidates: List<Member> get() = listOfNotNull(serving) + members.filter { !it.serves }

        fun json(): Map<String, Any?> = linkedMapOf(
            "role" to role.word, "tile" to "$z/$x/$y", "serves" to serving?.holding?.name, "servesKind" to serving?.holding?.kind?.word, "depth" to serving?.depth,
            "members" to members.map { it.json() }, "off" to off.map { it.name }, "network" to network?.json(),
            "shallower" to shallower.map { it.json() }, // T360
        )
    }

    /** The deepest ancestor first, the world overview after every map; then the kind, the newer data, the name. */
    private val ANCESTORS: Comparator<Member> = compareBy({ if (it.holding.kind == Kind.OVERVIEW) 1 else 0 }, { -it.depth }, { it.holding.kind.rank }, { -it.holding.dateMs(it.role) }, { it.holding.name })

    /**
     * T565b: what [holdings] hold of [key], the pick first ([HeldBlock.of]). The one answer to "which copy"; the app keeps it a
     * block at a time (`HeldPicks`).
     */
    fun block(key: BlockKey, holdings: List<Holding>, wantedDepth: Int? = null): HeldBlock = HeldBlock.of(key, holdings.flatMap { it.partsOf(key) }, wantedDepth)

    /**
     * T565b: the members of tile z/x/y among [holdings], best first: those holding all of it in the order of the pick ([blockOf],
     * asked only where two do), then the browsed tile; then what is past its own depth here (a map making the tile from its
     * ancestor, or a browsed tile deeper than its source stores) and a map whose archive has no such tile ([How.LACKS]), the
     * deepest first; then the world overview; a tile clipped at an archive's edge last (at z0 to z5 a map's part is a speck on the world). [zooms] is the zoom rule the maps answer by.
     */
    fun ranked(role: Role, z: Int, x: Int, y: Int, holdings: List<Holding>, zooms: PackRoleZooms = role.zooms, blockOf: (BlockKey) -> HeldBlock = { block(it, holdings) }): Pair<List<Member>, HeldBlock?> {
        val asked = holdings.filter { !it.off }.mapNotNull { member(it, role, z, x, y, zooms) }
        if (asked.size < 2) return asked to null
        fun group(m: Member) = when {
            m.holding.kind == Kind.OVERVIEW -> 3
            m.how == How.EDGE -> 4
            m.how == How.SYNTHESISES || m.how == How.LACKS || m.holding.kind == Kind.CACHE && z > m.depth -> 2
            m.holding.kind == Kind.CACHE -> 1
            else -> 0
        }
        // A map's box says only that it may store the tile: the block knows what its archive lists.
        val b = if (asked.any { group(it) == 0 && it.holding.kind == Kind.MAP } || asked.groupingBy(::group).eachCount().any { (g, n) -> n > 1 && g != 1 }) blockOf(HeldBlock.keyOver(role.layer, z, x, y)) else null
        val here = b?.let { if (z <= it.key.holds) it.holders(z, x, y) else null }
        val members = if (here == null) asked else asked.map { m -> if (group(m) == 0 && m.holding.kind == Kind.MAP && here.none { m.holding.id in it.holders }) Member(m.holding, role, m.depth, How.LACKS) else m }
        val groups = members.associateWith(::group)
        fun place(m: Member) = (if (groups.getValue(m) == 0 && here != null) here else b?.parts)?.indexOfFirst { m.holding.id in it.holders }?.takeIf { it >= 0 } ?: Int.MAX_VALUE
        val order = compareBy<Member>({ groups.getValue(it) }, { if (groups.getValue(it) == 2) -it.depth else 0 }, { place(it) }).then(ANCESTORS)
        return members.sortedWith(order) to b
    }

    /** [h]'s answer for the tile, as if it were on; null where it holds none of it. */
    private fun member(h: Holding, role: Role, z: Int, x: Int, y: Int, zooms: PackRoleZooms = role.zooms): Member? {
        val s = h.stored(role) ?: return null
        val cells = h.cells
        if (cells != null) {
            // An area holds its cells at its own zooms; the cache holds what it holds, at any zoom.
            if (h.kind != Kind.CACHE && z !in s.minZoom..s.maxZoom) return null
            return if (cells(role, z, x, y)) Member(h, role, s.maxZoom, How.STORES) else null
        }
        val c = h.coverage(role) ?: return null
        if (!PackPrecedence.overlaps(c, z, x, y, zooms)) return null
        val how = when {
            !PackPrecedence.contains(c, z, x, y, zooms) -> How.EDGE
            z > s.maxZoom -> How.SYNTHESISES
            else -> How.STORES
        }
        return Member(h, role, s.maxZoom, how)
    }

    /**
     * What the phone holds at tile [z]/[x]/[y] of [role], from [holdings] (off ones included: listed apart), and what [online]
     * adds. T565b: [blockOf] gives the pick where the caller keeps it.
     */
    fun tile(role: Role, z: Int, x: Int, y: Int, holdings: List<Holding>, online: Online?, blockOf: (BlockKey) -> HeldBlock = { block(it, holdings) }): Here {
        val (ranked, picked) = ranked(role, z, x, y, holdings, blockOf = blockOf)
        val first = ranked.indexOfFirst { it.how != How.EDGE }.takeIf { it >= 0 } ?: if (ranked.isEmpty()) -1 else 0
        val members = ranked.mapIndexed { i, m -> if (i == first) m.serving() else m }
        val off = holdings.filter { it.off && member(it, role, z, x, y) != null }
        val net = online?.let { o ->
            val stored = o.storedMax(role)
            val depth = members.getOrNull(first)?.depth
            val adds = stored?.takeIf { depth == null || it > depth }
            Network(stored, adds, adds != null && depth != null && o.detail, o.allowed, o.detail, o.reason)
        }
        return Here(role, z, x, y, members, off, net, shallower(role, z, x, y, holdings), picked)
    }

    /** T360: [Here.shallower]: the maps, areas (on) and the overview whose vector data stops above [z] and stores the tile's ancestor whole. */
    private fun shallower(role: Role, z: Int, x: Int, y: Int, holdings: List<Holding>): List<Member> {
        if (role != Role.VECTOR) return emptyList()
        return holdings.filter { !it.off && it.kind != Kind.CACHE }.mapNotNull { h ->
            val d = z - (h.vector?.maxZoom ?: return@mapNotNull null)
            if (d <= 0) null else member(h, role, z - d, x shr d, y shr d)?.takeIf { it.how == How.STORES }
        }.sortedWith(ANCESTORS)
    }

    /** [tile] for the tile of zoom [z] holding ([lat], [lon]). */
    fun point(role: Role, lat: Double, lon: Double, z: Int, holdings: List<Holding>, online: Online?, blockOf: (BlockKey) -> HeldBlock = { block(it, holdings) }): Here {
        val n = 1 shl z
        val x = floor(WebMercator.lonToX(lon, z)).toInt().coerceIn(0, n - 1)
        val y = floor(WebMercator.latToY(lat, z)).toInt().coerceIn(0, n - 1)
        return tile(role, z, x, y, holdings, online, blockOf)
    }

    /** T572d: what the tile of one zoom that holds a point, as the door has it (`HeldTiles`), is to [pointDepth]. */
    enum class PointTile {
        /** An area's: whole. */
        AREA,
        /** Viewed online earlier: whole. */
        VIEWED,
        /** A map's, whole: also one its box cuts, where the file holds its edge tiles whole. */
        MAP,
        /** A map's that its box cuts: past the box the file may hold nothing. */
        CUT,
    }

    /**
     * T572d: the one rule for the depth of the elevation at a point, at most [cap]: the deepest zoom at which a tile on the phone
     * counts there. A map whose box holds the point counts to its own depth ([inBox], the deepest of them); past its box it counts at
     * the zoom of the tile that reaches the point, not at its deepest, and only where no other map's box holds it: maps that meet
     * in a tile are joined at their boxes. [at] says what the tile of a zoom is, asked for zooms past [inBox] alone, so a map's
     * is one from past its box. A cut one counts only where nothing else does, as the merge reads it (`MergedTerrain`, a
     * map's margin). Null: the phone holds nothing there.
     *
     * Every reader takes the depth from here: the readout and the other point reads read at it and name it (`PointRead`), the views' windows are
     * no coarser ([pointZoom]), and `GET /holdings` tells the views' zoom from it. [viewedTo] is the deepest zoom a viewed tile
     * counts at: for the views, while tiles may be fetched, what the source stores, since they read 30 km round the point at one
     * zoom, and a single deeper tile would have all of that fetched deeper than the source has it.
     *
     * A known limit: the views go to z14 ([cap] theirs), so ground viewed at z15 alone (looked at from map zoom 14 on, nothing of z12 to
     * z14 kept) counts for the point reads and not for them; they stand on the map there. It would take the mean of the z15 cells.
     */
    fun pointDepth(cap: Int, inBox: Int?, viewedTo: Int = cap, at: (z: Int) -> PointTile?): Int? {
        var cut: Int? = null
        for (z in cap downTo 0) {
            if (inBox != null && z <= inBox) return z
            when (at(z)) {
                PointTile.AREA -> return z
                PointTile.VIEWED -> if (z <= viewedTo) return z
                PointTile.MAP -> if (inBox == null) return z
                PointTile.CUT -> if (cut == null) cut = z
                null -> Unit
            }
        }
        return cut
    }

    /**
     * The zoom a view reads its windows round a point at, at most [cap] (`MergedTerrain.pointZoom`): no coarser than the ground the
     * phone [held] at the point itself ([pointDepth]), and else the deepest of [inBox] (the maps whose box holds the point), else of
     * [inReach] (whose whole tiles reach it), else [online] (the online source's stored maximum); with [onlineByDepth] the
     * online source counts beside the phone's and the deeper wins (T368 turns it on). Null when nothing answers there.
     *
     * T572d: past a map's box this may be deeper than [pointDepth], and on purpose: the windows reach on into the map, which
     * has its whole detail there, while the point itself has the wide tile's. The ground at the point is the same at both zooms.
     */
    fun pointZoom(inBox: List<Int>, inReach: List<Int>, online: Int?, onlineByDepth: Boolean, cap: Int, held: Int? = null): Int? {
        val phone = inBox.maxOrNull() ?: inReach.maxOrNull()
        val z = if (onlineByDepth) listOfNotNull(phone, online).maxOrNull() else phone ?: online
        return listOfNotNull(z, held).maxOrNull()?.let { minOf(it, cap) }
    }

    /**
     * [pointZoom] over [holdings]: the maps' elevation (the terrain read's sources; areas and the cache are read through the
     * online source) and [online]'s stored elevation maximum; T572d: [held] what the phone holds at the point
     * where the maps over it go to the zoom given, for the views' zoom; none for the maps' own.
     */
    fun readZoom(holdings: List<Holding>, online: Online?, lat: Double, lon: Double, cap: Int, onlineByDepth: Boolean = false, held: (inBox: Int?) -> Int? = { null }): Int? {
        val maps = holdings.filter { it.kind == Kind.MAP && !it.off }.mapNotNull { h -> h.dem?.takeIf { it.bounds != null } }
        fun holds(b: PackBounds) = lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat
        val inBox = maps.filter { holds(it.bounds!!) }.map { it.maxZoom }
        return pointZoom(
            inBox,
            maps.filter { holds(MergedTerrain.wholeTileReach(it.bounds!!, it.minZoom)) }.map { it.maxZoom },
            online?.demMaxZoom, onlineByDepth, cap, held(inBox.maxOrNull()),
        )
    }

    // ---- T430: the source resolver (ADR 0077 decision 3) ----

    /** A kind of member a reader asks, in the order it asks them ([Purpose.from]). */
    enum class From(val word: String) {
        /** The offline maps (packs), the pick's order. */
        MAP("map"),
        /** The downloaded areas kept as tiles, their own held cells. */
        AREA("area"),
        /** The built-in world overview (vector only). */
        OVERVIEW("overview"),
        /** The online tiles viewed earlier, kept in the tile cache: always a member, after the offline sources. */
        CACHE("cache"),
        /** The online source itself, under the network policy ([Policy]). */
        NETWORK("network"),
    }

    /**
     * What a reader reads for (ADR 0077 decision 3): [role] the tiles it reads, [from] its members in order, [network] whether
     * the online source is one of them (a fetch, under [Policy]), and [record] the document that gives the reason where the
     * purpose departs from the views' rule ([TERRAIN] for elevation, [NAMES] for names); null for the rule itself. A reader that
     * departs without a purpose of its own here is a bug ([agree] reads it as "no reason").
     */
    enum class Purpose(val word: String, val role: Role, val from: List<From>, val network: Boolean, val record: String?) {
        /**
         * The elevation every view reads at a point or a window (the sky views, the viewshed, the readout): what the phone holds
         * by depth, the cache and the network, the network ahead where it stores deeper under "More detail from online" (ADR 0066
         * decisions 1 to 3; the viewshed reads online since T396, ADR 0066's amendment).
         */
        TERRAIN("terrain", Role.DEM, listOf(From.MAP, From.AREA, From.CACHE, From.NETWORK), true, null),

        /**
         * The peak and town names of the sky views on the ground (the Horizon view, the Panorama, the List, the viewshed): the
         * open maps and the areas in the lookup's order, the world overview, the cache (also online: T430), then an online read
         * of what none answered, kept as an area (T403).
         */
        NAMES("names", Role.VECTOR, listOf(From.MAP, From.AREA, From.OVERVIEW, From.CACHE, From.NETWORK), true, null),

        /** The names from the air (the look-down's 120 km): no online read at that range (ADR 0060's limits; T408). */
        NAMES_ALOFT(
            "namesAloft", Role.VECTOR, listOf(From.MAP, From.AREA, From.OVERVIEW, From.CACHE), false,
            "ADR 0060's limits: no online names read from the air (T408, android-horizon-view.md, The observer aloft)",
        ),

        /**
         * Place search: the offline maps, the areas (T39, T377) and the map viewed earlier, the tile cache (T439: the owner, 2026-12-02,
         * "Add tiles from browsing"), each through an index built on use (`PlaceSearch`); the views' rule less the network (a
         * search starts no download: no new data flow) and less the world overview (its z0 to z5 names are not indexed).
         */
        SEARCH(
            "search", Role.VECTOR, listOf(From.MAP, From.AREA, From.CACHE), false,
            "T439 (the owner's choice of 2026-12-02 on ADR 0077's Question): search reads maps, areas and the map viewed earlier, never the network nor the world overview",
        ),

        /**
         * Routing: graphs from the packs and the areas kept as tiles (ADR 0066, out of scope; ADR 0073 layer A), and T434's layer B,
         * the major-roads graph `roads-z7-graph.idx`, from the z7 tiles the areas hold (the roads rows; an area at z7 alone), its
         * fingerprint the tiles present and the versions they were fetched at. Never the map viewed earlier (B and A would change
         * as the cache evicts) nor the network (a route starts no download; the roads rows are fetched by a tap).
         */
        ROUTING(
            "routing", Role.VECTOR, listOf(From.MAP, From.AREA), false,
            "ADR 0066 (out of scope) and ADR 0073: routing reads packs and tile areas; layer B the z7 roads rows the areas hold (T434), never the cache nor the network",
        ),
        ;

        companion object {
            /** The names' purpose for a view standing [aloft] (the look-down's rule, `LookDown.aloft`) or not. */
            fun names(aloft: Boolean): Purpose = if (aloft) NAMES_ALOFT else NAMES
        }
    }

    /**
     * The network policy for one purpose now: [member] the purpose has the network and a source is set, [allowed] a fetch may run
     * now ([Online.allowed]: not offline, not paused by Mobile data or the session limit), [ahead] the network goes ahead of what the
     * phone holds where it stores deeper (`onlineDetail`, ADR 0066 decision 2; the elevation's rule), [reason] why not allowed.
     */
    class Policy(val member: Boolean, val allowed: Boolean, val ahead: Boolean, val reason: String?) {
        fun json(): Map<String, Any?> = linkedMapOf("member" to member, "allowed" to allowed, "ahead" to ahead, "notAllowedBecause" to reason)
    }

    /** The resolver's answer for a purpose: [members] in order ([From.NETWORK] only while it is a [Policy.member]) and [policy]. */
    class Resolved(val purpose: Purpose, val members: List<From>, val policy: Policy) {
        /** Whether the tile cache is asked. */
        val cache: Boolean get() = From.CACHE in members

        /** Whether the network is a member (a fetch may still be refused: [Policy.allowed]). */
        val network: Boolean get() = From.NETWORK in members

        fun json(): Map<String, Any?> = linkedMapOf(
            "purpose" to purpose.word, "role" to purpose.role.word, "members" to members.map { it.word }, "network" to policy.json(), "record" to purpose.record,
        )
    }

    /**
     * ADR 0077 decision 3: the ordered members and the network policy for [purpose] with [online] the online member now (null:
     * no source set: no server and direct reading off). Every reader of elevation and names takes its members from here.
     */
    fun resolve(purpose: Purpose, online: Online?): Resolved {
        val member = purpose.network && online != null
        val policy = Policy(member, member && online!!.allowed, member && purpose.role == Role.DEM && online!!.detail && online.allowed, if (member) online!!.reason else null)
        return Resolved(purpose, purpose.from.filter { it != From.NETWORK || member }, policy)
    }

    // ---- T430: the cross-check (ADR 0077 decision 4) ----

    /**
     * One view's own reading of one [field] at a point: [value] (a number, a string, a list), [record] the document giving the
     * reason this reader departs on purpose (its [Purpose.record], or a reference page's), null when it follows the views' rule.
     */
    class Reading(val view: String, val field: String, val value: Any?, val record: String? = null)

    /**
     * One disagreement: [field], each view's value, and [reason]: the records of the departing readers, or [NO_REASON] when a
     * reader that follows the rule disagrees with another that does too.
     */
    class Disagreement(val field: String, val values: Map<String, Any?>, val reason: String) {
        val documented: Boolean get() = reason != NO_REASON

        fun json(): Map<String, Any?> = linkedMapOf("field" to field, "values" to values, "reason" to reason, "documented" to documented)
    }

    /** [Disagreement.reason] for a disagreement no document gives a reason for: a bug by ADR 0077's rule. */
    const val NO_REASON = "no reason"

    /**
     * Pure: the disagreements among [readings], field by field. Two values agree when equal, or for numbers within [tolerance]
     * of the field (absent: exactly). Values are grouped (each joins the first group it agrees with); one group is no
     * disagreement. Otherwise the readers without a record must all sit in one group (the rule's answer) and the other groups
     * hold only readers with a record: then the reason is their records, else [NO_REASON].
     */
    fun agree(readings: List<Reading>, tolerance: Map<String, Double> = emptyMap()): List<Disagreement> {
        val out = ArrayList<Disagreement>()
        for ((field, rs) in readings.groupBy { it.field }) {
            val tol = tolerance[field]
            fun same(a: Any?, b: Any?): Boolean =
                if (tol != null && a is Number && b is Number) kotlin.math.abs(a.toDouble() - b.toDouble()) <= tol else a == b
            val groups = ArrayList<MutableList<Reading>>()
            for (r in rs) (groups.firstOrNull { g -> same(g[0].value, r.value) } ?: ArrayList<Reading>().also { groups += it }) += r
            if (groups.size <= 1) continue
            val ruled = groups.filter { g -> g.any { it.record == null } }
            val reason = if (ruled.size <= 1) {
                groups.filter { it !== ruled.firstOrNull() }.flatten().mapNotNull { it.record }.distinct().joinToString("; ")
            } else NO_REASON
            out += Disagreement(field, rs.associate { it.view to it.value }, reason.ifEmpty { NO_REASON })
        }
        return out
    }
}
