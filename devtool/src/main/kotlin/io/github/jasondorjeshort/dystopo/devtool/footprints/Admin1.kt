package io.github.jasondorjeshort.dystopo.devtool.footprints

import io.github.jasondorjeshort.dystopo.devtool.CountriesCommand
import java.io.File
import java.sql.DriverManager
import java.util.zip.ZipFile

/**
 * T447: Natural Earth's admin 1 states and provinces at 1:10m (public domain), read from the
 * `natural_earth_vector.sqlite.zip` that Planetiler downloads into `<cache>/planetiler/` (the registry's `natural-earth`
 * file, the same input and JDBC driver as `devtool countries --build`; no request of its own). The geometry is
 * Natural Earth's WKB, read by [CountriesCommand.wkbPolygons].
 */
object NaturalEarthAdmin1 {
    const val TABLE = "ne_10m_admin_1_states_provinces"

    /** One row: `adm1_code`, `iso_3166_2` (null when empty), `name`, `type_en`, `adm0_a3`, and its polygons. */
    class Row(val adm1: String, val iso: String?, val name: String, val type: String, val country: String, val polygons: List<Polygon>)

    /** The rows and the package's `VERSION` (null when the input is a bare `.sqlite`). */
    class Table(val version: String?, val rows: List<Row>)

    /** The default input: the Natural Earth package in the cache, as `devtool countries --build` reads it. */
    fun defaultInput(cacheRoot: File): File = File(cacheRoot, "planetiler/natural_earth_vector.sqlite.zip")

    /** Reads [TABLE] from [source], the package's `.zip` (the database is copied to a temporary file and removed) or a `.sqlite`. */
    fun read(source: File): Table {
        require(source.isFile) { "no $source (any tilebuild run downloads it into the cache's planetiler folder)" }
        var tmp: File? = null
        var version: String? = null
        val db = if (source.name.endsWith(".zip")) {
            val t = File.createTempFile("natural_earth", ".sqlite")
            tmp = t
            ZipFile(source).use { z ->
                version = z.entries().asSequence().firstOrNull { it.name.endsWith("/VERSION") || it.name == "VERSION" }
                    ?.let { e -> z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8).trim() } }
                val entry = z.entries().asSequence().firstOrNull { it.name.endsWith(".sqlite") } ?: error("no .sqlite in $source")
                z.getInputStream(entry).use { input -> t.outputStream().use { input.copyTo(it) } }
            }
            t
        } else {
            source
        }
        val rows = ArrayList<Row>()
        try {
            DriverManager.getConnection("jdbc:sqlite:" + db.absolutePath.replace('\\', '/')).use { c ->
                c.createStatement().use { st ->
                    val rs = st.executeQuery("SELECT adm1_code, iso_3166_2, name, type_en, adm0_a3, GEOMETRY FROM $TABLE ORDER BY adm1_code")
                    while (rs.next()) {
                        rows += Row(
                            adm1 = rs.getString(1), iso = rs.getString(2)?.trim()?.ifEmpty { null }, name = rs.getString(3)?.trim().orEmpty(),
                            type = rs.getString(4)?.trim().orEmpty(), country = rs.getString(5), polygons = CountriesCommand.wkbPolygons(rs.getBytes(6)),
                        )
                    }
                }
            }
        } finally {
            tmp?.delete()
        }
        return Table(version, rows)
    }

    private val ISO = Regex("[A-Z]{2}-[A-Z0-9]{1,3}")

    /**
     * Each row's region id (`Region.id`'s KDoc in shared): `iso_3166_2` when well formed and carried by no other row of
     * [rows] (the whole table), else `adm1_code`.
     */
    fun ids(rows: List<Row>): Map<Row, String> {
        val counts = rows.mapNotNull { it.iso }.groupingBy { it }.eachCount()
        return rows.associateWith { r -> r.iso?.takeIf { ISO.matches(it) && counts[it] == 1 } ?: r.adm1 }
    }
}
