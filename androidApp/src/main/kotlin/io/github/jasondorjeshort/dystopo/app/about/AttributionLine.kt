package io.github.jasondorjeshort.dystopo.app.about

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.DystopoApp
import io.github.jasondorjeshort.dystopo.app.control
import io.github.jasondorjeshort.dystopo.attribution.HtmlText
import io.github.jasondorjeshort.dystopo.app.objectStateOf

/**
 * The always-visible credit line on the map: the composed compact attribution (plain text, no HTML
 * entities), tapping it opens [AboutActivity]. [fallback] (the packs' raw attribution) is shown,
 * unescaped, only when no pack credits could be composed.
 */
/**
 * T41: how much of the bottom of the map the credit line takes (its height plus its padding to the
 * window edge, above the navigation bar), so panels at the bottom (the track profile) sit above it.
 */
object AttributionInsets {
    var credit by objectStateOf(0.dp)

    /** T315: the higher of the credit line and the map's "Map | Horizon" switch beside it (`controls/ViewSwitch.kt`). */
    val bottom: Dp get() = maxOf(credit, io.github.jasondorjeshort.dystopo.app.controls.ViewSwitch.floorDp.dp)
}

/**
 * T110: what makes the credit line compose again besides the view's box: the online service bumps [revision] (on the
 * main thread only) when the sources it reports for the view change, which happens after the camera's rest, once the
 * view's tiles are made. Before, the line recomposed only at the rest and named the previous view's sources until the
 * next move (T106's follow-up). [shown] is the text it composed last, for `GET /attribution`.
 */
object CreditLine {
    var revision by objectStateOf(0)
    @Volatile var shown: String? = null
        private set
    @Volatile var composedAt = 0L
        private set

    /**
     * T344: [text] with the flights' [notice] moved to its start when the line [overflowed] its cap (the notice is the
     * feed's licence term, so it is the part that must not be cut); [text] as it is otherwise. Pure.
     */
    fun noticeFirst(text: String, notice: String?, overflowed: Boolean): String {
        if (!overflowed || notice == null || text.startsWith(notice)) return text
        val rest = text.replace(" | $notice", "").replace(notice, "").trim().trim('|').trim()
        return if (notice in text) listOf(notice, rest).filter { it.isNotEmpty() }.joinToString(" | ") else text
    }

    internal fun composed(text: String) {
        shown = text
        composedAt = System.currentTimeMillis()
    }
}

@Composable
fun AttributionLine(fallback: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = io.github.jasondorjeshort.dystopo.app.MapViewport.bounds // T49: recompose when the view moves
    @Suppress("UNUSED_VARIABLE") val moving = io.github.jasondorjeshort.dystopo.app.MapViewport.moving // T567: and as a move starts and has ended
    @Suppress("UNUSED_VARIABLE") val sources = CreditLine.revision // T110: and when the online sources in view change
    @Suppress("UNUSED_VARIABLE") val flights = io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.revision // T311: and as the Flights layer starts or stops drawing
    val credits = runCatching { AppCredits.compose(DystopoApp.instance, view) }.getOrNull()
    val text = credits?.takeIf { it.packs.isNotEmpty() }?.compact
        ?: credits?.takeIf { io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.drawing }?.compact // T311: the feed's notice with no pack open
        ?: HtmlText.toPlain(fallback)
    // T344 (T326's follow-up: at font 2.0 upright the capped line ended in an ellipsis before the flights' notice): when
    // the line overflows its cap while the Flights layer draws, the feed's notice goes first ([CreditLine.noticeFirst]).
    val drawing = io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.drawing
    val notice = if (drawing) io.github.jasondorjeshort.dystopo.sources.SourceRegistry.builtIn[io.github.jasondorjeshort.dystopo.aircraft.AdsbLolSource.REGISTRY_ID]?.attribution else null
    var overflowed by androidx.compose.runtime.remember(text) { mutableStateOf(false) }
    val shown = CreditLine.noticeFirst(text, notice, overflowed)
    androidx.compose.runtime.SideEffect { CreditLine.composed(shown) }
    BasicText(
        shown,
        onTextLayout = { r -> if (r.hasVisualOverflow && !overflowed) overflowed = true },
        style = TextStyle(color = Color(0xFF3B2A1A), fontSize = 11.sp),
        maxLines = if (io.github.jasondorjeshort.dystopo.app.aircraft.AircraftLayer.drawing) 3 else 2, // T311: room for the flights notice (ODbL) at the end
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .control("creditLine") // T238
            .onGloballyPositioned { c ->
                // The line sits at the bottom-left; its top edge measured from the window bottom is what panels must clear.
                val fromBottom: Dp = with(density) { (rootHeight(c) - c.positionInRoot().y).toDp() }
                if (fromBottom != AttributionInsets.credit) AttributionInsets.credit = fromBottom
            }
            .background(Color(0xCCF6F1E4), RoundedCornerShape(4.dp))
            .clickable { context.startActivity(Intent(context, AboutActivity::class.java)) }
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** Height of the window the layout is in, in pixels. */
private fun rootHeight(c: androidx.compose.ui.layout.LayoutCoordinates): Float {
    var r = c
    while (true) r = r.parentLayoutCoordinates ?: return r.size.height.toFloat()
}
