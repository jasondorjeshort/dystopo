package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.areas.AreaPoint
import io.github.jasondorjeshort.dystopo.areas.TileSet
import io.github.jasondorjeshort.dystopo.geo.LambertAzimuthalEqualArea
import io.github.jasondorjeshort.dystopo.geo.LambertConformalConic
import io.github.jasondorjeshort.dystopo.geo.Utm
import io.github.jasondorjeshort.dystopo.sources.elevation.AustriaEditions
import io.github.jasondorjeshort.dystopo.sources.elevation.AustriaSource
import io.github.jasondorjeshort.dystopo.sources.elevation.CanadaSource
import io.github.jasondorjeshort.dystopo.sources.elevation.NewZealandSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.zip.GZIPInputStream

/*
 * T446c (ADR 0079 item 8): the readers of the sources whose footprint grows. Each mask is the provider's catalogue geometry
 * cut by its country's outline grown by one z10 tile ([Shapes.cutByCountry]; the providers' grids and project outlines
 * reach past the border, their data does not), and each build reports the share of the country the mask covers with the
 * lifecycle the 99 percent rule gives ([Shapes.countryShare]). `hrdem` and `linz` read pinned lists in the app: for them
 * the list stays the truth and the mask is the planner's estimate only (ADR 0079, item 10 as amended).
 */

/** Grid squares and project outlines are cut back to the country grown by this many whole z10 tiles. */
private const val BUFFER_TILES = 1

/** Edge points per side of a projected grid square ([Shapes.projectedSquare]). */
private const val SQUARE_STEPS = 16

private val json = Json { ignoreUnknownKeys = true }

private fun Built.withShare(codes: List<String>, extra: Map<String, Any?>): Built =
    Built(tiles, truth, LinkedHashMap(extra).apply { putAll(Shapes.countryShare(tiles, codes)) })

/**
 * NRCan's HRDEM mosaic from its STAC items: the 2 m collection's item listing (`/items`, paged by its `next` link; about
 * 64 items, one page), since the 2 m mosaic holds every lidar project and the 1 m one fills from it. An item is one 500 km
 * tile of the EPSG:3979 grid, named `i_j-mosaic-2m`; the square is computed from the name on the grid the source reads
 * ([CanadaSource.tileOf]), edges densified, rather than taken from the item's four-corner polygon, whose straight edges in
 * degrees cut a few km off the curved true edge. The tiles reach far into the US; the lidar is Canadian, so the mask is
 * cut by Canada's outline grown by one tile.
 */
object HrdemItems : FootprintReader {
    override val id = "hrdem"
    override val catalogue = "https://datacube.services.geo.ca/stac/api/collections/hrdem-mosaic-2m/items?limit=100"
    override val edges = listOf("garibaldi" to true, "glacier-waterton" to true, "rainier" to false, "pacific" to false)

    val COUNTRY = listOf("CAN")

    /** At most this many item pages. */
    const val MAX_PAGES = 10

    private val ITEM_ID = Regex("(\\d+)_(\\d+)-mosaic-\\d+m")

    override fun fetch(http: CatalogueHttp): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var url: String? = catalogue
        while (url != null) {
            check(out.size < MAX_PAGES) { "HRDEM item listing passed $MAX_PAGES pages" }
            val body = http.get(url)
            out += url to body
            url = nextLink(body.decodeToString())
        }
        return out
    }

    /** The page's `next` link (STAC API item paging), or null on the last page. */
    fun nextLink(page: String): String? = (json.parseToJsonElement(page).jsonObject["links"] as? JsonArray)
        ?.map { it.jsonObject }
        ?.firstOrNull { (it["rel"] as? JsonPrimitive)?.content == "next" }
        ?.let { (it["href"] as JsonPrimitive).content }

    /** The item ids of a page. */
    fun itemIds(page: String): List<String> =
        (json.parseToJsonElement(page).jsonObject["features"] as? JsonArray).orEmpty().mapNotNull { (it.jsonObject["id"] as? JsonPrimitive)?.content }

    /** The tile (i, j) an item id names, or null for another id. */
    fun tile(itemId: String): Pair<Int, Int>? = ITEM_ID.matchEntire(itemId)?.destructured?.let { (i, j) -> i.toInt() to j.toInt() }

    /** Tile (i, j)'s square in degrees: x from (i - 6) x 500 km, y from (j - 3) x 500 km of EPSG:3979. */
    fun square(i: Int, j: Int): List<AreaPoint> {
        val m = CanadaSource.TILE_METERS.toDouble()
        val x0 = (i - 6) * m
        val y0 = (j - 3) * m
        return Shapes.projectedSquare(x0, y0, x0 + m, y0 + m, SQUARE_STEPS) { e, n -> LambertConformalConic.CANADA_ATLAS.inverse(e, n) }
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val ids = parts.flatMap { itemIds(it.decodeToString()) }
        val tiles = ids.mapNotNull { tile(it) }.distinct()
        val polygons = tiles.map { (i, j) -> listOf(square(i, j)) }
        val mask = Shapes.cutByCountry(Shapes.union(polygons, z), COUNTRY, BUFFER_TILES)
        val truth = AllOf(PolygonsTruth(polygons), PolygonTruth(Shapes.countryRings(COUNTRY), null))
        return Built(mask, truth, emptyMap()).withShare(
            COUNTRY, linkedMapOf("pages" to parts.size, "items" to ids.size, "gridTiles" to tiles.size, "skippedItems" to ids.size - ids.count { tile(it) != null }, "bufferTiles" to BUFFER_TILES),
        )
    }
}

/**
 * LINZ's national 1 m DEM from its root catalogue: one GET of `catalog.json` to find the national mosaic's collection
 * among its children, one GET of that collection, whose item links name the NZTopo50 sheets the mosaic holds
 * (`./BX15.json`; a sheet with no lidar has no item). A sheet's 24 by 36 km NZTM rectangle comes from its code on the grid
 * the source reads ([NewZealandSource.sheetCode]). Cut by New Zealand's outline grown by one tile. The alternative, each
 * survey's own collection box, is some 200 more requests for rectangles coarser than a sheet.
 */
object LinzSheets : FootprintReader {
    override val id = "linz"
    override val catalogue = "https://nz-elevation.s3.ap-southeast-2.amazonaws.com/catalog.json"
    override val edges = listOf("aoraki" to true, "taveuni" to false)

    val COUNTRY = listOf("NZL")

    /** The national mosaic's collection, as the root catalogue's child link ends. */
    const val NATIONAL = "new-zealand/new-zealand/dem_1m/2193/collection.json"

    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private val SHEET = Regex("(?:^|/)([A-HJ-NP-Z]{2}\\d{2})\\.json$")

    override fun fetch(http: CatalogueHttp): List<Pair<String, ByteArray>> {
        val root = http.get(catalogue)
        val href = links(root.decodeToString(), "child").firstOrNull { it.endsWith(NATIONAL) }
            ?: error("the root catalogue has no child link ending $NATIONAL")
        val url = URI(catalogue).resolve(href).toString()
        return listOf(catalogue to root, url to http.get(url))
    }

    /** The hrefs of a STAC document's links of relation [rel]. */
    fun links(doc: String, rel: String): List<String> =
        (json.parseToJsonElement(doc).jsonObject["links"] as? JsonArray).orEmpty().map { it.jsonObject }
            .filter { (it["rel"] as? JsonPrimitive)?.content == rel }
            .mapNotNull { (it["href"] as? JsonPrimitive)?.content }

    /** The sheet code an item link names, or null. */
    fun sheet(href: String): String? = SHEET.find(href)?.groupValues?.get(1)

    /** A sheet's NZTM rectangle (west, south, east, north in metres), the inverse of [NewZealandSource.sheetCode]. */
    fun rectangle(code: String): DoubleArray {
        val row = LETTERS.indexOf(code[0]) * LETTERS.length + LETTERS.indexOf(code[1])
        val col = code.substring(2).toInt()
        val west = NewZealandSource.ORIGIN_EASTING + col * NewZealandSource.SHEET_WIDTH.toDouble()
        val north = NewZealandSource.ORIGIN_NORTHING - row * NewZealandSource.SHEET_HEIGHT.toDouble()
        return doubleArrayOf(west, north - NewZealandSource.SHEET_HEIGHT, west + NewZealandSource.SHEET_WIDTH, north)
    }

    /** NZTM2000 to (lat, lon): UTM zone 59 south shifted by 1,100 km of easting and 2 degrees ([NewZealandSource.nztm]'s inverse). */
    fun nztmInverse(easting: Double, northing: Double): Pair<Double, Double> {
        val (lat, lon) = Utm.inverse(easting - 1_100_000.0, northing, 59, north = false)
        return lat to lon + 2.0
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        require(parts.size == 2) { "the LINZ snapshot is the root catalogue and the national collection" }
        val items = links(parts[1].decodeToString(), "item")
        val sheets = items.mapNotNull { sheet(it) }.distinct().sorted()
        val polygons = sheets.map { s -> rectangle(s).let { r -> listOf(Shapes.projectedSquare(r[0], r[1], r[2], r[3], SQUARE_STEPS, ::nztmInverse)) } }
        val mask = Shapes.cutByCountry(Shapes.union(polygons, z), COUNTRY, BUFFER_TILES)
        val truth = AllOf(PolygonsTruth(polygons), PolygonTruth(Shapes.countryRings(COUNTRY), null))
        return Built(mask, truth, emptyMap()).withShare(
            COUNTRY, linkedMapOf("items" to items.size, "sheets" to sheets.size, "skippedItems" to items.size - items.count { sheet(it) != null }, "bufferTiles" to BUFFER_TILES),
        )
    }
}

/**
 * BEV's ALS DTM from its INSPIRE ATOM service feed (one GET, about 2 MB): the edition the source reads
 * ([AustriaEditions.parse]: the newest EVRF2000 edition with at least 50 tiles) and its 50 km squares of EPSG:3035,
 * reprojected with [LambertAzimuthalEqualArea.EUROPE] (the projection the source reads with; edges densified), cut by
 * Austria's outline grown by one tile, since the cells outside Austria are no data.
 */
object BevAtomGrid : FootprintReader {
    override val id = "bev"
    override val catalogue = AustriaEditions.FEED
    override val edges = listOf("grossglockner" to true, "matterhorn" to false)

    val COUNTRY = listOf("AUT")

    override fun fetch(http: CatalogueHttp) = listOf(catalogue to http.get(catalogue))

    /** Tile (north, east index)'s 50 km square in degrees. */
    fun square(n: Int, e: Int): List<AreaPoint> {
        val m = AustriaSource.TILE_METERS.toDouble()
        return Shapes.projectedSquare(e * m, n * m, (e + 1) * m, (n + 1) * m, SQUARE_STEPS) { x, y -> LambertAzimuthalEqualArea.EUROPE.inverse(x, y) }
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val edition = AustriaEditions.parse(parts.single().decodeToString()) ?: error("no usable DTM edition in the feed")
        val tiles = edition.tiles.flatMap { (n, es) -> es.map { n to it } }.sortedWith(compareBy({ it.first }, { it.second }))
        val polygons = tiles.map { (n, e) -> listOf(square(n, e)) }
        val mask = Shapes.cutByCountry(Shapes.union(polygons, z), COUNTRY, BUFFER_TILES)
        val truth = AllOf(PolygonsTruth(polygons), PolygonTruth(Shapes.countryRings(COUNTRY), null))
        return Built(mask, truth, emptyMap()).withShare(
            COUNTRY, linkedMapOf("edition" to edition.id, "gridTiles" to tiles.size, "bufferTiles" to BUFFER_TILES),
        )
    }
}

/**
 * Kartverket's DTM from the height-data metadata service (WFS `wfs.hoyde-hoydedata-metadata`, layer
 * `NHM-prosjektdekning`, one outline per lidar project, about 860): GeoJSON in degrees, gzipped, paged by `startIndex`,
 * [PAGE] features a page. The projects are joined, each rasterised alone (they overlap), and cut by Norway's outline
 * grown by one tile (the source masks every cell beyond the border, `BorderMask.norwayNeighbours`). A snapshot with no
 * project at all falls back to Norway's outline grown by one tile (`fallback` true in the report).
 */
object KartverketProjects : FootprintReader {
    override val id = "kartverket"
    const val PAGE = 500
    const val BASE = "https://wfs.geonorge.no/skwms1/wfs.hoyde-hoydedata-metadata?service=WFS&version=2.0.0&request=GetFeature" +
        "&typeNames=metadata:NHM-prosjektdekning&outputFormat=GEOJSON%2BGZIP&count=$PAGE"
    override val catalogue = "$BASE&startIndex=0"
    override val edges = listOf("galdhopiggen" to true, "svalbard" to false)

    val COUNTRY = listOf("NOR")

    /** At most this many pages (about two today). */
    const val MAX_PAGES = 10

    override fun fetch(http: CatalogueHttp): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        while (true) {
            check(out.size < MAX_PAGES) { "the project layer passed $MAX_PAGES pages" }
            val url = "$BASE&startIndex=${out.size * PAGE}"
            val body = http.get(url)
            out += url to body
            if (features(body).size < PAGE) return out
        }
    }

    /** A page's features (the body gzipped or plain). */
    fun features(body: ByteArray): List<JsonObject> {
        val text = if (body.size > 2 && body[0] == 0x1f.toByte() && body[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(body)).use { it.readBytes() }.decodeToString()
        } else body.decodeToString()
        val root = json.parseToJsonElement(text).jsonObject
        val crs = ((root["crs"] as? JsonObject)?.get("properties") as? JsonObject)?.get("name")?.jsonPrimitive?.content
        require(crs == null || crs.endsWith("4326") || crs.endsWith("CRS84")) { "the project layer came in $crs, not degrees" }
        return (root["features"] as? JsonArray).orEmpty().map { it.jsonObject }
    }

    /** A feature's polygons in degrees (GeoJSON Polygon or MultiPolygon; other geometries none). */
    fun polygons(feature: JsonObject): List<Polygon> {
        val g = feature["geometry"] as? JsonObject ?: return emptyList()
        val coords = g["coordinates"] ?: return emptyList()
        fun ring(e: JsonElement): List<AreaPoint> = e.jsonArray.map { p -> p.jsonArray.let { AreaPoint(it[1].jsonPrimitive.double, it[0].jsonPrimitive.double) } }
        fun polygon(e: JsonElement): Polygon = e.jsonArray.map { ring(it) }
        return when ((g["type"] as? JsonPrimitive)?.content) {
            "Polygon" -> listOf(polygon(coords))
            "MultiPolygon" -> coords.jsonArray.map { polygon(it) }
            else -> emptyList()
        }
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val seen = HashSet<String>()
        var duplicates = 0
        val polygons = ArrayList<Polygon>()
        var features = 0
        for (part in parts) for (f in features(part)) {
            val key = ((f["properties"] as? JsonObject)?.get("OBJECTID") as? JsonPrimitive)?.content ?: (f["id"] as? JsonPrimitive)?.content
            if (key != null && !seen.add(key)) { duplicates++; continue }
            features++
            polygons += polygons(f)
        }
        polygons.forEach { p -> p.forEach { r -> r.forEach { pt -> require(pt.lon in -10.0..35.0 && pt.lat in 57.0..82.0) { "a project vertex at ${pt.lat}, ${pt.lon} is far from Norway (axis order?)" } } } }
        val fallback = polygons.isEmpty()
        val outline = Shapes.countryRings(COUNTRY)
        val mask: TileSet = if (fallback) {
            FootprintRaster.buffer(Shapes.countryMask(COUNTRY, z), BUFFER_TILES)
        } else {
            Shapes.cutByCountry(Shapes.union(polygons, z), COUNTRY, BUFFER_TILES)
        }
        val truth = if (fallback) PolygonTruth(outline, null) else AllOf(PolygonsTruth(polygons), PolygonTruth(outline, null))
        return Built(mask, truth, emptyMap()).withShare(
            COUNTRY, linkedMapOf("pages" to parts.size, "projects" to features, "polygons" to polygons.size, "duplicates" to duplicates, "fallback" to fallback, "bufferTiles" to BUFFER_TILES),
        )
    }
}
