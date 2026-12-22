package io.github.jasondorjeshort.dystopo.horizon

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import io.github.jasondorjeshort.dystopo.render.UnitFormat

/**
 * T533 (ADR 0085's specification section 2): the height control's entries at a chosen point, in the order shown. [IN_THE_AIR]
 * is an [Height.AboveGround] of [LookDown.AIR_MIN_M] or more, not a mode of its own: [of] names the entry of a height, so a
 * height typed under it that is lower reads as [ABOVE_GROUND].
 */
enum class HeightEntry(val key: String) {
    GROUND("ground"), ABOVE_GROUND("agl"), ABOVE_SEA("msl"), IN_THE_AIR("air");

    companion object {
        /** What "In the air" stands at when chosen (metres above the ground; the specification's draft default). */
        const val IN_THE_AIR_M = 3_000.0

        /** The entry [h] is shown under, or null for a height no entry sets ([Height.FromSource]). */
        fun of(h: Height): HeightEntry? = when (h) {
            Height.Ground -> GROUND
            is Height.AboveGround -> if (LookDown.aloft(h.m)) IN_THE_AIR else ABOVE_GROUND
            is Height.AboveSea -> ABOVE_SEA
            Height.FromSource -> null
        }

        fun byKey(key: String?): HeightEntry? = entries.firstOrNull { it.key == key }
    }
}

/** T533: what [ViewHeightParser.parse] made of a typed height. */
sealed interface TypedHeight {
    /** [height] as typed; [flightLevel] the number of a typed `FL<nnn>` (its height is a pressure altitude, said with "about"), else null. */
    data class Ok(val height: Height, val flightLevel: Int? = null) : TypedHeight

    /** Not a height: [line] says which forms are accepted. */
    data class Refused(val line: String) : TypedHeight
}

/**
 * T533 (ADR 0085's specification section 2): a height typed into the control, pure (`ViewHeightParserTest`).
 *
 * - **A number** is in the unit setting's unit ("3000": metres, or feet under feet), above the ground or the sea by the entry
 *   it is typed under; "3000 m" and "9800 ft" (also metres, meters, feet, ') name their own. Thousands may be grouped by a comma or
 *   a space ("3,000"); at most two decimals after a point, so "3.000" and "3,5", which readers of different languages read
 *   differently, are refused, not guessed.
 * - **A flight level**, "FL350" (one to three digits, any case, a space allowed), is that many hundred feet above the sea
 *   whatever the entry: [Height.AboveSea] with its [TypedHeight.Ok.flightLevel].
 * - Heights go from 0 above the ground, [LOWEST_SEA_M] above the sea, to [HIGHEST_M]; anything else is refused.
 */
object ViewHeightParser {
    /** The highest height taken (metres), as the debug routes' `altM`. */
    const val HIGHEST_M = 20_000.0

    /** The lowest height above the sea taken (metres): below the lowest dry land. */
    const val LOWEST_SEA_M = -500.0

    /** Metres in a flight level's hundred feet. */
    const val FLIGHT_LEVEL_M = 30.48

    const val NOT_A_HEIGHT = "That is not a height."

    private val LEVEL = Regex("^FL ?(\\d{1,3})$", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("^([+-]?)(\\d{1,3}(?:[, ]\\d{3})+|\\d{1,6})(\\.\\d{1,2})? ?(m|metres?|meters?|ft|feet|foot|')?$", RegexOption.IGNORE_CASE)

    /** [text] typed under [entry] (never [HeightEntry.GROUND]: it takes no number) with the unit setting [units]. */
    fun parse(text: String, entry: HeightEntry, units: ContourUnits): TypedHeight {
        val t = text.trim().replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2212', '-').replace('\u2019', '\'')
        LEVEL.matchEntire(t)?.let { m ->
            val level = m.groupValues[1].toInt()
            if (level * FLIGHT_LEVEL_M > HIGHEST_M) return TypedHeight.Refused(range(true, units))
            return TypedHeight.Ok(Height.AboveSea(level * FLIGHT_LEVEL_M), level)
        }
        val m = NUMBER.matchEntire(t) ?: return TypedHeight.Refused("$NOT_A_HEIGHT ${forms(units)}")
        val (sign, whole, part, unit) = m.destructured
        val value = (whole.filter { it.isDigit() } + part).toDouble() * if (sign == "-") -1 else 1
        val feet = when (unit.lowercase().take(1)) {
            "" -> units == ContourUnits.FEET
            "m" -> false
            else -> true
        }
        val metres = if (feet) value / UnitFormat.FEET_PER_METER else value
        val sea = entry == HeightEntry.ABOVE_SEA
        if (metres > HIGHEST_M || metres < (if (sea) LOWEST_SEA_M else 0.0)) return TypedHeight.Refused(range(sea, units))
        return TypedHeight.Ok(if (sea) Height.AboveSea(metres) else Height.AboveGround(metres))
    }

    /** "Type a height such as 3000, 3000 m, 9800 ft or FL350. A number alone is in metres." */
    fun forms(units: ContourUnits): String =
        "Type a height such as ${example(units)}, 3000 m, 9800 ft or FL350. A number alone is in ${if (units == ContourUnits.FEET) "feet" else "metres"}."

    /** "Type a height from 0 m to 20000 m above the ground, or a flight level such as FL350." */
    fun range(sea: Boolean, units: ContourUnits): String =
        "Type a height from ${UnitFormat.elevation(if (sea) LOWEST_SEA_M else 0.0, units)} to ${UnitFormat.elevation(HIGHEST_M, units)} above " +
            "${if (sea) "sea level" else "the ground"}, or a flight level such as FL350."

    /** The number alone the forms' line and an empty field show. */
    fun example(units: ContourUnits): String = if (units == ContourUnits.FEET) "9800" else "3000"
}
