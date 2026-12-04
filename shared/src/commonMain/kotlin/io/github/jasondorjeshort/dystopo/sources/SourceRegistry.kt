package io.github.jasondorjeshort.dystopo.sources

import io.github.jasondorjeshort.dystopo.pmtiles.MiniJson

/** What role a data source plays. */
enum class SourceKind(val json: String) {
    DEM("dem"),
    GEOID("geoid"),

    /** Inputs to the OSM vector tile build (OSM itself, OSM-derived aux data, Natural Earth, the schema). */
    OSM("osm"),
    OVERLAY("overlay"),
    FONT("font"),

    /** T160: live readings the app uses, not map data (weather station pressure for the readout's barometer). */
    WEATHER("weather"),

    /** T311: the Flights layer's data: live aircraft positions, call-sign routes and airports. */
    AIRCRAFT("aircraft");

    companion object {
        fun parse(s: String): SourceKind? = entries.firstOrNull { it.json == s }
    }
}

/** Where a source has data. [bbox] is west, south, east, north in degrees, when a box is meaningful. */
data class Coverage(val summary: String, val bbox: List<Double>?)

/**
 * T446 (ADR 0079 item 8 as amended 2026-12-03): one product of an elevation source, such as swissALTI3D's 2 m and 0.5 m
 * models. [resolutionM] is the native ground resolution in metres; [footprint] the id of the shipped z10 mask
 * ([Footprints], `resources/footprints/<id>.txt`) that says where the product has data, null while it has none.
 */
data class DemProduct(val id: String, val resolutionM: Double, val footprint: String?)

/**
 * T446: the fields every `dem` entry of the registry carries beside the common ones (ADR 0079 item 8 as amended;
 * the meanings: `docs/PLANNING.md` › Licensing). Nothing reads them for ranking or gating yet (T446b).
 *
 * - [type]: [TYPES], `dtm` bare earth or `dsm` a surface model with canopy and buildings.
 * - [capturedFrom], [capturedTo]: the capture range as years (`YYYY`); a null [capturedFrom] is not stated (a mosaic of
 *   many dates), a null [capturedTo] means the provider is still capturing.
 * - [verticalDatumId]: the heights' vertical CRS as `EPSG:<code>` (the free text stays `verticalDatum`); null when mixed.
 * - [geoids]: the registry ids of the geoid grids that tie the heights' datum to the ellipsoid (the JSON key `geoid`, a
 *   string or a list; the reader goes through them and `egm2008` to EGM2008; Copernicus's is `egm2008` itself).
 * - [accuracyM]: the provider's stated vertical accuracy in metres, where it states one (its own statistic).
 * - [access]: [ACCESS], how its files are found: a `catalogue` (STAC), fixed `tile-names`, a `search-api` per box, or a
 *   `coverage-service` that cuts any box (a WCS).
 * - [lifecycle]: [LIFECYCLES]; `fixed` only when the footprint covers at least 99 percent of the source's country (or is
 *   the provider's own complete tile list), so a fixed source has a footprint on every product; otherwise `ongoing`.
 */
data class DemFields(
    val type: String,
    val products: List<DemProduct>,
    val capturedFrom: String?,
    val capturedTo: String?,
    val verticalDatumId: String?,
    val geoids: List<String>,
    val accuracyM: Double?,
    val access: String,
    val lifecycle: String,
) {
    companion object {
        val TYPES = listOf("dtm", "dsm")
        val ACCESS = listOf("catalogue", "tile-names", "search-api", "coverage-service")
        val LIFECYCLES = listOf("fixed", "ongoing")
    }
}

/** One entry of the data source registry (docs/PLANNING.md › Licensing, hard rule 4). */
data class DataSource(
    val id: String,
    val name: String,
    val kind: SourceKind,
    val provider: String,
    val coverage: Coverage,
    val resolution: String,
    /** For DEMs and geoids: the vertical datum heights are given in. */
    val verticalDatum: String?,
    /** SPDX license id, or `LicenseRef-*` where SPDX has none. */
    val license: String,
    val licenseName: String,
    val licenseUrl: String,
    /** Required credit, plain text. */
    val attribution: String,
    /** Required credit, HTML (what MapLibre shows). */
    val attributionHtml: String,
    val allowedUses: String,
    /** Download URL or URL template (`{z}/{x}/{y}`, `{cell}`...). */
    val url: String,
    val updateCadence: String,
    val notes: String,
    /** T446: the elevation fields of a `dem` entry (ADR 0079 item 8); null for every other kind. */
    val dem: DemFields? = null,
    /** The entry as parsed, for re-encoding (e.g. `devtool sources`). */
    val raw: Map<String, Any?>,
)

/**
 * The data source registry: every elevation, geoid and OSM source with its license and required
 * attribution. Outputs take their credits from here ([attribution], [attributionHtml]) rather than
 * hard-coding them. The built-in registry is `sources.json` in shared's commonMain resources.
 */
class SourceRegistry(val sources: List<DataSource>) {
    private val byId: Map<String, DataSource> = sources.associateBy { it.id }

    init {
        val problems = validate(sources)
        require(problems.isEmpty()) { "invalid source registry: ${problems.joinToString("; ")}" }
    }

    val ids: List<String> get() = sources.map { it.id }

    operator fun get(id: String): DataSource? = byId[id]

    operator fun contains(id: String): Boolean = id in byId

    fun getValue(id: String): DataSource =
        byId[id] ?: throw IllegalArgumentException("unknown data source '$id'; known: ${ids.joinToString()}")

    /** [ids] deduplicated, in registry order (a stable order regardless of how callers collected them). Unknown ids throw. */
    fun ordered(ids: Collection<String>): List<String> {
        ids.forEach { getValue(it) }
        val wanted = ids.toSet()
        return sources.map { it.id }.filter { it in wanted }
    }

    /**
     * Plain-text credit for a set of sources: each source's attribution once, in registry order,
     * joined with spaces. Sources that share identical text (OSM and OSM-derived data) appear once.
     */
    fun attribution(ids: Collection<String>): String = compose(ids) { it.attribution }

    /** HTML credit for a set of sources; same order and deduplication as [attribution]. */
    fun attributionHtml(ids: Collection<String>): String = compose(ids) { it.attributionHtml }

    private fun compose(ids: Collection<String>, text: (DataSource) -> String): String =
        ordered(ids).map { text(getValue(it)) }.distinct().joinToString(" ")

    companion object {
        /** The registry shipped with the app, parsed and validated once. */
        val builtIn: SourceRegistry by lazy { parse(SourcesJson.TEXT) }

        /** Parses registry JSON (`{"sources": [...]}`); throws [IllegalArgumentException] listing every problem found. */
        fun parse(json: String): SourceRegistry {
            val root = MiniJson.parseObject(json)
            val list = root["sources"] as? List<*> ?: throw IllegalArgumentException("registry has no \"sources\" array")
            val problems = ArrayList<String>()
            val sources = list.mapIndexedNotNull { i, item ->
                @Suppress("UNCHECKED_CAST")
                val m = item as? Map<String, Any?>
                if (m == null) {
                    problems += "sources[$i] is not an object"
                    return@mapIndexedNotNull null
                }
                val label = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: "sources[$i]"
                fun str(key: String): String {
                    val v = m[key]
                    if (v != null && v !is String) problems += "$label: \"$key\" is not a string"
                    return v as? String ?: ""
                }
                val kindText = str("kind")
                val kind = SourceKind.parse(kindText)
                if (kind == null) problems += "$label: unknown kind '$kindText' (expected ${SourceKind.entries.joinToString(" | ") { it.json }})"
                @Suppress("UNCHECKED_CAST")
                val cov = m["coverage"] as? Map<String, Any?>
                if (cov == null) problems += "$label: missing coverage"
                val bbox = (cov?.get("bbox") as? List<*>)?.map { (it as? Number)?.toDouble() ?: Double.NaN }
                DataSource(
                    id = str("id"),
                    name = str("name"),
                    kind = kind ?: SourceKind.OVERLAY,
                    provider = str("provider"),
                    coverage = Coverage((cov?.get("summary") as? String).orEmpty(), bbox),
                    resolution = str("resolution"),
                    verticalDatum = (m["verticalDatum"] as? String)?.takeIf { it.isNotBlank() },
                    license = str("license"),
                    licenseName = str("licenseName"),
                    licenseUrl = str("licenseUrl"),
                    attribution = str("attribution"),
                    attributionHtml = str("attributionHtml"),
                    allowedUses = str("allowedUses"),
                    url = str("url"),
                    updateCadence = str("updateCadence"),
                    notes = str("notes"),
                    dem = if (kind == SourceKind.DEM) demFields(m, label, problems) else null,
                    raw = m,
                )
            }
            require(problems.isEmpty()) { "invalid source registry: ${problems.joinToString("; ")}" }
            return SourceRegistry(sources)
        }

        private val YEAR = Regex("[0-9]{4}")
        private val EPSG = Regex("EPSG:[0-9]+")

        /** T446: a `dem` entry's own fields ([DemFields]); a field of the wrong type is a problem, a missing one is left to [validate]. */
        private fun demFields(m: Map<String, Any?>, label: String, problems: MutableList<String>): DemFields {
            fun text(key: String, from: Map<*, *> = m, where: String = label): String? {
                val v = from[key]
                if (v != null && v !is String) problems += "$where: \"$key\" is not a string"
                return (v as? String)?.takeIf { it.isNotBlank() }
            }
            fun number(key: String, from: Map<*, *> = m, where: String = label): Double? {
                val v = from[key]
                if (v != null && v !is Number) problems += "$where: \"$key\" is not a number"
                return (v as? Number)?.toDouble()
            }
            val products = when (val p = m["products"]) {
                null -> emptyList()
                is List<*> -> p.mapIndexedNotNull { i, item ->
                    val o = item as? Map<*, *>
                    if (o == null) { problems += "$label: products[$i] is not an object"; return@mapIndexedNotNull null }
                    val where = "$label products[$i]"
                    DemProduct(text("id", o, where).orEmpty(), number("resolutionM", o, where) ?: Double.NaN, text("footprint", o, where))
                }
                else -> { problems += "$label: \"products\" is not a list"; emptyList() }
            }
            val captured = m["captured"] as? Map<*, *>
            if (m["captured"] != null && captured == null) problems += "$label: \"captured\" is not an object"
            val geoids = when (val g = m["geoid"]) {
                null -> emptyList()
                is String -> listOf(g)
                is List<*> -> g.map { it as? String ?: "".also { problems += "$label: \"geoid\" holds a non-string" } }
                else -> { problems += "$label: \"geoid\" is not a string or a list"; emptyList() }
            }
            return DemFields(
                type = text("type").orEmpty(),
                products = products,
                capturedFrom = captured?.let { text("from", it, "$label captured") },
                capturedTo = captured?.let { text("to", it, "$label captured") },
                verticalDatumId = text("verticalDatumId"),
                geoids = geoids,
                accuracyM = number("accuracyM"),
                access = text("access").orEmpty(),
                lifecycle = text("lifecycle").orEmpty(),
            )
        }

        /** T446: every problem with a `dem` entry's own fields; [geoidIds] are the registry's geoid entries. */
        private fun demProblems(label: String, d: DemFields, geoidIds: Set<String>): List<String> {
            val problems = ArrayList<String>()
            if (d.type !in DemFields.TYPES) problems += "$label: type must be ${DemFields.TYPES.joinToString(" | ")}"
            if (d.access !in DemFields.ACCESS) problems += "$label: access must be ${DemFields.ACCESS.joinToString(" | ")}"
            if (d.lifecycle !in DemFields.LIFECYCLES) problems += "$label: lifecycle must be ${DemFields.LIFECYCLES.joinToString(" | ")}"
            if (d.products.isEmpty()) problems += "$label: a DEM lists its products"
            d.products.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { problems += "$label: duplicate product '$it'" }
            for (p in d.products) {
                if (p.id.isBlank()) problems += "$label: a product has no id"
                if (!(p.resolutionM > 0)) problems += "$label: product '${p.id}' needs resolutionM above 0"
                if (d.lifecycle == "fixed" && p.footprint == null) problems += "$label: fixed, but product '${p.id}' has no footprint"
                if (p.footprint != null && !Regex("[a-z0-9][a-z0-9-]*").matches(p.footprint)) problems += "$label: footprint '${p.footprint}' is not an id"
            }
            for ((k, v) in listOf("from" to d.capturedFrom, "to" to d.capturedTo)) {
                if (v != null && !YEAR.matches(v)) problems += "$label: captured.$k must be a year (YYYY)"
            }
            if (d.capturedFrom != null && d.capturedTo != null && YEAR.matches(d.capturedFrom) && YEAR.matches(d.capturedTo) &&
                d.capturedFrom > d.capturedTo
            ) problems += "$label: captured.from is after captured.to"
            d.verticalDatumId?.let { if (!EPSG.matches(it)) problems += "$label: verticalDatumId must be EPSG:<code>" }
            d.geoids.filter { it !in geoidIds }.forEach { problems += "$label: geoid '$it' is not a geoid entry of the registry" }
            d.accuracyM?.let { if (!(it > 0)) problems += "$label: accuracyM must be above 0" }
            return problems
        }

        private val SPDX_ID = Regex("[A-Za-z0-9.+-]+")
        private val SPDX_OPERATORS = setOf("AND", "OR", "WITH")

        /**
         * True for an SPDX-style license id (`ODbL-1.0`, `LicenseRef-Foo`) or a license expression
         * combining ids with `AND`, `OR` and `WITH` (upper case, as SPDX requires) and parentheses,
         * e.g. `BSD-3-Clause AND CC-BY-4.0` or `(MIT OR Apache-2.0) AND CC0-1.0`.
         */
        fun isSpdxExpression(text: String): Boolean {
            val tokens = text.replace("(", " ( ").replace(")", " ) ").trim().split(Regex("\\s+"))
            var depth = 0
            var expectOperand = true
            for (t in tokens) {
                when {
                    t == "(" -> { if (!expectOperand) return false; depth++ }
                    t == ")" -> { if (expectOperand || depth == 0) return false; depth-- }
                    t in SPDX_OPERATORS -> { if (expectOperand) return false; expectOperand = true }
                    SPDX_ID.matches(t) && t.uppercase() !in SPDX_OPERATORS -> { if (!expectOperand) return false; expectOperand = false }
                    else -> return false
                }
            }
            return depth == 0 && !expectOperand
        }

        /** Every problem with [sources]; empty when the registry is valid. */
        fun validate(sources: List<DataSource>): List<String> {
            val problems = ArrayList<String>()
            sources.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { problems += "duplicate id '$it'" }
            val geoidIds = sources.filter { it.kind == SourceKind.GEOID }.map { it.id }.toSet()
            for (s in sources) {
                val label = s.id.ifBlank { "(blank id)" }
                if (s.id.isBlank()) problems += "a source has a blank id"
                else if (!Regex("[a-z0-9][a-z0-9-]*").matches(s.id)) problems += "$label: id must be lowercase letters, digits and '-'"
                fun need(field: String, value: String) {
                    if (value.isBlank()) problems += "$label: empty $field"
                }
                need("name", s.name)
                need("provider", s.provider)
                need("coverage summary", s.coverage.summary)
                need("license", s.license)
                need("licenseName", s.licenseName)
                need("licenseUrl", s.licenseUrl)
                need("attribution", s.attribution)
                need("attributionHtml", s.attributionHtml)
                need("url", s.url)
                need("updateCadence", s.updateCadence)
                if (s.license.isNotBlank() && !isSpdxExpression(s.license)) {
                    problems += "$label: license '${s.license}' is not an SPDX-style id or expression"
                }
                if (s.kind == SourceKind.DEM && s.verticalDatum == null) problems += "$label: DEM without verticalDatum"
                if (s.kind == SourceKind.DEM) {
                    if (s.dem == null) problems += "$label: DEM without its elevation fields" else problems += demProblems(label, s.dem, geoidIds)
                }
                s.coverage.bbox?.let { b ->
                    val ok = b.size == 4 && b.none { it.isNaN() } && b[0] < b[2] && b[1] < b[3] &&
                        b[0] >= -180 && b[2] <= 180 && b[1] >= -90 && b[3] <= 90
                    if (!ok) problems += "$label: bbox must be [west, south, east, north] in degrees"
                }
            }
            return problems
        }
    }
}
