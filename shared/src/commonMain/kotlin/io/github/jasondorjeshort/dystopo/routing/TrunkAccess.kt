package io.github.jasondorjeshort.dystopo.routing

/**
 * T525 (idea 2026-12-10, its Plan item 1): where a trunk road is closed to bikes and walkers by default, from a
 * hand-written table of coarse boxes for the countries whose OpenStreetMap access default for `highway=trunk` is `no` for
 * both: France, Belgium, Austria, Hungary, Croatia and Denmark (the bike-weights survey, finding 2026-12-11, and the
 * owner's Plan). Written from public geography (no dataset or code copied, so no registry entry, as for [DrivingSides]).
 * Anywhere no box covers reads open, OSM's default in the US and most of the world. The graph carries no per-road
 * `bicycle` or `foot` tag yet (a later data pass), so a trunk tagged otherwise is treated as its country's default.
 *
 * **Reading.** A point inside any [OPEN] box (an exception: an open neighbour a coarse closed box would otherwise
 * swallow) is open; else inside any [CLOSED] box, closed; else open. Boxes are inclusive and in degrees.
 *
 * **Where it is asked.** [CostModel.weight] and [CostModel.closedHere], per trunk edge, at the edge's `from` node: the
 * search, the component labels the graph builder writes ([RoutingGraph.footComponent]) and the avoided check all read the
 * same answer for the same edge, and a route that crosses a border prices each side's trunk by its own country. Only
 * trunk edges ask, and a point outside [ENVELOPE] answers at once.
 *
 * **Accuracy.** Islands and coasts are boxed with sea to spare. Land borders are cut by box edges, so the answer is
 * wrong in a band along them, mostly on the open side (a closed country's trunk read as open): about 1 to 5 km along
 * France's borders with Spain, Andorra, Italy, Switzerland (Geneva, the Jura, Basel), Germany (the Rhine, the Saar) and
 * Luxembourg, along Belgium's with the Netherlands and Germany, Denmark's with Germany, Hungary's with Slovakia,
 * Ukraine, Romania and Serbia, and Croatia's with Slovenia, Bosnia and Herzegovina, Serbia and Montenegro; about 5 to
 * 15 km along Austria's with the Czech Republic, Germany (the Allgaeu, Berchtesgaden, the Inn), Slovakia (the March)
 * and Slovenia (the Mur), at Arlon, and in Belgian Limburg east of 5.72 degrees. Read as closed in a neighbour (each
 * under about 2 km): Behobia by Irun, the edge of Aachen, Eijsden by Maastricht, Holnis by Flensburg, Patince across
 * the Danube from Komarom. The pairs of closed countries (France and Belgium, Austria and Hungary, Hungary and Croatia)
 * need no border between them. The test (`TrunkAccessTest`) holds public points on each side of each border.
 */
object TrunkAccess {
    /** One box: [closed] from [south] to [north] and from [west] to [east] (degrees, inclusive, [west] <= [east]). */
    class Box(val name: String, val closed: Boolean, val south: Double, val west: Double, val north: Double, val east: Double) {
        fun contains(lat: Double, lon: Double): Boolean = lat in south..north && lon in west..east
    }

    private fun c(name: String, s: Double, w: Double, n: Double, e: Double) = Box(name, true, s, w, n, e)
    private fun o(name: String, s: Double, w: Double, n: Double, e: Double) = Box(name, false, s, w, n, e)

    /** Open neighbours cut out of the [CLOSED] boxes. */
    val OPEN: List<Box> = listOf(
        o("Monaco", 43.72, 7.405, 43.755, 7.44),
        o("Netherlands, Maastricht", 50.8, 5.675, 50.9, 5.72),
    )

    /** The countries whose trunk roads are closed to bikes and walkers by default. */
    val CLOSED: List<Box> = listOf(
        // France (with Belgium where they meet; both closed)
        c("France, Brittany and the Atlantic coast", 46.2, -5.2, 48.95, -1.77),
        c("France, the Cotentin", 48.95, -1.97, 49.75, -1.77),
        c("France, the west and the centre", 43.3, -1.785, 49.95, 2.6),
        c("France, Picardy and Calais", 49.9, 1.2, 51.1, 2.6),
        c("France, the centre and the north-east, and Belgium", 42.43, 2.6, 51.26, 5.72),
        c("France, the Basque hills", 43.05, -1.4, 43.3, -0.6),
        c("France, Bearn to the Comminges", 42.85, -0.6, 43.3, 1.42),
        c("France, the Ariege", 42.67, 1.42, 43.3, 2.6),
        c("France, the Cerdagne and the Capcir", 42.49, 1.79, 42.67, 2.6),
        c("France, the Vallespir", 42.43, 2.05, 42.49, 2.6),
        c("France, Lorraine", 47.5, 5.72, 49.43, 6.55),
        c("France, Longwy", 49.43, 5.72, 49.55, 5.81),
        c("France, the Moselle and Alsace north", 47.5, 6.55, 49.15, 7.4),
        c("France, Alsace", 48.3, 7.4, 49.03, 7.79),
        c("France, Wissembourg and the Rhine", 48.78, 7.79, 49.045, 8.1),
        c("France, upper Alsace", 47.55, 7.4, 48.3, 7.56),
        c("France, Franche-Comte", 46.85, 5.72, 47.5, 6.43),
        c("France, the upper Doubs", 47.05, 6.43, 47.5, 6.7),
        c("France, the Doubs above Switzerland", 47.25, 6.7, 47.5, 6.86),
        c("France, Beaucourt", 47.45, 6.86, 47.5, 6.97),
        c("France, the Jura", 46.6, 5.72, 46.85, 6.2),
        c("France, the Haut-Jura", 46.38, 5.72, 46.6, 6.05),
        c("France, the Pays de Gex", 46.25, 5.72, 46.38, 6.08),
        c("France, west of Geneva", 46.14, 5.72, 46.25, 5.96),
        c("France, Savoie and Haute-Savoie", 45.86, 5.72, 46.14, 6.8),
        c("France, Annemasse", 46.14, 6.225, 46.2, 6.8),
        c("France, the Chablais", 46.2, 6.31, 46.33, 6.8),
        c("France, the Lake Geneva shore", 46.33, 6.3, 46.41, 6.8),
        c("France, Chamonix", 45.86, 6.8, 46.05, 6.99),
        c("France, below the Mont Blanc", 45.83, 6.78, 45.86, 6.86),
        c("France, the Beaufortain and the Contamines", 45.7, 5.72, 45.86, 6.78),
        c("France, the Tarentaise", 45.4, 5.72, 45.7, 6.88),
        c("France, the upper Isere", 45.35, 6.88, 45.6, 7.02),
        c("France, the Maurienne", 45.15, 5.72, 45.4, 6.95),
        c("France, the Brianconnais", 44.9, 5.72, 45.15, 6.6),
        c("France, Montgenevre", 44.7, 6.6, 45.0, 6.735),
        c("France, the Queyras", 44.6, 6.735, 44.85, 6.98),
        c("France, Provence and the southern Alps", 43.0, 5.72, 44.9, 6.735),
        c("France, the Ubaye", 44.3, 6.735, 44.6, 6.88),
        c("France, the upper Tinee", 44.2, 6.735, 44.3, 7.05),
        c("France, Nice and the Mercantour west", 43.0, 6.735, 44.2, 7.2),
        c("France, the Vesubie and Nice east", 43.5, 7.2, 44.11, 7.45),
        c("France, Menton", 43.6, 7.45, 43.85, 7.53),
        c("France, the Roya", 43.9, 7.45, 44.15, 7.62),
        c("France, Corsica", 41.33, 8.5, 43.05, 9.6),
        // Belgium (its west lies in the France boxes)
        c("Belgium, the east", 50.18, 5.72, 50.75, 6.15),
        c("Belgium, Luxembourg province", 49.5, 5.72, 50.18, 5.8),
        // Denmark (Faroe Islands and Greenland left out)
        c("Denmark, Jutland", 55.3, 8.0, 57.8, 11.0),
        c("Denmark, South Jutland", 54.91, 8.5, 55.3, 9.6),
        c("Denmark, Romo", 55.05, 8.4, 55.3, 8.5),
        c("Denmark, Krusa and Grasten", 54.835, 9.25, 54.91, 9.6),
        c("Denmark, Als and Funen west", 54.86, 9.6, 55.65, 10.05),
        c("Denmark, Funen, Aero and Langeland", 54.7, 10.05, 55.65, 10.95),
        c("Denmark, Laeso and Anholt", 56.65, 10.95, 57.35, 11.7),
        c("Denmark, Zealand", 54.95, 10.85, 56.15, 12.65),
        c("Denmark, Copenhagen and Amager", 55.5, 12.4, 55.72, 12.75),
        c("Denmark, Lolland and Falster", 54.56, 10.85, 54.95, 12.3),
        c("Denmark, Bornholm", 54.95, 14.65, 55.33, 15.2),
        // Austria (with Hungary where they meet; both closed)
        c("Austria, the Rhine valley", 47.25, 9.62, 47.37, 10.05),
        c("Austria, Dornbirn", 47.37, 9.67, 47.48, 10.05),
        c("Austria, Bregenz", 47.48, 9.67, 47.52, 9.76),
        c("Austria, Feldkirch", 47.2, 9.58, 47.25, 10.2),
        c("Austria, Vorarlberg south", 47.0, 9.65, 47.2, 10.2),
        c("Austria, the Montafon", 46.92, 9.85, 47.0, 10.2),
        c("Austria, the Kleinwalsertal", 47.3, 10.1, 47.38, 10.23),
        c("Austria, North Tyrol west", 47.01, 10.2, 47.3, 11.9),
        c("Austria, the Zillertal and Krimml", 47.08, 11.9, 47.3, 12.2),
        c("Austria, the Oetztal and Nauders", 46.85, 10.48, 47.01, 11.3),
        c("Austria, the Ausserfern", 47.3, 10.46, 47.55, 10.95),
        c("Austria, the Inn valley", 47.3, 10.95, 47.4, 11.6),
        c("Austria, the lower Inn and the Achensee", 47.3, 11.6, 47.6, 12.2),
        c("Austria, Kitzbuehel and the Pinzgau", 47.08, 12.2, 47.65, 12.75),
        c("Austria, Saalfelden", 47.08, 12.75, 47.45, 13.1),
        c("Austria, East Tyrol north", 46.8, 12.25, 47.08, 13.7),
        c("Austria, East Tyrol south and the Lesachtal", 46.65, 12.38, 46.8, 13.7),
        c("Austria, the Gailtal", 46.55, 12.9, 46.65, 13.7),
        c("Austria, Carinthia", 46.5, 13.7, 47.15, 14.95),
        c("Austria, Salzburg and Styria", 46.72, 13.1, 47.85, 15.98),
        c("Austria, Salzburg city", 47.72, 13.0, 47.85, 13.1),
        c("Austria, Upper and Lower Austria", 47.85, 13.1, 48.25, 16.85),
        c("Austria, the Danube east of the Inn", 48.25, 13.47, 48.5, 16.85),
        c("Austria, the Muehlviertel and the Waldviertel south", 48.5, 13.8, 48.6, 16.85),
        c("Austria, the Waldviertel", 48.6, 14.7, 48.75, 16.4),
        c("Austria, the Waldviertel north", 48.75, 14.98, 48.93, 15.5),
        c("Austria, the Weinviertel", 48.6, 16.4, 48.7, 16.85),
        c("Austria, Burgenland, and Hungary west", 46.87, 15.98, 48.1, 17.08),
        // Hungary (with Croatia where they meet; both closed)
        c("Hungary, Transdanubia", 45.7, 16.6, 47.75, 18.9),
        c("Hungary, the Szigetkoez", 47.75, 17.08, 47.88, 17.6),
        c("Hungary, Rajka", 47.88, 17.08, 47.98, 17.35),
        c("Hungary, the Danube bend", 47.8, 18.9, 48.03, 19.3),
        c("Hungary, the north", 47.95, 19.3, 48.1, 20.4),
        c("Hungary, the Great Plain west", 46.08, 18.9, 47.8, 19.3),
        c("Hungary, the Great Plain", 46.19, 19.3, 47.95, 20.4),
        c("Hungary, the Great Plain east", 46.2, 20.4, 48.3, 21.0),
        c("Hungary, Bekes", 46.3, 21.0, 48.3, 21.3),
        c("Hungary, Gyula", 46.6, 21.3, 47.0, 21.48),
        c("Hungary, Hajdu-Bihar and the Hegyalja", 47.0, 21.3, 48.35, 21.7),
        c("Hungary, the Nyirseg", 47.2, 21.7, 48.35, 21.95),
        c("Hungary, Nyirbator and Zahony", 47.55, 21.95, 48.35, 22.35),
        c("Hungary, the Szatmar corner", 47.85, 22.35, 48.1, 22.85),
        // Croatia
        c("Croatia, Zagreb and Slavonia", 45.3, 15.75, 46.2, 18.9),
        c("Croatia, Varazdin and Medimurje", 46.2, 16.3, 46.5, 18.9),
        c("Croatia, Slavonia south", 45.17, 16.9, 45.3, 18.9),
        c("Croatia, Slavonski Brod", 45.15, 17.3, 45.17, 18.3),
        c("Croatia, Zupanja", 45.07, 18.3, 45.17, 18.9),
        c("Croatia, Vinkovci and Gunja", 44.88, 18.83, 45.3, 19.05),
        c("Croatia, Ilok", 45.15, 19.05, 45.23, 19.43),
        c("Croatia, Vukovar", 45.23, 18.9, 45.55, 19.03),
        c("Croatia, Karlovac and the Kupa", 45.3, 15.4, 45.78, 15.75),
        c("Croatia, Samobor", 45.78, 15.69, 45.9, 15.75),
        c("Croatia, Gorski kotar, Rijeka and Kordun", 44.85, 14.2, 45.45, 15.72),
        c("Croatia, Istria", 44.75, 13.45, 45.45, 14.2),
        c("Croatia, Lika, Zadar and the Kvarner islands", 43.85, 14.2, 44.85, 15.72),
        c("Croatia, Gracac", 43.85, 15.72, 44.45, 16.1),
        c("Croatia, Knin", 43.6, 16.1, 44.3, 16.3),
        c("Croatia, Sibenik and Trogir", 43.3, 15.0, 43.85, 16.3),
        c("Croatia, Split and Sinj", 43.3, 16.3, 43.9, 16.75),
        c("Croatia, Hvar, Brac and Vis", 42.95, 15.9, 43.3, 16.75),
        c("Croatia, Makarska", 43.0, 16.75, 43.55, 17.2),
        c("Croatia, Vrgorac and Ploce", 42.95, 17.2, 43.35, 17.45),
        c("Croatia, the Neretva delta", 42.95, 17.45, 43.1, 17.68),
        c("Croatia, Peljesac, Korcula and Mljet", 42.6, 16.6, 42.95, 17.55),
        c("Croatia, Dubrovnik", 42.39, 17.55, 42.8, 18.14),
        c("Croatia, Konavle", 42.39, 18.14, 42.6, 18.45),
    )

    /** The box around every [CLOSED] box: a point outside it is open without reading the table. */
    val ENVELOPE: Box = Box(
        "every closed box", true, CLOSED.minOf { it.south }, CLOSED.minOf { it.west }, CLOSED.maxOf { it.north }, CLOSED.maxOf { it.east },
    )

    /** The box that decides at ([lat], [lon]), or null where none covers it (open). */
    fun boxAt(lat: Double, lon: Double): Box? {
        if (!ENVELOPE.contains(lat, lon)) return null
        return OPEN.firstOrNull { it.contains(lat, lon) } ?: CLOSED.firstOrNull { it.contains(lat, lon) }
    }

    /** Whether a trunk road at ([lat], [lon]) is closed to bikes and walkers by its country's default. */
    fun closedAt(lat: Double, lon: Double): Boolean = boxAt(lat, lon)?.closed ?: false
}
