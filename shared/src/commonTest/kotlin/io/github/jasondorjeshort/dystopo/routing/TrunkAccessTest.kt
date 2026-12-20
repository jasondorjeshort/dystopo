package io.github.jasondorjeshort.dystopo.routing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T525: the trunk-access table ([TrunkAccess]) at public points: the cities of each closed country and of its
 * neighbours, a pair across each border its KDoc names, the `mont-blanc` area's two sides, and the envelope's shortcut.
 */
class TrunkAccessTest {
    private val C = true
    private val O = false

    private fun p(name: String, lat: Double, lon: Double, closed: Boolean) = Triple(name, lat to lon, closed)

    private fun check(points: List<Triple<String, Pair<Double, Double>, Boolean>>) {
        val wrong = points.filter { (_, pt, closed) -> TrunkAccess.closedAt(pt.first, pt.second) != closed }
            .map { (name, pt, closed) -> "$name (${pt.first}, ${pt.second}): expected ${if (closed) "closed" else "open"}, got the box ${TrunkAccess.boxAt(pt.first, pt.second)?.name}" }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun citiesOfTheClosedCountries() {
        check(
            listOf(
                p("Paris", 48.857, 2.352, C), p("Lille", 50.629, 3.057, C), p("Brest", 48.390, -4.486, C),
                p("Cherbourg", 49.639, -1.616, C), p("Bordeaux", 44.838, -0.579, C), p("Bayonne", 43.493, -1.475, C),
                p("Toulouse", 43.605, 1.444, C), p("Perpignan", 42.699, 2.895, C), p("Marseille", 43.297, 5.370, C),
                p("Nice", 43.710, 7.262, C), p("Lyon", 45.764, 4.836, C), p("Grenoble", 45.188, 5.725, C),
                p("Annecy", 45.899, 6.129, C), p("Strasbourg", 48.573, 7.752, C), p("Metz", 49.119, 6.176, C),
                p("Mulhouse", 47.750, 7.336, C), p("Besancon", 47.238, 6.024, C), p("Ajaccio", 41.919, 8.739, C),
                p("Bastia", 42.697, 9.450, C), p("Briancon", 44.897, 6.636, C),
                p("Brussels", 50.850, 4.352, C), p("Antwerp", 51.219, 4.402, C), p("Ghent", 51.054, 3.717, C),
                p("Liege", 50.633, 5.567, C), p("Namur", 50.467, 4.867, C), p("Bastogne", 50.000, 5.716, C),
                p("Eupen", 50.630, 6.036, C),
                p("Copenhagen", 55.676, 12.568, C), p("Aarhus", 56.157, 10.211, C), p("Aalborg", 57.048, 9.919, C),
                p("Odense", 55.403, 10.388, C), p("Esbjerg", 55.476, 8.459, C), p("Aabenraa", 55.044, 9.419, C),
                p("Nykobing Falster", 54.769, 11.874, C), p("Ronne", 55.100, 14.706, C), p("Skagen", 57.721, 10.584, C),
                p("Vienna", 48.208, 16.373, C), p("Graz", 47.071, 15.439, C), p("Linz", 48.306, 14.286, C),
                p("Salzburg", 47.800, 13.045, C), p("Innsbruck", 47.269, 11.404, C), p("Klagenfurt", 46.625, 14.308, C),
                p("Villach", 46.611, 13.855, C), p("Bregenz", 47.505, 9.749, C), p("Dornbirn", 47.414, 9.742, C),
                p("Feldkirch", 47.238, 9.598, C), p("Lienz", 46.829, 12.769, C), p("Kufstein", 47.583, 12.170, C),
                p("Kitzbuehel", 47.446, 12.392, C), p("Eisenstadt", 47.846, 16.527, C), p("Zwettl", 48.604, 15.169, C),
                p("Budapest", 47.498, 19.040, C), p("Debrecen", 47.532, 21.627, C), p("Szeged", 46.253, 20.141, C),
                p("Pecs", 46.072, 18.233, C), p("Gyor", 47.687, 17.650, C), p("Miskolc", 48.104, 20.778, C),
                p("Nyiregyhaza", 47.956, 21.716, C), p("Sopron", 47.685, 16.590, C), p("Szombathely", 47.230, 16.622, C),
                p("Zalaegerszeg", 46.840, 16.844, C),
                p("Zagreb", 45.815, 15.982, C), p("Rijeka", 45.327, 14.442, C), p("Pula", 44.867, 13.850, C),
                p("Zadar", 44.119, 15.231, C), p("Split", 43.508, 16.440, C), p("Dubrovnik", 42.650, 18.094, C),
                p("Osijek", 45.555, 18.695, C), p("Vukovar", 45.351, 19.000, C), p("Karlovac", 45.487, 15.548, C),
                p("Varazdin", 46.305, 16.338, C), p("Cakovec", 46.384, 16.434, C), p("Knin", 44.041, 16.199, C),
                p("Sibenik", 43.735, 15.890, C), p("Slavonski Brod", 45.160, 18.016, C), p("Metkovic", 43.054, 17.648, C),
            ),
        )
    }

    @Test
    fun citiesElsewhereAreOpen() {
        check(
            listOf(
                p("Seattle", 47.606, -122.332, O), p("Denver", 39.739, -104.990, O), p("Mexico City", 19.433, -99.133, O),
                p("London", 51.507, -0.128, O), p("Madrid", 40.417, -3.704, O), p("Rome", 41.903, 12.496, O),
                p("Berlin", 52.520, 13.405, O), p("Munich", 48.137, 11.575, O), p("Zurich", 47.377, 8.541, O),
                p("Amsterdam", 52.370, 4.895, O), p("Prague", 50.076, 14.438, O), p("Warsaw", 52.230, 21.012, O),
                p("Oslo", 59.914, 10.752, O), p("Stockholm", 59.329, 18.069, O), p("Belgrade", 44.787, 20.457, O),
                p("Sarajevo", 43.856, 18.413, O), p("Bucharest", 44.427, 26.103, O), p("Tokyo", 35.682, 139.692, O),
                p("Sydney", -33.869, 151.209, O), p("Bike valley (equator)", 0.0, 0.0, O),
            ),
        )
    }

    /** A pair of public points across each border the table cuts: the first closed, the second open. */
    @Test
    fun eachBorderHasAPointOnEachSide() {
        check(
            listOf(
                // France with Spain, Andorra, Italy, Monaco, Switzerland, Germany, Luxembourg; the Channel
                p("Hendaye", 43.359, -1.774, C), p("Irun", 43.338, -1.789, O),
                p("Saint-Jean-Pied-de-Port", 43.163, -1.237, C), p("Pamplona", 42.817, -1.643, O),
                p("Font-Romeu", 42.505, 2.040, C), p("Puigcerda", 42.432, 1.928, O),
                p("Ax-les-Thermes", 42.720, 1.838, C), p("Andorra la Vella", 42.507, 1.522, O),
                p("Le Perthus", 42.464, 2.861, C), p("Figueres", 42.267, 2.961, O),
                p("Menton", 43.776, 7.502, C), p("Ventimiglia", 43.790, 7.608, O),
                p("Monaco", 43.738, 7.424, O), p("Cap-d'Ail", 43.721, 7.403, C),
                p("Tende", 44.088, 7.594, C), p("Limone Piemonte", 44.201, 7.576, O),
                p("Montgenevre", 44.931, 6.723, C), p("Claviere", 44.938, 6.752, O),
                p("Modane", 45.200, 6.670, C), p("Bardonecchia", 45.078, 6.703, O),
                p("Val d'Isere", 45.448, 6.980, C), p("Susa", 45.137, 7.048, O),
                p("Bourg-Saint-Maurice", 45.618, 6.769, C), p("La Thuile", 45.713, 6.951, O),
                p("Chamonix", 45.924, 6.870, C), p("Courmayeur", 45.792, 6.972, O),
                p("Aiguille du Midi", 45.879, 6.887, C), p("Entreves", 45.811, 6.958, O),
                p("Vallorcine", 46.033, 6.932, C), p("Martigny", 46.103, 7.073, O),
                p("Evian", 46.400, 6.590, C), p("Lausanne", 46.520, 6.633, O),
                p("Thonon", 46.371, 6.479, C), p("Nyon", 46.383, 6.239, O),
                p("Annemasse", 46.193, 6.235, C), p("Geneva", 46.204, 6.143, O),
                p("Gex", 46.333, 6.058, C), p("Vallorbe", 46.712, 6.379, O),
                p("Pontarlier", 46.904, 6.355, C), p("Neuchatel", 46.990, 6.931, O),
                p("Morteau", 47.058, 6.607, C), p("La Chaux-de-Fonds", 47.100, 6.826, O),
                p("Belfort", 47.640, 6.863, C), p("Porrentruy", 47.416, 7.076, O),
                p("Saint-Louis", 47.590, 7.560, C), p("Basel", 47.559, 7.588, O),
                p("Colmar", 48.079, 7.358, C), p("Freiburg", 47.999, 7.842, O),
                p("Strasbourg", 48.573, 7.752, C), p("Kehl", 48.573, 7.815, O),
                p("Wissembourg", 49.037, 7.945, C), p("Karlsruhe", 49.007, 8.404, O),
                p("Sarreguemines", 49.110, 7.068, C), p("Saarbruecken", 49.240, 6.997, O),
                p("Thionville", 49.358, 6.168, C), p("Luxembourg", 49.611, 6.130, O),
                p("Longwy", 49.519, 5.766, C), p("Esch-sur-Alzette", 49.495, 5.981, O),
                p("Calais", 50.951, 1.858, C), p("Dover", 51.128, 1.308, O),
                p("Granville", 48.838, -1.597, C), p("St Helier", 49.186, -2.107, O),
                p("Le Havre", 49.494, 0.108, C), p("Portsmouth", 50.805, -1.087, O),
                p("Bonifacio", 41.387, 9.159, C), p("Santa Teresa Gallura", 41.240, 9.189, O),
                // Belgium with the Netherlands, Germany, Luxembourg
                p("Ostend", 51.216, 2.917, C), p("Vlissingen", 51.442, 3.573, O),
                p("Antwerp", 51.219, 4.402, C), p("Breda", 51.589, 4.776, O),
                p("Hasselt", 50.931, 5.338, C), p("Eindhoven", 51.441, 5.470, O),
                p("Lanaken", 50.893, 5.647, C), p("Maastricht", 50.851, 5.691, O),
                p("Eupen", 50.630, 6.036, C), p("Aachen", 50.776, 6.084, O),
                p("Sankt Vith", 50.284, 6.127, C), p("Pruem", 50.207, 6.425, O),
                p("Bastogne", 50.000, 5.716, C), p("Wiltz", 49.966, 5.932, O),
                // Denmark with Germany and Sweden
                p("Tonder", 54.933, 8.866, C), p("Niebuell", 54.788, 8.829, O),
                p("Grasten", 54.919, 9.595, C), p("Flensburg", 54.794, 9.437, O),
                p("Sonderborg", 54.909, 9.792, C), p("Kiel", 54.323, 10.123, O),
                p("Romo, Lakolk", 55.144, 8.497, C), p("Sylt, Westerland", 54.907, 8.310, O),
                p("Rodby", 54.656, 11.351, C), p("Puttgarden", 54.499, 11.226, O),
                p("Helsingor", 56.036, 12.611, C), p("Helsingborg", 56.046, 12.695, O),
                p("Dragor", 55.592, 12.672, C), p("Malmo", 55.605, 13.004, O),
                p("Skagen", 57.721, 10.584, C), p("Gothenburg", 57.709, 11.974, O),
                // Austria with Germany, the Czech Republic, Slovakia, Slovenia, Italy, Switzerland, Liechtenstein
                p("Bregenz", 47.505, 9.749, C), p("Lindau", 47.546, 9.684, O),
                p("Feldkirch", 47.238, 9.598, C), p("Vaduz", 47.141, 9.521, O),
                p("Dornbirn", 47.414, 9.742, C), p("Altstaetten", 47.377, 9.546, O),
                p("Schruns", 47.080, 9.920, C), p("Klosters", 46.869, 9.880, O),
                p("Nauders", 46.891, 10.502, C), p("Scuol", 46.797, 10.298, O),
                p("Obergurgl", 46.869, 11.028, C), p("Merano", 46.669, 11.163, O),
                p("Gries am Brenner", 47.039, 11.477, C), p("Sterzing", 46.893, 11.431, O),
                p("Reutte", 47.488, 10.717, C), p("Fuessen", 47.570, 10.701, O),
                p("Ehrwald", 47.400, 10.920, C), p("Garmisch-Partenkirchen", 47.492, 11.095, O),
                p("Seefeld", 47.330, 11.187, C), p("Mittenwald", 47.442, 11.262, O),
                p("Kufstein", 47.583, 12.170, C), p("Rosenheim", 47.857, 12.122, O),
                p("Lofer", 47.584, 12.694, C), p("Berchtesgaden", 47.631, 13.002, O),
                p("Salzburg", 47.800, 13.045, C), p("Freilassing", 47.840, 12.977, O),
                p("Ried im Innkreis", 48.210, 13.488, C), p("Passau", 48.574, 13.461, O),
                p("Linz", 48.306, 14.286, C), p("Cesky Krumlov", 48.811, 14.315, O),
                p("Zwettl", 48.604, 15.169, C), p("Ceske Budejovice", 48.975, 14.474, O),
                p("Laa an der Thaya", 48.723, 16.387, C), p("Znojmo", 48.855, 16.049, O),
                p("Mistelbach", 48.570, 16.577, C), p("Mikulov", 48.806, 16.638, O),
                p("Bratislava", 48.148, 17.107, O), p("Bruck an der Leitha", 48.025, 16.779, C),
                p("Leibnitz", 46.783, 15.540, C), p("Maribor", 46.554, 15.646, O),
                p("Bleiburg", 46.590, 14.799, C), p("Ljubljana", 46.056, 14.506, O),
                p("Arnoldstein", 46.546, 13.707, C), p("Tarvisio", 46.506, 13.578, O),
                p("Sillian", 46.750, 12.421, C), p("San Candido", 46.733, 12.279, O),
                p("Koetschach-Mauthen", 46.670, 13.000, C), p("Paluzza", 46.533, 13.017, O),
                // Hungary with Slovakia, Ukraine, Romania, Serbia, Slovenia
                p("Komarom", 47.743, 18.119, C), p("Komarno", 47.763, 18.123, O),
                p("Mosonmagyarovar", 47.868, 17.269, C), p("Samorin", 48.027, 17.310, O),
                p("Vac", 47.776, 19.134, C), p("Sturovo", 47.799, 18.718, O),
                p("Salgotarjan", 48.098, 19.803, C), p("Lucenec", 48.331, 19.667, O), p("Gyongyos", 47.783, 19.928, C),
                p("Miskolc", 48.104, 20.778, C), p("Kosice", 48.717, 21.261, O),
                p("Nyiregyhaza", 47.956, 21.716, C), p("Uzhhorod", 48.621, 22.288, O),
                p("Mateszalka", 47.956, 22.317, C), p("Satu Mare", 47.790, 22.885, O),
                p("Debrecen", 47.532, 21.627, C), p("Oradea", 47.072, 21.921, O),
                p("Gyula", 46.646, 21.281, C), p("Arad", 46.186, 21.312, O),
                p("Mako", 46.220, 20.478, C), p("Timisoara", 45.749, 21.227, O),
                p("Szeged", 46.253, 20.141, C), p("Subotica", 46.100, 19.665, O),
                p("Baja", 46.180, 18.955, C), p("Sombor", 45.774, 19.112, O),
                p("Zalaegerszeg", 46.840, 16.844, C), p("Murska Sobota", 46.662, 16.166, O),
                p("Nagykanizsa", 46.453, 16.991, C), p("Lendava", 46.563, 16.451, O),
                // Croatia with Slovenia, Serbia, Bosnia and Herzegovina, Montenegro
                p("Zagreb", 45.815, 15.982, C), p("Brezice", 45.904, 15.593, O),
                p("Varazdin", 46.305, 16.338, C), p("Ptuj", 46.420, 15.870, O),
                p("Karlovac", 45.487, 15.548, C), p("Novo Mesto", 45.804, 15.169, O),
                p("Rijeka", 45.327, 14.442, C), p("Ilirska Bistrica", 45.568, 14.245, O),
                p("Umag", 45.434, 13.522, C), p("Koper", 45.548, 13.730, O),
                p("Vukovar", 45.351, 19.000, C), p("Backa Palanka", 45.250, 19.392, O),
                p("Ilok", 45.222, 19.377, C), p("Novi Sad", 45.267, 19.833, O),
                p("Vinkovci", 45.288, 18.805, C), p("Sid", 45.128, 19.227, O),
                p("Zupanja", 45.078, 18.698, C), p("Orasje", 45.036, 18.693, O),
                p("Slavonski Brod", 45.160, 18.016, C), p("Bosanski Brod", 45.137, 17.987, O),
                p("Sisak", 45.466, 16.378, C), p("Prijedor", 44.980, 16.713, O),
                p("Slunj", 45.115, 15.587, C), p("Velika Kladusa", 45.184, 15.806, O),
                p("Korenica", 44.743, 15.709, C), p("Bihac", 44.817, 15.871, O),
                p("Knin", 44.041, 16.199, C), p("Bosansko Grahovo", 44.180, 16.366, O),
                p("Sinj", 43.703, 16.639, C), p("Livno", 43.827, 17.008, O),
                p("Makarska", 43.297, 17.017, C), p("Posusje", 43.472, 17.330, O),
                p("Metkovic", 43.054, 17.648, C), p("Capljina", 43.121, 17.705, O),
                p("Slano", 42.787, 17.893, C), p("Neum", 42.923, 17.616, O),
                p("Dubrovnik", 42.650, 18.094, C), p("Trebinje", 42.712, 18.344, O),
                p("Cavtat", 42.581, 18.218, C), p("Herceg Novi", 42.453, 18.537, O),
            ),
        )
    }

    @Test
    fun theMontBlancAreaHasAClosedAndAnOpenSide() {
        // areas.json `mont-blanc` spans the Chamonix valley (France) and the top of Val Veny (Italy).
        check(listOf(p("Les Houches", 45.890, 6.800, C), p("Mont Blanc tunnel, French portal", 45.902, 6.875, C), p("Val Veny, Lac Combal", 45.787, 6.866, O)))
    }

    @Test
    fun theEnvelopeCoversEveryClosedBox() {
        for (b in TrunkAccess.CLOSED) {
            assertTrue(b.south < b.north && b.west < b.east, "${b.name}: an empty box")
            assertTrue(TrunkAccess.ENVELOPE.contains(b.south, b.west) && TrunkAccess.ENVELOPE.contains(b.north, b.east), b.name)
            assertEquals(true, b.closed, b.name)
        }
        for (b in TrunkAccess.OPEN) assertEquals(false, b.closed, b.name)
        assertEquals(null, TrunkAccess.boxAt(46.85, -121.76), "Rainier is outside the envelope")
    }
}
