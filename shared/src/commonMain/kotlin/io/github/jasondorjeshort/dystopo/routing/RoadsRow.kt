package io.github.jasondorjeshort.dystopo.routing

import io.github.jasondorjeshort.dystopo.areas.AreaOfInterest
import io.github.jasondorjeshort.dystopo.areas.AreaShape
import io.github.jasondorjeshort.dystopo.boundaries.Countries
import io.github.jasondorjeshort.dystopo.boundaries.Country

/**
 * T444h (T434's rule, moved out of the app's `RoadsRows.countryOf` so the want's import reads it too): which area record is a
 * country's roads row. A roads row carries no key of its own (ADR 0073, "Its data, the roads rows"): it is an ordinary area
 * record of a country's polygon at [RoadsLayer.ZOOM] alone ([RoadsLayer.roadsArea]), told apart only by its id, which is that
 * polygon's own content id, and by its name, which is the country's. Pure: the bundled [Countries] and [RoadsLayer] alone.
 *
 * A "Main roads only" area (T449, [io.github.jasondorjeshort.dystopo.areas.AreaDetail.ROADS]) has the same zooms over the
 * user's own shape, so it is no roads row, even when named after a country: only the country's polygon gives the row's id.
 * A country picked at that detail is the country's row itself (the same shape, zooms and id): one record.
 */
object RoadsRow {
    /**
     * The country whose roads row the area record [id] of [area], named [name], is; null for any other record. The caller leaves
     * out a record naming a pack and a record kept opaque (neither is a row). The shape must be a polygon at [RoadsLayer.ZOOM]
     * alone, and a country of [countries] named [name] or [area]'s name must give [id] as its row's content id.
     */
    fun countryOf(id: String, area: AreaOfInterest, name: String?, countries: List<Country> = Countries.all): Country? {
        if (area.shape !is AreaShape.Polygon || !RoadsLayer.roadsOnly(area)) return null
        val names = setOfNotNull(area.name, name)
        return countries.firstOrNull { c -> c.name in names && RoadsLayer.roadsArea(c)?.id == id }
    }
}
