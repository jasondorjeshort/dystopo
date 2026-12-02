package io.github.jasondorjeshort.dystopo.app.firstrun

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jasondorjeshort.dystopo.app.MapLayout
import io.github.jasondorjeshort.dystopo.app.packs.PacksUi

/**
 * T418 (the owner, 2026-12-01, on v0.1.50: the centred card was "overly intrusive" over a map drawn from tiles viewed
 * earlier): where the map's small notice stands. One slot, so the place can move without touching the notice itself;
 * [BOTTOM], the owner's choice, is the only one built.
 */
enum class HintSlot(val code: String) {
    /** A line at the bottom edge, above the lowest controls (the readout, the scale bar, the switch, the credit line) in its columns. */
    BOTTOM("bottom"),
}

/** T418: the slot the notice stands in. */
internal val hintSlot = HintSlot.BOTTOM

/** T418: the notice's room kept clear of the position column at the right (its buttons and margin, as `OverlayLayout`'s COLUMN and EDGE). */
private const val RIGHT_COLUMN_DP = 68
private const val EDGE_DP = 8
private const val GAP_DP = 6

/**
 * T418, pure, tested: the bottom edge of the notice (px from the root's top) for a root [heightPx] tall, its columns
 * [leftPx] to [rightPx], the lowest it may stand [floorPx] (above the bottom inset) and the rectangles of the elements on
 * screen [others] (left, top, right, bottom, px): it stands [gapPx] above the highest top among those that share its
 * columns and lie in the lower part of the window (top below [lowerFrom] of its height), so it is over the readout, the
 * scale bar, the switch and the credit line, and never over the chips and cards of the top block.
 */
internal fun hintBottomPx(heightPx: Float, leftPx: Float, rightPx: Float, floorPx: Float, others: List<FloatArray>, gapPx: Float, lowerFrom: Float = 0.4f): Float {
    val tops = others.filter { r -> r[2] > r[0] && r[3] > r[1] && r[2] > leftPx && r[0] < rightPx && r[1] >= heightPx * lowerFrom }.map { it[1] }
    return minOf(floorPx, tops.minOrNull() ?: floorPx) - gapPx
}

/** T418, pure, tested: the names among [others] whose rectangle meets the notice's [hint] (px; touching edges do not). */
internal fun hintOverlaps(hint: FloatArray, others: Map<String, FloatArray>): List<String> =
    others.filter { (_, r) -> hint[0] < r[2] && r[0] < hint[2] && hint[1] < r[3] && r[1] < hint[3] }.keys.toList()

/** T418: the rectangles of the map's controls on screen now, by name (px from the root's top left). Main thread. */
internal fun controlRects(): Map<String, FloatArray> =
    MapLayout.controls.onScreen().mapNotNull { id -> MapLayout.controls.rectOf(id)?.let { id to it } }.toMap()

/**
 * T418: the notice "No offline map here · Offline maps" ([OUTSIDE_TEXT], [OUTSIDE_ACTION]) in [hintSlot]: one line on its
 * paper, the action a link of at least 48 dp that opens Offline maps; at a large font or in a narrow window the link wraps
 * under the text. Only the link takes touches: the map under the rest of the line still pans.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MapHint() {
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val insets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heightPx = constraints.maxHeight.toFloat()
        val widthPx = constraints.maxWidth.toFloat()
        val leftPx = insets.getLeft(density, dir) + with(density) { EDGE_DP.dp.toPx() }
        val rightPx = widthPx - insets.getRight(density, dir) - with(density) { RIGHT_COLUMN_DP.dp.toPx() }
        val floorPx = heightPx - insets.getBottom(density) - with(density) { EDGE_DP.dp.toPx() }
        val gapPx = with(density) { GAP_DP.dp.toPx() }
        // The controls' rectangles are plain fields the layout writes (`MapLayout`), so they are read again on a short beat.
        var bottomPx by remember { mutableFloatStateOf(floorPx) }
        LaunchedEffect(heightPx, widthPx, leftPx, rightPx, floorPx) {
            while (true) {
                bottomPx = hintBottomPx(heightPx, leftPx, rightPx, floorPx, controlRects().values.toList(), gapPx)
                io.github.jasondorjeshort.dystopo.app.Foreground.delay(250)
            }
        }
        val room = (rightPx - leftPx).coerceAtLeast(0f)
        FlowRow(
            Modifier
                .layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0, maxWidth = room.toInt(), minHeight = 0))
                    layout(c.maxWidth, c.maxHeight) { // the whole box, so the line placed in it is within its bounds for touches
                        // Centred in its columns, its bottom at bottomPx; never above the root's top.
                        val x = leftPx + (room - p.width) / 2f
                        val y = (bottomPx - p.height).coerceAtLeast(0f)
                        p.place(x.toInt(), y.toInt())
                    }
                }
                .onGloballyPositioned { c ->
                    val at = c.positionInRoot()
                    FirstRunCardState.hintRectPx = floatArrayOf(at.x, at.y, at.x + c.size.width, at.y + c.size.height)
                }
                .background(Color(0xF2FFFCF5), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText("$OUTSIDE_TEXT ·", Modifier.heightIn(min = 48.dp).wrapContentHeight(), style = TextStyle(color = HintInk, fontSize = 14.sp))
            BasicText(
                OUTSIDE_ACTION,
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { PacksUi.visible = true }
                    .wrapContentHeight().padding(horizontal = 4.dp),
                style = TextStyle(color = HintLink, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

private val HintInk = Color(0xFF2B2420)
/** About 7:1 over the paper, as T332's action ([FirstRunCard]'s DeepLink). */
private val HintLink = Color(0xFF1B5E8C)
