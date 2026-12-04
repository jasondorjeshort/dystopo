package io.github.jasondorjeshort.dystopo.packs

import io.github.jasondorjeshort.dystopo.dem.MergedTerrain
import io.github.jasondorjeshort.dystopo.geo.WebMercator
import kotlin.math.floor

/**
 * ADR 0066's one lookup for what the phone holds here (decision 5), in two parts.
 *
 * **The lookup** (T354, build task 1): [tile] and [point] answer, for one vector or elevation tile ([Role]), what each
 * holding stores there ([Member]: offline maps, downloaded areas' held cells, the tile cache, the world overview), which one
 * serves, which are off (T342), and what the network would add ([Network]). The order is [ORDER]: depth first (decision 1),
 * the map chosen last only the tie between two of equal depth, the outdoors profile ahead for vector tiles, the world overview
 * last. `PackPrecedence.ORDER` and `MergedTerrain.ORDER` are built from the same rule ([depthFirst]), so the tile paths, the
 * terrain read of the sky views and `GET /holdings` rank the maps alike; [pointZoom] is the zoom `MergedTerrain.pointZoom`
 * reads a point at. The network member is reported here, not yet used by any tile path (ADR 0066 build task 2, T356 and
 * T368), and the terrain read keeps it last behind `MergedTerrain`'s `onlineByDepth`, false until T368.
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
        DEM("dem", PackRoleZooms.DEM),
    }

    /** What kind of thing on the phone a [Holding] is; [rank] orders two of equal depth (after the map chosen last). */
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
     * wherever its cells say, the cache); [wholeTiles] it keeps whole upstream tiles at its edges (an OpenFreeMap build).
     */
    class Stored(val minZoom: Int, val maxZoom: Int, val bounds: PackBounds? = null, val wholeTiles: Boolean = false) {
        fun json(): Map<String, Any?> = linkedMapOf("zooms" to listOf(minZoom, maxZoom), "bounds" to bounds?.let { listOf(it.minLon, it.minLat, it.maxLon, it.maxLat) })
    }

    /**
     * One thing on the phone the lookup ranks: [name] (a map's or an area's, `cache`, `world`), [kind], what it stores for each
     * role ([vector], [dem]; null: none of that role), its vector [profile], [chosen] the map chosen last (`POST
     * /packs/activate`: the tie between two of equal depth), [off] switched off (T342: listed, holds nothing), and [cells]
     * whether it holds tile z/x/y of a role exactly (an area's held cells, the cache's entries; null: by [Stored.bounds]).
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
    ) {
        fun stored(role: Role): Stored? = when (role) {
            Role.VECTOR -> vector
            Role.DEM -> dem
        }

        /** The holding as `PackPrecedence` sees one archive (null without a box for [role]). */
        fun coverage(role: Role): PackCoverage? {
            val s = stored(role) ?: return null
            val b = s.bounds ?: return null
            return PackCoverage(name, s.minZoom, s.maxZoom, b, if (role == Role.VECTOR) profile else VectorProfile.UNKNOWN, chosen, s.wholeTiles)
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
     * The lookup's answer for tile [z]/[x]/[y] of [role]: [members], every holding that answers it in [ORDER] (the one that
     * serves flagged), [off] the holdings switched off that would, [network] what the network adds (null with no source set).
     * T360: [shallower], for a vector tile, the maps, areas (on) and the world overview that store only the tile's ancestor, at their stored maximum
     * (MapLibre enlarges a vector source past its stored zooms, so where nothing in [members] serves the tile, the first of
     * these is what the map draws offline); in [ORDER], none serving. Empty for elevation (a map past its depth is a member,
     * [How.SYNTHESISES]).
     */
    class Here(
        val role: Role, val z: Int, val x: Int, val y: Int, val members: List<Member>, val off: List<Holding>, val network: Network?,
        val shallower: List<Member> = emptyList(),
    ) {
        /** The member that answers now: the first that holds all of the tile, else the first that holds part of it; null: none. */
        val serving: Member? get() = members.firstOrNull { it.serves }

        /** The members in the order a reader asks them: the serving one, then the others in [ORDER] (fallbacks where it has no tile). */
        val candidates: List<Member> get() = listOfNotNull(serving) + members.filter { !it.serves }

        fun json(): Map<String, Any?> = linkedMapOf(
            "role" to role.word, "tile" to "$z/$x/$y", "serves" to serving?.holding?.name, "servesKind" to serving?.holding?.kind?.word, "depth" to serving?.depth,
            "members" to members.map { it.json() }, "off" to off.map { it.name }, "network" to network?.json(),
            "shallower" to shallower.map { it.json() }, // T360
        )
    }

    private fun area(b: PackBounds?) = if (b == null) Double.MAX_VALUE else (b.maxLon - b.minLon) * (b.maxLat - b.minLat)

    /**
     * The one ranking rule (ADR 0066 decision 1), for any list of things that hold data: the deeper stored maximum first;
     * at equal depth the one [chosen] last (the map the user picked), then the lower [kind] rank ([Kind.rank]: a map before an
     * area before the cache), then the smaller box ([area]), then the [name]. `PackPrecedence.ORDER` (after the vector
     * profile) and `MergedTerrain.ORDER` (after its online input) are this rule.
     */
    fun <T> depthFirst(depth: (T) -> Int, chosen: (T) -> Boolean, kind: (T) -> Int, area: (T) -> Double, name: (T) -> String): Comparator<T> =
        compareBy({ -depth(it) }, { if (chosen(it)) 0 else 1 }, { kind(it) }, { area(it) }, { name(it) })

    /** The lookup's order of the members of one tile: the world overview last, the outdoors profile ahead (vector), then [depthFirst]. */
    val ORDER: Comparator<Member> = compareBy<Member>(
        { if (it.holding.kind == Kind.OVERVIEW) 1 else 0 },
        { if (it.role == Role.VECTOR) it.holding.profile.rank else 0 },
    ).then(depthFirst({ it.depth }, { it.holding.chosen }, { it.holding.kind.rank }, { area(it.holding.stored(it.role)?.bounds) }, { it.holding.name }))

    /** [h]'s answer for the tile, as if it were on; null where it holds none of it. */
    private fun member(h: Holding, role: Role, z: Int, x: Int, y: Int): Member? {
        val s = h.stored(role) ?: return null
        val cells = h.cells
        if (cells != null) {
            // An area holds its cells at its own zooms; the cache holds what it holds, at any zoom.
            if (h.kind != Kind.CACHE && z !in s.minZoom..s.maxZoom) return null
            return if (cells(role, z, x, y)) Member(h, role, s.maxZoom, How.STORES) else null
        }
        val c = h.coverage(role) ?: return null
        if (!PackPrecedence.overlaps(c, z, x, y, role.zooms)) return null
        val how = when {
            !PackPrecedence.contains(c, z, x, y, role.zooms) -> How.EDGE
            z > s.maxZoom -> How.SYNTHESISES
            else -> How.STORES
        }
        return Member(h, role, s.maxZoom, how)
    }

    /** What the phone holds at tile [z]/[x]/[y] of [role], from [holdings] (off ones included: listed apart), and what [online] adds. */
    fun tile(role: Role, z: Int, x: Int, y: Int, holdings: List<Holding>, online: Online?): Here {
        val ranked = holdings.filter { !it.off }.mapNotNull { member(it, role, z, x, y) }.sortedWith(ORDER)
        val first = ranked.indexOfFirst { it.how != How.EDGE }.takeIf { it >= 0 } ?: if (ranked.isEmpty()) -1 else 0
        val members = ranked.mapIndexed { i, m -> if (i == first) m.serving() else m }
        val off = holdings.filter { it.off && member(it, role, z, x, y) != null }
        val net = online?.let { o ->
            val stored = o.storedMax(role)
            val depth = members.getOrNull(first)?.depth
            val adds = stored?.takeIf { depth == null || it > depth }
            Network(stored, adds, adds != null && depth != null && o.detail, o.allowed, o.detail, o.reason)
        }
        return Here(role, z, x, y, members, off, net, shallower(role, z, x, y, holdings))
    }

    /** T360: [Here.shallower]: the maps, areas (on) and the overview whose vector data stops above [z] and stores the tile's ancestor whole. */
    private fun shallower(role: Role, z: Int, x: Int, y: Int, holdings: List<Holding>): List<Member> {
        if (role != Role.VECTOR) return emptyList()
        return holdings.filter { !it.off && it.kind != Kind.CACHE }.mapNotNull { h ->
            val d = z - (h.vector?.maxZoom ?: return@mapNotNull null)
            if (d <= 0) null else member(h, role, z - d, x shr d, y shr d)?.takeIf { it.how == How.STORES }
        }.sortedWith(ORDER)
    }

    /** [tile] for the tile of zoom [z] holding ([lat], [lon]). */
    fun point(role: Role, lat: Double, lon: Double, z: Int, holdings: List<Holding>, online: Online?): Here {
        val n = 1 shl z
        val x = floor(WebMercator.lonToX(lon, z)).toInt().coerceIn(0, n - 1)
        val y = floor(WebMercator.latToY(lat, z)).toInt().coerceIn(0, n - 1)
        return tile(role, z, x, y, holdings, online)
    }

    /**
     * The zoom a point's elevation is read at, at most [cap] (`MergedTerrain.pointZoom`): the deepest of [inBox] (the maps
     * whose box holds the point), else of [inReach] (whose whole tiles reach it), else [online] (the online source's stored
     * maximum); with [onlineByDepth] the online source counts beside the phone's and the deeper wins (T368 turns it on).
     * Null when nothing answers there.
     */
    fun pointZoom(inBox: List<Int>, inReach: List<Int>, online: Int?, onlineByDepth: Boolean, cap: Int): Int? {
        val phone = inBox.maxOrNull() ?: inReach.maxOrNull()
        val z = if (onlineByDepth) listOfNotNull(phone, online).maxOrNull() else phone ?: online
        return z?.let { minOf(it, cap) }
    }

    /**
     * [pointZoom] over [holdings]: the maps' elevation (the terrain read's sources; areas and the cache are read through the
     * online source) and [online]'s stored elevation maximum.
     */
    fun readZoom(holdings: List<Holding>, online: Online?, lat: Double, lon: Double, cap: Int, onlineByDepth: Boolean = false): Int? {
        val maps = holdings.filter { it.kind == Kind.MAP && !it.off }.mapNotNull { h -> h.dem?.takeIf { it.bounds != null } }
        fun holds(b: PackBounds) = lon >= b.minLon && lon <= b.maxLon && lat >= b.minLat && lat <= b.maxLat
        return pointZoom(
            maps.filter { holds(it.bounds!!) }.map { it.maxZoom },
            maps.filter { holds(MergedTerrain.wholeTileReach(it.bounds!!, it.minZoom)) }.map { it.maxZoom },
            online?.demMaxZoom, onlineByDepth, cap,
        )
    }

    // ---- T430: the source resolver (ADR 0077 decision 3) ----

    /** A kind of member a reader asks, in the order it asks them ([Purpose.from]). */
    enum class From(val word: String) {
        /** The offline maps (packs), deepest first ([ORDER]). */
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
