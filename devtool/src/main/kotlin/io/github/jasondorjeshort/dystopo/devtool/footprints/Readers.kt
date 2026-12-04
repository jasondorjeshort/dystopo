package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson
import java.net.URLEncoder

/**
 * T446: the readers by mask id: the three sources whose footprint is fixed, then T446c's growing sources
 * (`GrowingReaders.kt`). The US 1 m lidar has none: its one catalogue with extents (WESM) is a geopackage of some 2.5 GB.
 */
object FootprintReaders {
    val all: List<FootprintReader> = listOf(CopernicusTileList, ThreeDepPrefixes, SwissAltiCollection, BevAtomGrid, KartverketProjects, HrdemItems, LinzSheets)

    fun byId(id: String): FootprintReader? = all.firstOrNull { it.id == id }
}

/**
 * Copernicus GLO-30 from the bucket's tile list (one GET of `tileList.txt`, one line per published tile,
 * `Copernicus_DSM_COG_10_N46_00_E007_00_DEM`, named by the south-west corner). Each listed one-degree cell is a box;
 * a line of another form is counted (`skippedLines`), not read.
 */
object CopernicusTileList : FootprintReader {
    override val id = "copernicus"
    override val catalogue = "https://copernicus-dem-30m.s3.amazonaws.com/tileList.txt"
    override val edges = listOf("taveuni" to true, "fiordland" to true, "svalbard" to true, "pacific" to false)

    private val NAME = Regex("Copernicus_DSM_COG_10_([NS])(\\d{2})_00_([EW])(\\d{3})_00_DEM")

    override fun fetch(http: CatalogueHttp) = listOf(catalogue to http.get(catalogue))

    /** The cells of the list, by their south-west corner. */
    fun cells(text: String): Pair<List<DegreeBox>, Int> {
        val cells = ArrayList<DegreeBox>()
        var skipped = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = NAME.matchEntire(line)
            if (m == null) { skipped++; continue }
            val (ns, lat, ew, lon) = m.destructured
            val south = (if (ns == "N") 1 else -1) * lat.toInt()
            val west = (if (ew == "E") 1 else -1) * lon.toInt()
            cells += DegreeBox(west.toDouble(), south.toDouble(), west + 1.0, south + 1.0)
        }
        return cells to skipped
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val (cells, skipped) = cells(parts.single().decodeToString())
        return Built(FootprintRaster.boxes(cells, z), CellTruth(cells), linkedMapOf("cells" to cells.size, "skippedLines" to skipped))
    }
}

/**
 * USGS 3DEP 1/3 arc-second from a delimited listing of its bucket's one-degree prefixes (S3 ListObjectsV2 with
 * `delimiter=/`: one `CommonPrefixes` entry per cell folder, `.../current/n47w122/`, named by the north-west corner;
 * paged by the API's continuation token, 1,000 prefixes a page). A prefix of another form is counted, not read.
 */
object ThreeDepPrefixes : FootprintReader {
    override val id = "3dep"
    const val PREFIX = "StagedProducts/Elevation/13/TIFF/current/"
    override val catalogue = "https://prd-tnm.s3.amazonaws.com/?list-type=2&prefix=$PREFIX&delimiter=/"
    override val edges = listOf("rainier" to true, "glacier-waterton" to true, "mauna-kea" to true, "denali" to true, "pacific" to false)

    /** At most this many pages; the listing is about 1,200 prefixes, two pages. */
    const val MAX_PAGES = 10

    private val PREFIX_TAG = Regex("<Prefix>([^<]*)</Prefix>")
    private val COMMON = Regex("<CommonPrefixes>(.*?)</CommonPrefixes>", RegexOption.DOT_MATCHES_ALL)
    private val TOKEN = Regex("<NextContinuationToken>([^<]*)</NextContinuationToken>")
    private val CELL = Regex("([ns])(\\d{1,2})([ew])(\\d{1,3})")

    override fun fetch(http: CatalogueHttp): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var url: String? = catalogue
        while (url != null) {
            check(out.size < MAX_PAGES) { "3DEP listing passed $MAX_PAGES pages" }
            val body = http.get(url)
            out += url to body
            val token = nextToken(body.decodeToString())
            url = token?.let { catalogue + "&continuation-token=" + URLEncoder.encode(it, Charsets.UTF_8) }
        }
        return out
    }

    /** The page's continuation token when it says it is truncated, else null. */
    fun nextToken(xml: String): String? =
        if ("<IsTruncated>true</IsTruncated>" in xml) TOKEN.find(xml)?.groupValues?.get(1)?.replace("&amp;", "&") else null

    /** The cell folder names of one page (`n47w122`). */
    fun prefixes(xml: String): List<String> = COMMON.findAll(xml).mapNotNull { c ->
        PREFIX_TAG.find(c.groupValues[1])?.groupValues?.get(1)?.removePrefix(PREFIX)?.trimEnd('/')
    }.toList()

    /** A cell name's box (`n47w122` is 46 to 47 N, 122 to 121 W), or null for another name. */
    fun cell(name: String): DegreeBox? {
        val m = CELL.matchEntire(name) ?: return null
        val (ns, lat, ew, lon) = m.destructured
        val north = (if (ns == "n") 1 else -1) * lat.toInt()
        val west = (if (ew == "e") 1 else -1) * lon.toInt()
        return DegreeBox(west.toDouble(), north - 1.0, west + 1.0, north.toDouble())
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val names = parts.flatMap { prefixes(it.decodeToString()) }
        val cells = names.mapNotNull { cell(it) }
        val tiles = FootprintRaster.boxes(cells, z)
        return Built(
            tiles, CellTruth(cells),
            linkedMapOf("pages" to parts.size, "prefixes" to names.size, "cells" to cells.size, "skippedPrefixes" to names.size - cells.size) +
                Shapes.countryShare(tiles, listOf("USA")), // T446c: the fixed rule's share
        )
    }
}

/**
 * swissALTI3D from its STAC collection document (one GET; no item crawl, the provider asks for fair use): the
 * collection's spatial extent cuts the outlines of Switzerland and Liechtenstein the app ships (`Countries`, Natural
 * Earth 1:50m, `CHE` and `LIE`) grown by one z10 tile ([FootprintRaster.buffer]), since tiles straddling the border are
 * filled across the whole kilometre and the outline is generalised.
 */
object SwissAltiCollection : FootprintReader {
    override val id = "swissalti3d"
    override val catalogue = "https://data.geo.admin.ch/api/stac/v0.9/collections/ch.swisstopo.swissalti3d"
    override val edges = listOf("matterhorn" to true, "jungfrau" to true, "cell-corner-46n8e" to true, "grossglockner" to false)

    /** The countries whose outlines bound the source. */
    val COUNTRIES = listOf("CHE", "LIE")

    /** Whole z10 tiles of buffer around the outlines. */
    const val BUFFER_TILES = 1

    override fun fetch(http: CatalogueHttp) = listOf(catalogue to http.get(catalogue))

    /** The collection's first spatial extent box (`extent.spatial.bbox[0]`). */
    fun extent(json: String): DegreeBox {
        val root = MiniJson.parseObject(json)
        val spatial = (root["extent"] as Map<*, *>)["spatial"] as Map<*, *>
        val b = ((spatial["bbox"] as List<*>)[0] as List<*>).map { (it as Number).toDouble() }
        require(b.size == 4) { "the collection's bbox is west, south, east, north" }
        return DegreeBox(b[0], b[1], b[2], b[3])
    }

    override fun build(parts: List<ByteArray>, z: Int): Built {
        val box = extent(parts.single().decodeToString())
        val rings = COUNTRIES.flatMap { code -> (Countries.byCode(code) ?: error("no bundled country $code")).rings }
        val outline = FootprintRaster.polygons(rings, z)
        val tiles = FootprintRaster.clip(FootprintRaster.buffer(outline, BUFFER_TILES), box)
        return Built(
            tiles, PolygonTruth(rings, box),
            linkedMapOf("extent" to listOf(box.west, box.south, box.east, box.north), "outlineTiles" to outline.size, "bufferTiles" to BUFFER_TILES) +
                Shapes.countryShare(tiles, COUNTRIES), // T446c: the fixed rule's share
        )
    }
}
