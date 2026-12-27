package io.github.jasondorjeshort.dystopo.app.online

import android.content.Context

/**
 * T80: the phone's own source reading ([DirectSources]): on unless turned off, and its per-session download
 * budget, and the deepest DEM zoom it renders (deeper ones are synthesized). Kept in their own preferences file (not synced: what one phone may download is that phone's business).
 * Debug route: `POST /firstrun/direct?on=0|1&sessionMb=&maxZoom=` ([io.github.jasondorjeshort.dystopo.app.firstrun.FirstRunRoutes]).
 */
object DirectPrefs {
    private const val FILE = "direct-sources"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = prefs(c).getBoolean("enabled", true)

    fun sessionMb(c: Context): Long = prefs(c).getLong("sessionMb", DirectSources.DEFAULT_SESSION_MB)

    /**
     * Whether the phone may read the sources over mobile data. On by default since T83 (owner's rule, 2026-10-11: nothing
     * in the app is gated on Wi-Fi; the per-session limit [sessionMb] is the visible brake on a 75 to 100 MB fresh view).
     * The setting stays for a user who wants it off.
     */
    fun onMobileData(c: Context): Boolean = prefs(c).getBoolean("onMobileData", true)

    fun setOnMobileData(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("onMobileData", on).apply()
    }

    /** Per-session download budget choices the Settings sheet offers (any 1..100000 through `POST /settings`). */
    val SESSION_MB_CHOICES = listOf(100L, 300L, 1000L)
    val SESSION_MB_RANGE = 1L..100_000L

    /** The two user settings, as `GET /settings` shows them. */
    fun json(c: Context): Map<String, Any?> = linkedMapOf("directSessionMb" to sessionMb(c), "directOnMobileData" to onMobileData(c), "onlineDetail" to onlineDetail(c)) // T341: onlineDetail

    /** T341: "More detail from online" ([OnlineDetail]), per device, default on (ADR 0066). */
    fun onlineDetail(c: Context): Boolean = prefs(c).getBoolean("onlineDetail", OnlineDetail.DEFAULT)

    fun setOnlineDetail(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("onlineDetail", on).apply()
    }

    fun maxZoom(c: Context): Int = prefs(c).getInt("maxZoom", DirectSources.DEFAULT_MAX_ZOOM)

    /** T404, debug builds only (`POST /firstrun/direct?firstZoom=`): the view's first level ([DirectSources.firstZoom]). */
    fun firstZoom(c: Context): Int = if (!io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) DirectSources.DEFAULT_FIRST_ZOOM else prefs(c).getInt("firstZoom", DirectSources.DEFAULT_FIRST_ZOOM)

    fun setFirstZoom(c: Context, z: Int) = prefs(c).edit().putInt("firstZoom", z).apply()

    /**
     * T123, debug builds only ([io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS]; null in a release
     * build whatever was stored): the scheme and host OpenFreeMap tiles are fetched from instead
     * ([DirectSources.osmBase]), for stall tests against a dead host. `POST /firstrun/direct/osm-base?url=|default`.
     */
    fun osmBase(c: Context): String? =
        osmBaseIn(io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) { prefs(c).getString("osmBase", null) }

    /** Pure, tested: only a build with the debug routes reads another host than the public one, whatever was stored. */
    internal fun osmBaseIn(debug: Boolean, stored: () -> String?): String? = if (debug) stored()?.ifBlank { null } else null

    fun setOsmBase(c: Context, base: String?) {
        prefs(c).edit().apply { if (base.isNullOrBlank()) remove("osmBase") else putString("osmBase", base) }.apply()
    }

    /** T573b, debug builds only, as [osmBase]: where the elevation sources' range reads go ([DirectSources.demBase]), when it is to outlive a restart (`dem-base?keep=1`). */
    fun demBase(c: Context): String? =
        osmBaseIn(io.github.jasondorjeshort.dystopo.app.BuildConfig.DEBUG_ENDPOINTS) { prefs(c).getString("demBase", null) }

    fun setDemBase(c: Context, base: String?) {
        prefs(c).edit().apply { if (base.isNullOrBlank()) remove("demBase") else putString("demBase", base) }.apply()
    }

    fun set(c: Context, enabled: Boolean? = null, sessionMb: Long? = null, maxZoom: Int? = null) {
        prefs(c).edit().apply {
            maxZoom?.let { putInt("maxZoom", it) }
            enabled?.let { putBoolean("enabled", it) }
            sessionMb?.let { putLong("sessionMb", it) }
        }.apply()
    }
}
