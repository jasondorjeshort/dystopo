package io.github.jasondorjeshort.dystopo.readout

import io.github.jasondorjeshort.dystopo.render.ContourUnits
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * T632a: how far apart the round heights are, as the user picks it: a size and not a figure, so a change of units needs
 * no rule ([figure] in feet or metres). 1,000 ft and 250 m are the middle one.
 */
enum class CallOutStep(val code: String, val feet: Int, val metres: Int) {
    SMALL("small", 500, 100),
    MIDDLE("middle", 1000, 250),
    LARGE("large", 2000, 500),
    ;

    fun figure(units: ContourUnits): Int = if (units == ContourUnits.FEET) feet else metres

    companion object {
        fun of(code: String?): CallOutStep? = entries.firstOrNull { it.code == code }
    }
}

/** T632a: a round height just passed: [figure] in [units] (0 is sea level, below it negative), going [up] or down, at [heightM]. */
data class CallOutLine(val figure: Int, val units: ContourUnits, val up: Boolean, val heightM: Double) {
    /** The round height in metres. */
    val lineM: Double get() = figure * units.meters

    fun json(): Map<String, Any?> = linkedMapOf("figure" to figure, "units" to units.symbol, "up" to up, "heightM" to r3(heightM))
}

/**
 * T632a: says when a round height is passed (pure; `CallOutTest`), from the readout's height one reading after another
 * ([onHeight]), never from raw GPS:
 *
 * - A multiple of the step crossed since the last reading, up or down, gives its line; of several crossed at once (a jump,
 *   a gap in the fixes) the last one only, and none when the height is further than [nearM] past it.
 * - The same line is given again only once the height was [awayM] from it, so walking about on a round height says it
 *   once. Another line is not held by it.
 * - The first height gives nothing, nor does a dimmed one (the crossing is judged when the height is good again, against
 *   the last good one), nor one whose [HeightAnchor] changed: a recalibration or a height the user set is the app's
 *   step, not the walker's.
 *
 * Not thread-safe (the readout's thread feeds it).
 */
class CallOut(step: CallOutStep, units: ContourUnits) {
    var step: CallOutStep = step
        private set
    var units: ContourUnits = units
        private set

    private var lastM: Double? = null
    private var anchor: HeightAnchor? = null
    /** The line given last, in metres, until the height was [awayM] from it. */
    private var heldM: Double? = null

    /** Why crossings gave no line, for the debug state: `near` (the same line again), `far` (past the margin), `recalibrated`. */
    private val silent = LinkedHashMap<String, Long>()

    /** Another step or other units: the line given last is forgotten, the height is not, so the change itself says nothing. */
    fun configure(step: CallOutStep, units: ContourUnits) {
        if (step == this.step && units == this.units) return
        this.step = step
        this.units = units
        heldM = null
    }

    /** Forgets the heights (a new recording or navigation): the next one is the first. */
    fun reset() {
        lastM = null
        anchor = null
        heldM = null
    }

    fun onHeight(reading: HeightReading): CallOutLine? {
        val h = reading.value.value?.takeIf { reading.value.state == ValueState.SHOWN && it.isFinite() } ?: return null
        if (reading.value.dimmed) return null
        val from = lastM
        val stepped = anchor != null && anchor != reading.anchor
        lastM = h
        anchor = reading.anchor
        val line = if (from == null) null else crossed(from, h)
        val given = when {
            line == null -> null
            stepped -> { bump("recalibrated"); null }
            abs(h - line.lineM) > nearM(units) -> { bump("far"); null }
            heldM?.let { abs(it - line.lineM) < 0.01 } == true -> { bump("near"); null }
            else -> line
        }
        if (given != null) heldM = given.lineM
        else if (heldM?.let { abs(h - it) >= awayM(units) } == true) heldM = null
        return given
    }

    /** The last multiple of the step passed on the way from [a] to [b] (metres), reached counting as passed; null for none. */
    private fun crossed(a: Double, b: Double): CallOutLine? {
        if (a == b) return null
        val s = step.figure(units)
        val k = b / units.meters / s
        val up = b > a
        val figure = (if (up) floor(k) else ceil(k)).toInt() * s
        val m = figure * units.meters
        return if (if (up) a < m else a > m) CallOutLine(figure, units, up, b) else null
    }

    private fun bump(k: String) { silent[k] = (silent[k] ?: 0L) + 1 }

    fun json(): Map<String, Any?> = linkedMapOf(
        "step" to step.code, "figure" to step.figure(units), "units" to units.symbol, "lastM" to lastM?.let { r3(it) },
        "heldM" to heldM?.let { r3(it) }, "silent" to silent.toMap(),
    )

    companion object {
        /** A line is given again only after the height was this far from it. */
        fun awayM(units: ContourUnits): Double = if (units == ContourUnits.FEET) 100 * units.meters else 30.0

        /** A line is given only while the height is this near it (T632b drops a waiting one past it too). */
        fun nearM(units: ContourUnits): Double = if (units == ContourUnits.FEET) 150 * units.meters else 50.0
    }
}
