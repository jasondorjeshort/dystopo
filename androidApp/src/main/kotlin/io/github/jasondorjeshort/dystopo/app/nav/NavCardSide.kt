package io.github.jasondorjeshort.dystopo.app.nav

/**
 * T518 (pure, `NavCardSideTest`): where the navigation card and the free-tracking card stand. Upright, as before: across
 * the top under the top row, at most [TOP_MAX_DP] wide, its height band down to the taller stack under it (the left-hand
 * map row, or the right-hand chips that follow the card). In a window wider than tall (a phone on its side) the card covered
 * about half the map (the owner's alpha report, 2026-12-15), so there it stands at the start side under the top row, a share
 * of the window's width ([SHARE] at font scale 1.0, rising to [SHARE_AT_2] at 2.0; at least [MIN_DP], at most [MAX_SHARE]),
 * its band down to the left-hand map row only: the right-hand column stands beside it at its no-card place. The decision
 * (one behaviour, no setting; the start side, as the platform's navigation reference does in wide layouts) is D58's from
 * the survey of 2026-12-15 (ADR 0039) and the critic; the figures are the build's, tuned on the emulator.
 */
internal object NavCardSide {
    /** Upright: across the top. */
    const val TOP = "top"

    /** Wider than tall: at the start side (left in a left-to-right layout). */
    const val START = "start"

    /** The card's share of the window's width at font scale 1.0. */
    const val SHARE = 0.35f

    /** The share at font scale 2.0 and above, where the card's lines wrap more; between 1.0 and 2.0 it rises in a line. */
    const val SHARE_AT_2 = 0.42f

    /** The most of the window's width the card takes, whatever the font scale and [MIN_DP] say. */
    const val MAX_SHARE = 0.45f

    /** The least width at the start side, while [MAX_SHARE] allows it: the header's actions and the turn stay legible. */
    const val MIN_DP = 280f

    /** Upright, the card's widest (T61's). */
    const val TOP_MAX_DP = 520f

    /** [side], the card's own width [widthDp] (without its margin) and, at the start side, the [share] it was taken at. */
    data class Place(val side: String, val widthDp: Float, val share: Float?)

    /** [START] when the window is wider than tall, else [TOP]. */
    fun side(windowWidthDp: Float, windowHeightDp: Float): String = if (windowWidthDp > windowHeightDp) START else TOP

    /** The share of the width at [fontScale]: [SHARE] at 1.0 and below, [SHARE_AT_2] at 2.0 and above, in a line between. */
    fun share(fontScale: Float): Float = SHARE + (SHARE_AT_2 - SHARE) * (fontScale - 1f).coerceIn(0f, 1f)

    /** The card's width at the start side: the share of [windowWidthDp], at least [MIN_DP], never past [MAX_SHARE] (which wins). */
    fun startWidthDp(windowWidthDp: Float, fontScale: Float): Float =
        minOf(maxOf(windowWidthDp * share(fontScale), MIN_DP), windowWidthDp * MAX_SHARE).coerceAtLeast(0f)

    /** Where the card stands in a window [windowWidthDp] by [windowHeightDp]; upright it spans the window less [edgeDp] each side, up to [TOP_MAX_DP]. */
    fun place(windowWidthDp: Float, windowHeightDp: Float, fontScale: Float, edgeDp: Float = 8f): Place =
        if (side(windowWidthDp, windowHeightDp) == START) Place(START, startWidthDp(windowWidthDp, fontScale), share(fontScale))
        else Place(TOP, minOf(windowWidthDp - 2 * edgeDp, TOP_MAX_DP).coerceAtLeast(0f), null)

    /**
     * The card's height band, dp: from its [top] to the bottom chrome's pad, less what stacks under it. Upright the taller of
     * the left-hand map row ([belowLeft]) and the right-hand chips that follow the card ([belowRight]), as
     * `CardBands.navBand`; at the start side only the left-hand map row, which stands under the card.
     */
    fun band(side: String, maxHeight: Float, top: Float, bottomPad: Float, belowLeft: Float, belowRight: Float): Float =
        (maxHeight - top - bottomPad - if (side == START) belowLeft else maxOf(belowLeft, belowRight)).coerceAtLeast(0f)

    /**
     * The follow camera's padding at the left, px: at the start side the card's right edge ([cardRightPx]) and a [gapPx],
     * so the followed fix centres in the map the card leaves; never more than half the map's width ([mapWidthPx]); 0
     * upright or with no card.
     */
    fun cameraInsetPx(side: String, cardRightPx: Float?, gapPx: Float, mapWidthPx: Int): Int =
        if (side != START || cardRightPx == null || cardRightPx <= 0f || mapWidthPx <= 0) 0
        else Math.round(cardRightPx + gapPx).coerceIn(0, mapWidthPx / 2)
}
