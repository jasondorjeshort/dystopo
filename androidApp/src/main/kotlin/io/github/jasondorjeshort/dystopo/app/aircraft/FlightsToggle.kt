package io.github.jasondorjeshort.dystopo.app.aircraft

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.AppSettings
import io.github.jasondorjeshort.dystopo.app.SettingsUi
import io.github.jasondorjeshort.dystopo.app.control

/**
 * T431 (ADR 0078 §2): the map's Flights toggle, among the map's controls under the activity chip (the layout rule places it,
 * `ui/OverlayLayout.kt`, id [io.github.jasondorjeshort.dystopo.ui.OverlayIds.FLIGHTS]). Up only while Flight tracking (the
 * data switch, `aircraft`) is on; a tap flips the one show key for flights of every view (`mapFlights`: the Settings row
 * "Show flights" and the sky views' Flights button flip the same value). Its words are the sky views' button's: "✓ Flights"
 * on, "Flights" off, and it reads as a switch with its state to a screen reader. T438: composed only while the map shows; the
 * Horizon view and the Panorama are drawn over the map and have their own Flights button, and the toggle left under them
 * was a switch TalkBack reached where nothing of it was drawn (the a11y part's contrast, text-outside and overlap lines).
 */
object FlightsToggle {
    /** The toggle's word (ADR 0031: the owner's to adjust); the sky views' button says the same. */
    const val LABEL = "Flights"

    /** The words drawn: a tick while flights show. */
    fun text(on: Boolean): String = (if (on) "✓ " else "") + LABEL

    /** Its state to a screen reader. */
    fun state(on: Boolean): String = if (on) "Shown" else "Hidden"

    /** Whether the toggle is up: Flight tracking on. */
    val up: Boolean get() = AppSettings.AIRCRAFT.value

    /** T438: whether it is drawn: up, and the map showing (not under the Horizon view, the Panorama or the List). */
    val drawn: Boolean get() = up && !io.github.jasondorjeshort.dystopo.app.horizon.HorizonUi.open

    /** Whether it reads on: the show key. */
    val on: Boolean get() = AppSettings.MAP_FLIGHTS.value

    /** `GET /aircraft`'s `toggle`: up, on, and its words. */
    fun json(): Map<String, Any?> = linkedMapOf("up" to up, "drawn" to drawn, "on" to on, "text" to text(on), "state" to state(on))
}

/** T431: the toggle ([FlightsToggle]); composed over the map beside the activity chip, drawn where the layout rule puts it. */
@Composable
fun FlightsToggleOverlay() {
    @Suppress("UNUSED_VARIABLE") val rev = SettingsUi.revision // every apply bumps it on the main thread (T431)
    if (!FlightsToggle.drawn) return // T438: not under a sky view, which has its own Flights button
    val on = FlightsToggle.on
    io.github.jasondorjeshort.dystopo.app.MapChrome { // T91: capped font scale, as the other chips
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(end = 8.dp)
                    .control("flightsToggle") // the node first, then the semantics and the tap (T243)
                    .semantics {
                        contentDescription = FlightsToggle.LABEL
                        stateDescription = FlightsToggle.state(on)
                    }
                    .heightIn(min = 48.dp).widthIn(min = 48.dp)
                    .toggleable(value = on, role = Role.Switch) { AircraftLayer.setShown(it) },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    FlightsToggle.text(on),
                    softWrap = false,
                    style = TextStyle(color = if (on) Paper else Ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium),
                    modifier = Modifier.background(if (on) Ink else Paper, RoundedCornerShape(16.dp))
                        .border(1.dp, if (on) Ink else Line, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private val Ink = Color(0xFF2B2420)
private val Paper = Color(0xEEFFFCF5)
private val Line = Color(0xFFB9A88F)
